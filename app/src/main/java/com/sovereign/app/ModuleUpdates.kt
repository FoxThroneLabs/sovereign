package com.sovereign.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Module update alerts. A module can name, in its module.prop, an "updateJson"
 * address where its author publishes the newest version (the same field the
 * Magisk app reads). Sovereign checks those addresses, tells you when a newer
 * version is out, and can install it through the usual module installer.
 * Only https addresses are used, and the downloaded zip must be the same
 * module (same id) before it is installed.
 */
object ModuleUpdateCore {
    data class Installed(
        val id: String,
        val name: String,
        val version: String,
        val versionCode: Long,
        val updateJson: String,
        val engine: Boolean,
    )

    data class Remote(val version: String, val versionCode: Long, val zipUrl: String, val changelog: String?)

    data class Update(val module: Installed, val remote: Remote)

    fun isHttps(u: String?): Boolean = u != null && u.startsWith("https://") && u.length in 12..2048 && u.none { it.isWhitespace() }

    /** Prints "@@MOD <dir>" then the module.prop of each installed module not marked for removal. */
    fun listCommand(engineDir: String): String =
        "for d in /data/adb/modules/* $engineDir/*; do [ -f \"\$d/module.prop\" ] || continue; " +
            "[ -f \"\$d/remove\" ] && continue; echo \"@@MOD \$d\"; cat \"\$d/module.prop\"; echo; done; true"

    fun parseList(out: String, engineDir: String): List<Installed> {
        val result = mutableListOf<Installed>()
        var dir: String? = null
        val body = StringBuilder()
        fun flush() {
            val d = dir ?: return
            val prop = ModuleEngine.parseModuleProp(body.toString())
            val id = prop["id"]
            val json = prop["updateJson"]?.trim()
            if (id != null && ModuleEngine.validModuleId(id) && isHttps(json) && result.none { it.id == id }) {
                result.add(
                    Installed(
                        id = id,
                        name = prop["name"]?.takeIf { it.isNotBlank() } ?: id,
                        version = prop["version"].orEmpty(),
                        versionCode = prop["versionCode"]?.trim()?.toLongOrNull() ?: 0L,
                        updateJson = json!!,
                        engine = d.startsWith("$engineDir/"),
                    ),
                )
            }
        }
        for (line in out.lines()) {
            if (line.startsWith("@@MOD ")) {
                flush()
                dir = line.removePrefix("@@MOD ").trim()
                body.setLength(0)
            } else if (dir != null) {
                body.append(line).append('\n')
            }
        }
        flush()
        return result
    }

    fun parseUpdateJson(text: String): Remote? = try {
        val o = JSONObject(text)
        val code = o.optLong("versionCode", -1)
        val zip = o.optString("zipUrl", "")
        if (code < 0 || !isHttps(zip)) {
            null
        } else {
            Remote(
                version = o.optString("version", code.toString()),
                versionCode = code,
                zipUrl = zip,
                changelog = o.optString("changelog", "").takeIf { isHttps(it) },
            )
        }
    } catch (_: Exception) {
        null
    }

    fun isNewer(m: Installed, r: Remote) = r.versionCode > m.versionCode
}

object ModuleUpdates {
    const val PREFS = "sovereign_module_updates"
    const val KEY_NOTIFY = "notify"
    private const val KEY_SEEN = "seen_"
    private const val CHANNEL = "module_updates"
    private const val WORK = "sovereign_module_updates"
    private const val NOTIFY_ID = 4711
    private const val MAX_JSON = 64 * 1024
    private const val MAX_ZIP = 200L * 1024 * 1024

    fun notifyOn(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_NOTIFY, true)

