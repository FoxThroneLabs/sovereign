package com.sovereign.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Scheduled backups: runs Sovereign's full root snapshot (RootBackup) on its own,
 * every day or every week, while the phone is charging, into a folder the user
 * picked once. Keeps the newest few snapshots it made itself; snapshots the user
 * made by hand are never touched.
 */
object ScheduleCore {
    private val NAME = Regex("in (SovereignSnapshot-\\d{8}-\\d{4})\\.")

    /** The snapshot folder named in RootBackup's success message. */
    fun snapshotName(message: String): String? = NAME.find(message)?.groupValues?.get(1)

    /** Of the snapshots this schedule made (oldest first), the ones past [keep] to delete. */
    fun toDelete(made: List<String>, keep: Int): List<String> =
        if (made.size <= keep) emptyList() else made.sorted().take(made.size - keep)

    fun encode(names: List<String>) = names.joinToString("\n")

    fun decode(s: String?) = s.orEmpty().lines().map { it.trim() }.filter { it.startsWith("SovereignSnapshot-") }
}

object ScheduledBackup {
    const val PREFS = "sovereign_scheduled_backup"
    const val K_ON = "on"
    const val K_DAYS = "days"
    const val K_TREE = "tree"
    const val K_KEEP = "keep"
    const val K_STORAGE = "storage"
    const val K_MADE = "made"
    const val K_LAST = "last_time"
    const val K_LAST_MSG = "last_msg"
    const val K_LAST_OK = "last_ok"
    private const val WORK = "sovereign_scheduled_backup"
    private const val WORK_NOW = "sovereign_backup_now"
    const val CHANNEL = "scheduled_backup"
    const val NOTIFY_ID = 4712
    const val RUN_ID = 4713

    fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun schedule(c: Context) {
        val p = prefs(c)
        if (!p.getBoolean(K_ON, false) || p.getString(K_TREE, null) == null) {
            WorkManager.getInstance(c).cancelUniqueWork(WORK)
            return
        }
        val days = p.getInt(K_DAYS, 7).coerceIn(1, 30).toLong()
        val req = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(days, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun runNow(c: Context) {
        WorkManager.getInstance(c).enqueueUniqueWork(
            WORK_NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduledBackupWorker>().build(),
        )
    }

    /**
     * Long snapshots run as a foreground job, and Android only lets an app start
     * one from the background when it isn't battery-restricted, so turning the
     * schedule on adds Sovereign to the battery allowlist (with root).
     */
    suspend fun allowBackground(c: Context) {
        withContext(Dispatchers.IO) { RootShell.execute("cmd deviceidle whitelist +${c.packageName}") }
    }

    fun channel(c: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.sb_channel), NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    fun notifyDone(c: Context, ok: Boolean, message: String) {
        channel(c)
        val open = PendingIntent.getActivity(
            c, NOTIFY_ID,
            Intent(c, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_upload_done else android.R.drawable.stat_notify_error)
            .setContentTitle(c.getString(if (ok) R.string.sb_done_title else R.string.sb_failed_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(c).notify(NOTIFY_ID, n)
        } catch (_: SecurityException) { }
    }

    /** Delete the oldest snapshots this schedule made, past the keep count. */
    fun rotate(c: Context, tree: Uri) {
        val p = prefs(c)
        val made = ScheduleCore.decode(p.getString(K_MADE, null))
        val keep = p.getInt(K_KEEP, 3).coerceIn(1, 20)
        val gone = ScheduleCore.toDelete(made, keep)
        if (gone.isEmpty()) return
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val ids = mutableMapOf<String, String>()
        try {
            c.contentResolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { cur ->
                while (cur.moveToNext()) ids[cur.getString(1)] = cur.getString(0)
            }
        } catch (_: Exception) { return }
        val removed = mutableListOf<String>()
        for (name in gone) {
            val id = ids[name]
            if (id == null) {
                removed.add(name)
                continue
            }
            try {
                if (DocumentsContract.deleteDocument(c.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))) removed.add(name)
            } catch (_: Exception) { }
        }
        p.edit().putString(K_MADE, ScheduleCore.encode(made - removed.toSet())).apply()
    }
}

class ScheduledBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(applicationContext.getString(R.string.sb_running))

    private fun foreground(text: String): ForegroundInfo {
        val c = applicationContext
        ScheduledBackup.channel(c)
        val n = NotificationCompat.Builder(c, ScheduledBackup.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(c.getString(R.string.sb_running))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(ScheduledBackup.RUN_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(ScheduledBackup.RUN_ID, n)
        }
    }

    override suspend fun doWork(): Result {
        val c = applicationContext
        val p = ScheduledBackup.prefs(c)
        val tree = p.getString(ScheduledBackup.K_TREE, null)?.let { Uri.parse(it) }
        if (tree == null) return Result.success()
        // Without the foreground slot it still runs, just under the usual 10-minute limit.
        try { setForeground(foreground(c.getString(R.string.sb_running))) } catch (_: Exception) { }
        var last = 0L
        val outcome = RootBackup.createSnapshot(
            c, tree,
            RootBackup.SnapOptions(storage = p.getBoolean(ScheduledBackup.K_STORAGE, false), settings = true, home = true),
        ) { pr ->
            val now = System.currentTimeMillis()
            if (now - last > 2000) {
                last = now
                try {
                    NotificationManagerCompat.from(c).notify(ScheduledBackup.RUN_ID, foreground("${pr.phase} (${pr.done}/${pr.total})").notification)
                } catch (_: SecurityException) { }
            }
        }
        val name = if (outcome.ok) ScheduleCore.snapshotName(outcome.message) else null
        if (name != null) {
            val made = ScheduleCore.decode(p.getString(ScheduledBackup.K_MADE, null)) + name
            p.edit().putString(ScheduledBackup.K_MADE, ScheduleCore.encode(made)).apply()
            ScheduledBackup.rotate(c, tree)
        }
        p.edit()
            .putLong(ScheduledBackup.K_LAST, System.currentTimeMillis())
            .putString(ScheduledBackup.K_LAST_MSG, outcome.message)
            .putBoolean(ScheduledBackup.K_LAST_OK, outcome.ok)
            .apply()
        ScheduledBackup.notifyDone(c, outcome.ok, outcome.message)
        return Result.success()
    }
}

/** Shown under the full snapshot card: run it on a schedule. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ScheduledBackupCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val p = remember { ScheduledBackup.prefs(context) }
    var on by remember { mutableStateOf(p.getBoolean(ScheduledBackup.K_ON, false)) }
    var days by remember { mutableStateOf(p.getInt(ScheduledBackup.K_DAYS, 7)) }
    var keep by remember { mutableStateOf(p.getInt(ScheduledBackup.K_KEEP, 3)) }
    var storage by remember { mutableStateOf(p.getBoolean(ScheduledBackup.K_STORAGE, false)) }
    var tree by remember { mutableStateOf(p.getString(ScheduledBackup.K_TREE, null)) }
    var lastTime by remember { mutableStateOf(p.getLong(ScheduledBackup.K_LAST, 0L)) }
    var lastMsg by remember { mutableStateOf(p.getString(ScheduledBackup.K_LAST_MSG, null)) }
    var started by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, _ ->
            lastTime = sp.getLong(ScheduledBackup.K_LAST, 0L)
            lastMsg = sp.getString(ScheduledBackup.K_LAST_MSG, null)
        }
        p.registerOnSharedPreferenceChangeListener(l)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }

    fun save() {
        p.edit().putBoolean(ScheduledBackup.K_ON, on).putInt(ScheduledBackup.K_DAYS, days)
            .putInt(ScheduledBackup.K_KEEP, keep).putBoolean(ScheduledBackup.K_STORAGE, storage)
            .putString(ScheduledBackup.K_TREE, tree).apply()
        ScheduledBackup.schedule(context)
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) { }
            tree = uri.toString()
            save()
        }
    }

    InfoCard(tr(R.string.sb_title)) {
        Text(tr(R.string.sb_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr(R.string.sb_on), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = {
                on = it
                save()
                if (it) {
                    SageAlerts.ensurePermission(context)
                    scope.launch { ScheduledBackup.allowBackground(context) }
                }
            })
        }
        val folder = tree?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: it }
        Text(
            if (folder == null) tr(R.string.sb_no_folder) else tr(R.string.sb_folder, folder),
            color = theme.bodyText, fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { folderPicker.launch(null) },
                colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
            ) { Text(tr(R.string.sb_pick_folder), color = theme.bodyText) }
            for ((d, label) in listOf(1 to R.string.sb_daily, 7 to R.string.sb_weekly)) {
                Button(
                    onClick = { days = d; save() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (days == d) theme.accent else theme.cardFill,
                        contentColor = if (days == d) theme.buttonText else theme.bodyText,
                    ),
                ) { Text(tr(label), color = if (days == d) theme.buttonText else theme.bodyText) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.sb_keep, keep), color = theme.bodyText, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Button(
                onClick = { if (keep > 1) { keep--; save() } },
                colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
            ) { Text("−", color = theme.bodyText) }
            Spacer(modifier = Modifier.width(6.dp))
            Button(
                onClick = { if (keep < 20) { keep++; save() } },
                colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
            ) { Text("+", color = theme.bodyText) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = storage, onCheckedChange = { storage = it; save() })
            Text(tr(R.string.sb_include_storage), color = theme.bodyText, fontSize = 13.sp)
        }
        Text(tr(R.string.sb_when), color = theme.mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = {
                started = true
                SageAlerts.ensurePermission(context)
                scope.launch { ScheduledBackup.allowBackground(context) }
                ScheduledBackup.runNow(context)
            },
            enabled = tree != null,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.sb_run_now), fontWeight = FontWeight.Bold, color = theme.buttonText) }
        if (started) Text(tr(R.string.sb_started), color = theme.mutedText, fontSize = 12.sp)
        if (lastTime > 0) {
            Spacer(modifier = Modifier.height(6.dp))
            val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastTime))
            Text(tr(R.string.sb_last, whenText), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            lastMsg?.let { Text(it, color = theme.mutedText, fontSize = 12.sp) }
        }
    }
}