    fun setNotify(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_NOTIFY, on).apply()
        if (on) schedule(context) else WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    /** Once a day, when online. Kept as is when already scheduled. */
    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<ModuleUpdateWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Sovereign")
        return c
    }

    private fun fetchText(url: String): String? = try {
        val c = open(url)
        try {
            if (c.responseCode != 200 || c.url.protocol != "https") {
                null
            } else {
                val bytes = c.inputStream.use { s -> s.readNBytesCompat(MAX_JSON + 1) }
                if (bytes.size > MAX_JSON) null else String(bytes)
            }
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    suspend fun installed(): List<ModuleUpdateCore.Installed> = withContext(Dispatchers.IO) {
        if (!RootShell.isRooted()) return@withContext emptyList()
        val dir = ModuleEngine.MODULES_DIR
        ModuleUpdateCore.parseList(RootShell.execute(ModuleUpdateCore.listCommand(dir)), dir)
    }

    /** Every installed module with a newer version out. Null when root isn't there. */
    suspend fun check(): List<ModuleUpdateCore.Update>? = withContext(Dispatchers.IO) {
        if (!RootShell.isRooted()) return@withContext null
        installed().mapNotNull { m ->
            val r = fetchText(m.updateJson)?.let { ModuleUpdateCore.parseUpdateJson(it) } ?: return@mapNotNull null
            if (ModuleUpdateCore.isNewer(m, r)) ModuleUpdateCore.Update(m, r) else null
        }
    }

    /** What came of downloading an update: ready, needs the unsigned-module question first, or refused. */
    sealed class Fetched {
        data class Ready(val zip: File) : Fetched()
        data class Ask(val zip: File) : Fetched()
        data class Refused(val message: String) : Fetched()
    }

    /**
     * Download [u] and put it through the same gate as every other module install:
     * a revoked release or a signature that doesn't match is refused, and an
     * unsigned module is only installed after the user says yes.
     */
    suspend fun fetch(context: Context, u: ModuleUpdateCore.Update): Fetched = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "module-updates").apply { mkdirs() }
        val zip = File(dir, "${u.module.id}.zip")
        var keep = false
        try {
            val c = open(u.remote.zipUrl)
            try {
                if (c.responseCode != 200 || c.url.protocol != "https") {
                    return@withContext Fetched.Refused(context.getString(R.string.mu_download_failed))
                }
                c.inputStream.use { i ->
                    zip.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = i.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_ZIP) return@withContext Fetched.Refused(context.getString(R.string.mu_download_failed))
                            o.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            val prop = ModuleInstallGate.readModuleProp(zip)
            if (prop?.get("id") != u.module.id) return@withContext Fetched.Refused(context.getString(R.string.mu_wrong_module))
            val signature = ModuleRepositoryClient.fetchAvailableModules().firstOrNull { it.id == u.module.id }?.signature
            val decision = ModuleInstallGate.decideForZip(
                id = u.module.id,
                zipVersion = prop["versionCode"]?.toLongOrNull() ?: 0L,
                announcedVersion = u.remote.versionCode,
                zipBytes = try { zip.readBytes() } catch (_: Exception) { null },
                signature = signature,
                revocations = ModuleRevocationClient.load(context),
            )
            when (decision) {
                is ModuleInstallGate.Decision.Block -> Fetched.Refused(decision.reason)
                ModuleInstallGate.Decision.NeedsConfirmation -> { keep = true; Fetched.Ask(zip) }
                ModuleInstallGate.Decision.Allow -> { keep = true; Fetched.Ready(zip) }
            }
        } catch (e: Exception) {
            Fetched.Refused(context.getString(R.string.mu_download_failed))
        } finally {
            if (!keep) zip.delete()
        }
    }

    /** Install a zip [fetch] let through. Returns null when done, or a message to show. */
    suspend fun install(context: Context, u: ModuleUpdateCore.Update, zip: File): String? = withContext(Dispatchers.IO) {
        try {
            val res = if (u.module.engine) ModuleEngine.installZip(context, zip) else MagiskModuleEngine.installZip(context, zip)
            if (res.startsWith("Error")) res else null
        } catch (e: Exception) {
            "Error: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            zip.delete()
        }
    }

    /** Updates seen in the app are not notified again. */
    fun markSeen(context: Context, updates: List<ModuleUpdateCore.Update>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().apply { updates.forEach { putLong(KEY_SEEN + it.module.id, it.remote.versionCode) } }.apply()
    }

    /** Notify about updates not told about before. */
    fun notifyNew(context: Context, updates: List<ModuleUpdateCore.Update>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fresh = updates.filter { prefs.getLong(KEY_SEEN + it.module.id, -1) < it.remote.versionCode }
        if (fresh.isEmpty()) return
        markSeen(context, fresh)
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.mu_channel), NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
        }
        val open = PendingIntent.getActivity(
            context, NOTIFY_ID,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val names = updates.joinToString(", ") { it.module.name }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.resources.getQuantityString(R.plurals.mu_notify_title, updates.size, updates.size))
            .setContentText(names)
            .setStyle(NotificationCompat.BigTextStyle().bigText(names))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFY_ID, n)
        } catch (_: SecurityException) { }
    }
}

class ModuleUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!ModuleUpdates.notifyOn(applicationContext)) return Result.success()
        val updates = ModuleUpdates.check() ?: return Result.success()
        ModuleUpdates.notifyNew(applicationContext, updates)
        return Result.success()
    }
}

/** Modules tab: check installed modules for newer versions and update them. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ModuleUpdatesCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var checking by remember { mutableStateOf(false) }
    var updates by remember { mutableStateOf<List<ModuleUpdateCore.Update>?>(null) }
    var tracked by remember { mutableStateOf<Int?>(null) }
    var installing by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(setOf<String>()) }
    var notify by remember { mutableStateOf(ModuleUpdates.notifyOn(context)) }
    var pending by remember { mutableStateOf<ModuleUpdateCore.Update?>(null) }
    // A downloaded update that isn't signed by Sovereign, waiting for a yes.
    var unsigned by remember { mutableStateOf<Pair<ModuleUpdateCore.Update, File>?>(null) }

    LaunchedEffect(Unit) { tracked = ModuleUpdates.installed().size }

    suspend fun install(u: ModuleUpdateCore.Update, zip: File) {
        val err = ModuleUpdates.install(context, u, zip)
        if (err == null) {
            done = done + u.module.id
            Toast.makeText(context, context.getString(R.string.mu_installed), Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
        }
    }

    fun check() {
        if (checking) return
        checking = true
        scope.launch {
            val r = ModuleUpdates.check()
            updates = r ?: emptyList()
            if (r != null) ModuleUpdates.markSeen(context, r)
            checking = false
        }
    }

    InfoCard(tr(R.string.mu_title)) {
        Text(tr(R.string.mu_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        tracked?.let {
            Text(tr(R.string.mu_tracked, it), color = theme.mutedText, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(6.dp))
        }
        Button(
            onClick = { check() },
            enabled = !checking && installing == null,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.mu_check), fontWeight = FontWeight.Bold, color = theme.buttonText) }
        if (checking) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
        updates?.let { list ->
            Spacer(modifier = Modifier.height(8.dp))
            if (list.isEmpty()) {
                Text(tr(R.string.mu_none), color = theme.bodyText, fontSize = 13.sp)
            }
            for (u in list) {
                Text(
                    "${u.module.name}: ${u.module.version.ifBlank { u.module.versionCode.toString() }} → ${u.remote.version}",
                    color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (u.module.id in done) {
                        Text(tr(R.string.mu_updated), color = theme.mutedText, fontSize = 13.sp)
                    } else {
                        Button(
                            onClick = { pending = u },
                            enabled = installing == null,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                        ) { Text(tr(R.string.mu_update), color = theme.buttonText) }
                    }
                    u.remote.changelog?.let { url ->
                        Button(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Exception) { }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                        ) { Text(tr(R.string.mu_whats_new), color = theme.bodyText) }
                    }
                }
                if (installing == u.module.id) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr(R.string.mu_notify), color = theme.bodyText, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(checked = notify, onCheckedChange = {
                notify = it
                ModuleUpdates.setNotify(context, it)
                if (it) SageAlerts.ensurePermission(context)
            })
        }
    }

    pending?.let { u ->
        ConfirmActionDialog(
            title = tr(R.string.mu_update),
            message = tr(R.string.mu_confirm, u.module.name, u.remote.version, Uri.parse(u.remote.zipUrl).host ?: ""),
            onConfirm = {
                pending = null
                installing = u.module.id
                scope.launch {
                    when (val r = ModuleUpdates.fetch(context, u)) {
                        is ModuleUpdates.Fetched.Ready -> install(u, r.zip)
                        is ModuleUpdates.Fetched.Ask -> unsigned = u to r.zip
                        is ModuleUpdates.Fetched.Refused -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                    }
                    installing = null
                }
            },
            onDismiss = { pending = null },
        )
    }

    unsigned?.let { (u, zip) ->
        ConfirmActionDialog(
            title = ModuleInstallGate.CONFIRM_TITLE,
            message = ModuleInstallGate.CONFIRM_BODY,
            confirmText = tr(R.string.install_anyway),
            onConfirm = {
                unsigned = null
                installing = u.module.id
                scope.launch {
                    install(u, zip)
                    installing = null
                }
            },
            onDismiss = {
                unsigned = null
                zip.delete()
            },
        )
    }
}
