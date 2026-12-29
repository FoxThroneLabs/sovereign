package com.sovereign.app

// Sovereign Backup -- non-root tier (Anon's lane, started 2026-12-22 at
// Nathanael's call). Backs up installed user apps (base APK + splits) and
// user-picked files into a folder the user chooses (USB drive, SD card,
// cloud folder), with a manifest.json describing the backup. Restore
// reads a backup folder back and reinstalls the apps through Android's
// own PackageInstaller, so the user confirms every install.
//
// Honest scope: without root or ROM integration an app cannot read other
// apps' private data (Android's sandbox), so this tier moves APKs and
// files only -- the same wall that makes Seedvault a ROM component. The
// root tier (full app data) is a separate, later piece.

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.Text as M3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

// ---------------------------------------------------------------------------
// Data
// ---------------------------------------------------------------------------

private data class BackupAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val apkPaths: List<String>,
    val totalBytes: Long
)

private data class BackupManifestApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val fileNames: List<String>,
    val totalBytes: Long
)

private data class BackupManifest(
    val createdAtLabel: String,
    val apps: List<BackupManifestApp>,
    val extraFileNames: List<String>
)

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

private fun formatBackupBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = "B"
    for (u in units) {
        if (value < 1024) break
        value /= 1024
        unit = u
    }
    return String.format(Locale.US, "%.1f %s", value, unit)
}

private fun packageVersionCode(pm: PackageManager, packageName: String): Long {
    return try {
        val info = pm.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (e: Exception) {
        -1L
    }
}

/** Null when Android didn't give the list of apps. */
private fun loadInstalledUserApps(context: Context): List<BackupAppInfo>? {
    val pm = context.packageManager
    val apps = InstalledApps.apps(context, PackageManager.GET_META_DATA) ?: return null
    val result = mutableListOf<BackupAppInfo>()
    for (app in apps) {
        if (app.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
        val paths = mutableListOf<String>()
        app.sourceDir?.let { paths.add(it) }
        app.splitSourceDirs?.let { splits -> for (s in splits) if (s != null) paths.add(s) }
        if (paths.isEmpty()) continue
        var bytes = 0L
        for (p in paths) {
            try {
                bytes += File(p).length()
            } catch (e: Exception) {
                // Size unknown for this piece; the copy step reports its own failures.
            }
        }
        val versionName = try {
            pm.getPackageInfo(app.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
        result.add(
            BackupAppInfo(
                packageName = app.packageName,
                label = pm.getApplicationLabel(app).toString(),
                versionName = versionName,
                versionCode = packageVersionCode(pm, app.packageName),
                apkPaths = paths,
                totalBytes = bytes
            )
        )
    }
    return result.sortedBy { it.label.lowercase(Locale.US) }
}

// ---------------------------------------------------------------------------
// SAF tree helpers (framework DocumentsContract only, no extra dependencies)
// ---------------------------------------------------------------------------

private fun treeDocumentUri(treeUri: Uri, documentId: String): Uri =
    DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

private fun rootDocumentId(treeUri: Uri): String =
    DocumentsContract.getTreeDocumentId(treeUri)

private fun createChildDocument(
    context: Context,
    treeUri: Uri,
    parentDocumentId: String,
    mimeType: String,
    displayName: String
): String? {
    return try {
        val parentUri = treeDocumentUri(treeUri, parentDocumentId)
        val created = DocumentsContract.createDocument(
            context.contentResolver, parentUri, mimeType, displayName
        ) ?: return null
        DocumentsContract.getDocumentId(created)
    } catch (e: Exception) {
        null
    }
}

private fun findChildDocument(
    context: Context,
    treeUri: Uri,
    parentDocumentId: String,
    displayName: String
): String? {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
        treeUri, parentDocumentId
    )
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME
    )
    try {
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == displayName) {
                    return cursor.getString(idIndex)
                }
            }
        }
    } catch (e: Exception) {
        return null
    }
    return null
}

private fun listChildDocuments(
    context: Context,
    treeUri: Uri,
    parentDocumentId: String
): List<Pair<String, String>> {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
        treeUri, parentDocumentId
    )
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME
    )
    val result = mutableListOf<Pair<String, String>>()
    try {
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                result.add(cursor.getString(idIndex) to (cursor.getString(nameIndex) ?: ""))
            }
        }
    } catch (e: Exception) {
        // Caller treats an empty list as "nothing readable here".
    }
    return result
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx) ?: "file"
            }
        }
    } catch (e: Exception) {
        // Fall through to the generic name.
    }
    return "file"
}

// ---------------------------------------------------------------------------
// Backup export
// ---------------------------------------------------------------------------

private data class ExportOutcome(
    val ok: Boolean,
    val message: String
)

private fun exportBackup(
    context: Context,
    treeUri: Uri,
    selectedApps: List<BackupAppInfo>,
    extraFiles: List<Uri>,
    onProgress: (Int, Int, String) -> Unit
): ExportOutcome {
    val cr = context.contentResolver
    try {
        cr.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (e: Exception) {
        // Some providers do not persist; the export still runs on the live grant.
    }
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    val rootId = rootDocumentId(treeUri)
    val backupDirId = createChildDocument(
        context, treeUri, rootId,
        DocumentsContract.Document.MIME_TYPE_DIR, "SovereignBackup-$stamp"
    ) ?: return ExportOutcome(false, tr(R.string.auto_couldnt_create_the_backup_folder_in_the_pl))

    val appsDirId = createChildDocument(
        context, treeUri, backupDirId,
        DocumentsContract.Document.MIME_TYPE_DIR, "apps"
    ) ?: return ExportOutcome(false, tr(R.string.auto_couldnt_create_the_apps_folder_inside_the))

    val manifestApps = JSONArray()
    var done = 0
    for (app in selectedApps) {
        onProgress(done, selectedApps.size, app.label)
        val appDirId = createChildDocument(
            context, treeUri, appsDirId,
            DocumentsContract.Document.MIME_TYPE_DIR, app.packageName
        ) ?: return ExportOutcome(false, tr(R.string.auto_stopped_at_couldnt_create_its_folder, app.label))
        val fileNames = JSONArray()
        var copiedBytes = 0L
        app.apkPaths.forEachIndexed { index, path ->
            val fileName = if (index == 0) "base.apk" else "split_$index.apk"
            val docId = createChildDocument(
                context, treeUri, appDirId, "application/vnd.android.package-archive", fileName
            ) ?: return ExportOutcome(false, tr(R.string.auto_stopped_at_couldnt_create, app.label, fileName))
            val docUri = treeDocumentUri(treeUri, docId)
            try {
                cr.openOutputStream(docUri)?.use { out ->
                    File(path).inputStream().use { input -> copiedBytes += input.copyTo(out) }
                } ?: return ExportOutcome(false, tr(R.string.auto_stopped_at_couldnt_open_for_writing, app.label, fileName))
            } catch (e: Exception) {
                return ExportOutcome(false, tr(R.string.auto_stopped_at, app.label, e.message ?: tr(R.string.auto_copy_failed)))
            }
            fileNames.put(fileName)
        }
        val entry = JSONObject()
        entry.put("package", app.packageName)
        entry.put("label", app.label)
        entry.put("versionName", app.versionName)
        entry.put("versionCode", app.versionCode)
        entry.put("bytes", copiedBytes)
        entry.put("files", fileNames)
        manifestApps.put(entry)
        done++
        onProgress(done, selectedApps.size, app.label)
    }

    val manifestFiles = JSONArray()
    if (extraFiles.isNotEmpty()) {
        val filesDirId = createChildDocument(
            context, treeUri, backupDirId,
            DocumentsContract.Document.MIME_TYPE_DIR, "files"
        ) ?: return ExportOutcome(false, tr(R.string.auto_apps_are_backed_up_but_the_files_folder_co))
        for (fileUri in extraFiles) {
            val name = queryDisplayName(context, fileUri)
            val docId = createChildDocument(
                context, treeUri, filesDirId, "application/octet-stream", name
            ) ?: return ExportOutcome(false, tr(R.string.auto_apps_are_backed_up_but_couldnt_be_added, name))
            val docUri = treeDocumentUri(treeUri, docId)
            try {
                cr.openInputStream(fileUri)?.use { input ->
                    cr.openOutputStream(docUri)?.use { out -> input.copyTo(out) }
                }
            } catch (e: Exception) {
                return ExportOutcome(false, tr(R.string.auto_apps_are_backed_up_but_copying_failed, name, e.message ?: "unknown error"))
            }
            manifestFiles.put(name)
        }
    }

    val manifest = JSONObject()
    manifest.put("format", "sovereign-backup")
    manifest.put("version", 1)
    manifest.put("createdAt", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
    manifest.put("device", Build.MODEL ?: "")
    manifest.put("android", Build.VERSION.RELEASE ?: "")
    manifest.put("apps", manifestApps)
    manifest.put("files", manifestFiles)
    val manifestId = createChildDocument(
        context, treeUri, backupDirId, "application/json", "manifest.json"
    ) ?: return ExportOutcome(false, tr(R.string.auto_apps_were_copied_but_the_backup_list_manif))
    val manifestUri = treeDocumentUri(treeUri, manifestId)
    cr.openOutputStream(manifestUri)?.use { out ->
        out.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
    }
    val totalApps = selectedApps.size
    val filesNote = if (extraFiles.isNotEmpty()) (" " + tr(R.string.auto_and_file_s, extraFiles.size)) else ""
    return ExportOutcome(true, tr(R.string.auto_backup_done_app_s_saved_in_sovereignbackup, totalApps, filesNote, stamp))
}

// ---------------------------------------------------------------------------
// Backup reading (restore side)
// ---------------------------------------------------------------------------

private fun readBackupManifest(
    context: Context,
    treeUri: Uri
): Pair<BackupManifest, String>? {
    try {
        context.contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (e: Exception) {
        // Read still proceeds on the live grant.
    }
    val rootId = rootDocumentId(treeUri)
    var backupDirId: String? = null
    var manifestId = findChildDocument(context, treeUri, rootId, "manifest.json")
    if (manifestId != null) {
        backupDirId = rootId
    } else {
        // Forgiving path: the user picked the parent folder; look one level
        // down for a SovereignBackup-* folder holding the manifest.
        for ((childId, childName) in listChildDocuments(context, treeUri, rootId)) {
            if (childName.startsWith("SovereignBackup")) {
                val inner = findChildDocument(context, treeUri, childId, "manifest.json")
                if (inner != null) {
                    manifestId = inner
                    backupDirId = childId
                    break
                }
            }
        }
    }
    val dirId = backupDirId ?: return null
    val manId = manifestId ?: return null
    val text = try {
        context.contentResolver.openInputStream(treeDocumentUri(treeUri, manId))?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        } ?: return null
    } catch (e: Exception) {
        return null
    }
    return try {
        val json = JSONObject(text)
        if (json.optString("format") != "sovereign-backup") return null
        val apps = mutableListOf<BackupManifestApp>()
        val appsArray = json.optJSONArray("apps") ?: JSONArray()
        for (i in 0 until appsArray.length()) {
            val entry = appsArray.getJSONObject(i)
            val files = mutableListOf<String>()
            val filesArray = entry.optJSONArray("files") ?: JSONArray()
            for (j in 0 until filesArray.length()) files.add(filesArray.getString(j))
            apps.add(
                BackupManifestApp(
                    packageName = entry.optString("package"),
                    label = entry.optString("label"),
                    versionName = entry.optString("versionName"),
                    versionCode = entry.optLong("versionCode", -1),
                    fileNames = files,
                    totalBytes = entry.optLong("bytes", 0)
                )
            )
        }
        val extra = mutableListOf<String>()
        val filesArray = json.optJSONArray("files") ?: JSONArray()
        for (i in 0 until filesArray.length()) extra.add(filesArray.getString(i))
        Pair(
            BackupManifest(
                createdAtLabel = json.optString("createdAt"),
                apps = apps.sortedBy { it.label.lowercase(Locale.US) },
                extraFileNames = extra
            ),
            dirId
        )
    } catch (e: Exception) {
        null
    }
}

// ---------------------------------------------------------------------------
// Backup log (every step lands in a file the user can save and send)
// ---------------------------------------------------------------------------

object BackupLog {
    private const val FILE_NAME = "sovereign-backup-log.txt"
    private const val MAX_BYTES = 256 * 1024
    private val lock = Any()
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun log(context: Context, tag: String, message: String) {
        try {
            synchronized(lock) {
                val file = File(context.filesDir, FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val tail = file.readText(Charsets.UTF_8).takeLast(MAX_BYTES / 2)
                    file.writeText(tail, Charsets.UTF_8)
                }
                file.appendText("${stamp.format(Date())} [$tag] $message\n", Charsets.UTF_8)
            }
        } catch (ignored: Exception) {
        }
    }

    fun read(context: Context): String {
        return try {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) file.readText(Charsets.UTF_8) else ""
        } catch (e: Exception) {
            ""
        }
    }

    fun clear(context: Context) {
        try {
            File(context.filesDir, FILE_NAME).delete()
        } catch (ignored: Exception) {
        }
    }
}

// ---------------------------------------------------------------------------
// Restore install (PackageInstaller session, user confirms in system prompt)
// ---------------------------------------------------------------------------

private suspend fun installBackupApp(
    context: Context,
    treeUri: Uri,
    backupDirId: String,
    app: BackupManifestApp
): String {
    BackupLog.log(context, "install", "START ${app.label} (${app.packageName}) backup v${app.versionName}")
    val verdict = installBackupAppInner(context, treeUri, backupDirId, app)
    BackupLog.log(context, "install", "VERDICT ${app.packageName}: $verdict")
    return verdict
}

// Rooted device: install straight through root pm (silent, no per-app system
// prompt). This is the whole point of restoring on a Sovereign-rooted phone --
// no "tap Install on each one". Falls back to the PackageInstaller path above
// only when root isn't available.
private suspend fun rootInstallBackupApp(
    context: Context,
    treeUri: Uri,
    backupDirId: String,
    app: BackupManifestApp
): String {
    BackupLog.log(context, "install", "ROOT-INSTALL ${app.label} (${app.packageName})")
    val appsDirId = findChildDocument(context, treeUri, backupDirId, "apps")
        ?: return tr(R.string.auto_couldnt_find_the_apps_folder_in_this_backu)
    val appDirId = findChildDocument(context, treeUri, appsDirId, app.packageName)
        ?: return tr(R.string.auto_couldnt_find_s_folder_in_this_backup, app.label)
    val ok = RootBackup.installApksAsRoot(context, treeUri, appDirId, app.fileNames)
    val verdict = if (ok && packageVersionCode(context.packageManager, app.packageName) >= 0)
        tr(R.string.auto_installed_root_no_prompt, app.label)
    else if (ok) tr(R.string.auto_the_installer_reported_success_for_but_it, app.label)
    else tr(R.string.auto_root_install_failed_for_save_the_logs_and, app.label)
    BackupLog.log(context, "install", "ROOT-VERDICT ${app.packageName}: $verdict")
    return verdict
}

private suspend fun installBackupAppInner(
    context: Context,
    treeUri: Uri,
    backupDirId: String,
    app: BackupManifestApp
): String {
    val appContext = context.applicationContext
    if (!appContext.packageManager.canRequestPackageInstalls()) {
        try {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + appContext.packageName)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(settingsIntent)
        } catch (e: Exception) {
            // The message below still tells the user what to do.
        }
        return noInstallPermission()
    }
    // Sweep our own stuck sessions from earlier attempts before opening a new
    // one. Android caps active sessions per app, and an unanswered committed
    // session (prompt dismissed, install never resolved) otherwise blocks every
    // future install with "too many active sessions" -- and those zombies
    // survive reboots and even an uninstall/reinstall of Sovereign. Only the
    // owning app may abandon them, so we do it here. Installs are serialized,
    // so nothing legitimate is in flight when this runs.
    try {
        val pi = appContext.packageManager.packageInstaller
        var swept = 0
        for (info in pi.mySessions) {
            try {
                pi.openSession(info.sessionId).use { stale -> stale.abandon() }
                swept++
            } catch (ignored: Exception) {
            }
        }
        BackupLog.log(appContext, "install", "swept $swept stuck session(s) before ${app.packageName}")
    } catch (ignored: Exception) {
    }
    val appsDirId = findChildDocument(context, treeUri, backupDirId, "apps")
        ?: return tr(R.string.auto_couldnt_find_the_apps_folder_in_this_backu)
    val appDirId = findChildDocument(context, treeUri, appsDirId, app.packageName)
        ?: return tr(R.string.auto_couldnt_find_s_folder_in_this_backup, app.label)
    val fileUris = mutableListOf<Uri>()
    for (name in app.fileNames) {
        val docId = findChildDocument(context, treeUri, appDirId, name)
            ?: return tr(R.string.auto_couldnt_find_in_this_backup, name)
        fileUris.add(treeDocumentUri(treeUri, docId))
    }
    return runBackupInstallSession(context, fileUris, app)
}

private suspend fun runBackupInstallSession(
    context: Context,
    fileUris: List<Uri>,
    app: BackupManifestApp
): String {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(
        PackageInstaller.SessionParams.MODE_FULL_INSTALL
    )
    params.setAppPackageName(app.packageName)
    var session: PackageInstaller.Session? = null
    try {
        val newSessionId = installer.createSession(params)
        val opened = installer.openSession(newSessionId)
        session = opened
        BackupLog.log(context, "install", "${app.packageName} session=$newSessionId files=${fileUris.size}")
        fileUris.forEachIndexed { index, uri ->
            val size = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            } catch (e: Exception) {
                -1L
            }
            opened.openWrite("backup_$index.apk", 0, if (size > 0) size else -1).use { out ->
                context.contentResolver.openInputStream(uri)?.use { input ->
                    input.copyTo(out)
                } ?: throw IllegalStateException("couldn't read ${app.fileNames[index]}")
            }
        }
    } catch (e: Exception) {
        try {
            session?.abandon()
        } catch (ignored: Exception) {
        }
        return tr(R.string.auto_couldnt_hand_to_the_installer, app.label, e.message ?: "unknown error")
    }

    val activeSession = session ?: return tr(R.string.auto_couldnt_open_an_install_session_for, app.label)
    val action = "com.sovereign.app.BACKUP_INSTALL_STATUS"
    val outcome = withTimeoutOrNull(180_000L) {
        suspendCancellableCoroutine<String> { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiveContext: Context, intent: Intent) {
                    val status = intent.getIntExtra(
                        PackageInstaller.EXTRA_STATUS,
                        PackageInstaller.STATUS_FAILURE
                    )
                    BackupLog.log(
                        context, "install",
                        "${app.packageName} status=$status msg=${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
                    )
                    when (status) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            if (confirm != null) {
                                try {
                                    receiveContext.startActivity(
                                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e: Exception) {
                                    // The wait continues; the timeout reports it honestly.
                                }
                            }
                        }
                        PackageInstaller.STATUS_SUCCESS -> {
                            cleanup(context, action, this)
                            if (continuation.isActive) continuation.resume("installed")
                        }
                        PackageInstaller.STATUS_FAILURE_ABORTED -> {
                            cleanup(context, action, this)
                            if (continuation.isActive) continuation.resume("cancelled")
                        }
                        else -> {
                            val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                            cleanup(context, action, this)
                            if (continuation.isActive) {
                                continuation.resume("failed:" + (reason ?: tr(R.string.auto_installer_error, status)))
                            }
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            continuation.invokeOnCancellation {
                try {
                    context.unregisterReceiver(receiver)
                } catch (ignored: Exception) {
                }
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                app.packageName.hashCode(),
                Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            try {
                activeSession.commit(pendingIntent.intentSender)
            } catch (e: Exception) {
                cleanup(context, action, receiver)
                if (continuation.isActive) {
                    continuation.resume("failed:" + (e.message ?: tr(R.string.auto_couldnt_start_the_install)))
                }
            }
        }
    }
    BackupLog.log(context, "install", "${app.packageName} outcome=${outcome ?: "TIMEOUT"}")
    if (outcome != "installed") {
        try {
            activeSession.abandon()
        } catch (ignored: Exception) {
        }
    }
    try {
        activeSession.close()
    } catch (ignored: Exception) {
    }
    return when {
        outcome == null ->
            noAnswerFor(app.label)
        outcome == "installed" -> {
            if (packageVersionCode(context.packageManager, app.packageName) >= 0) {
                tr(R.string.auto_installed_and_confirmed, app.label)
            } else {
                tr(R.string.auto_the_installer_reported_success_for_but_sov, app.label)
            }
        }
        outcome == "cancelled" -> tr(R.string.auto_install_of_was_cancelled_in_the_system_ins, app.label)
        outcome.startsWith("failed:") -> tr(R.string.auto_the_system_installer_couldnt_install, app.label, outcome.removePrefix("failed:"))
        else -> outcome
    }
}

private fun cleanup(context: Context, action: String, receiver: BroadcastReceiver) {
    try {
        context.unregisterReceiver(receiver)
    } catch (ignored: Exception) {
    }
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@Composable
fun SovereignBackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(0) } // 0 = back up, 1 = restore
    var rootedForRestore by remember { mutableStateOf(false) }

    // Backup state
    var apps by remember { mutableStateOf<List<BackupAppInfo>>(emptyList()) }
    var appsLoaded by remember { mutableStateOf(false) }
    var appsFailed by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var extraFiles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var exporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf("") }
    var exportResult by remember { mutableStateOf<String?>(null) }

    // Restore state
    var restoreTreeUri by remember { mutableStateOf<Uri?>(null) }
    var restoreDirId by remember { mutableStateOf<String?>(null) }
    var manifest by remember { mutableStateOf<BackupManifest?>(null) }
    var restoreNote by remember { mutableStateOf<String?>(null) }
    val installResults = remember { mutableStateMapOf<String, String>() }
    var installingPkg by remember { mutableStateOf<String?>(null) }
    var installingAll by remember { mutableStateOf(false) }
    var installAllProgress by remember { mutableStateOf("") }
    var cancelInstallAll by remember { mutableStateOf(false) }
    var copyingFiles by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var copyFilesResult by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val list = loadInstalledUserApps(context)
            apps = list.orEmpty()
            appsFailed = list == null
        }
        appsLoaded = true
        rootedForRestore = withContext(Dispatchers.IO) { RootBackup.available() }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            extraFiles = extraFiles + uris
            for (uri in uris) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: Exception) {
                    // Live grant still covers this session.
                }
            }
        }
    }

    val backupFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null && !exporting) {
            val chosen = apps.filter { selected[it.packageName] == true }
            exporting = true
            exportResult = null
            exportProgress = tr(R.string.ota_starting)
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    exportBackup(context, treeUri, chosen, extraFiles) { doneCount, total, label ->
                        exportProgress = tr(R.string.auto_backing_up_of, label, doneCount, total)
                    }
                }
                exporting = false
                exportProgress = ""
                BackupLog.log(context, "backup", "export finished: ${outcome.message}")
                exportResult = outcome.message
            }
        }
    }

    val restoreFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            restoreNote = tr(R.string.auto_reading_backup)
            scope.launch {
                val read = withContext(Dispatchers.IO) {
                    readBackupManifest(context, treeUri)
                }
                if (read == null) {
                    manifest = null
                    restoreTreeUri = null
                    restoreDirId = null
                    restoreNote = tr(R.string.auto_that_folder_doesnt_hold_a_sovereign_backup)
                } else {
                    manifest = read.first
                    restoreDirId = read.second
                    restoreTreeUri = treeUri
                    installResults.clear()
                    restoreNote = null
                }
            }
        }
    }

    val logsSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            out.write(BackupLog.read(context).toByteArray(Charsets.UTF_8))
                        }
                    } catch (ignored: Exception) {
                    }
                }
            }
        }
    }

    val filesDestPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { destTreeUri ->
        val treeUri = restoreTreeUri
        val dirId = restoreDirId
        val man = manifest
        if (destTreeUri != null && treeUri != null && dirId != null && man != null && !copyingFiles) {
            copyingFiles = true
            copyFilesResult = null
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    copyBackupFilesOut(context, treeUri, dirId, man.extraFileNames, destTreeUri)
                }
                copyingFiles = false
                copyFilesResult = result
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onBack() }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                M3Text(
                    text = tr(R.string.back_to_tools),
                    color = sovereignAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            TabHeader("💾", tr(R.string.lbl_sovereign_backup), tr(R.string.auto_save_your_apps_and_files_restore_them_anyw))
            InfoCard(tr(R.string.lbl_what_this_tier_does)) {
                M3Text(
                    text = tr(R.string.auto_backs_up_your_installed_apps_the_apk_files),
                    color = Color.Gray,
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            RootSnapshotCard()
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                M3Button(
                    onClick = { mode = 0 },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == 0) sovereignAccent else Color(0xFF2A2A2E),
                        contentColor = if (mode == 0) Color.Black else Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { M3Text(tr(R.string.auto_back_up)) }
                M3Button(
                    onClick = { mode = 1 },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == 1) sovereignAccent else Color(0xFF2A2A2E),
                        contentColor = if (mode == 1) Color.Black else Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { M3Text(tr(R.string.restore)) }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            InfoCard(tr(R.string.lbl_backup_logs)) {
                M3Text(
                    text = tr(R.string.auto_every_backup_and_install_step_is_written_t),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    M3Button(
                        onClick = {
                            logText = BackupLog.read(context)
                            showLogs = !showLogs
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sovereignAccent,
                            contentColor = Color.Black
                        )
                    ) { M3Text(if (showLogs) tr(R.string.auto_hide_logs) else tr(R.string.auto_view_logs)) }
                    M3Button(
                        onClick = { logsSaver.launch("sovereign-backup-log.txt") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sovereignAccent,
                            contentColor = Color.Black
                        )
                    ) { M3Text(tr(R.string.auto_save_logs)) }
                    M3Button(
                        onClick = {
                            BackupLog.clear(context)
                            logText = ""
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.DarkGray,
                            contentColor = Color.White
                        )
                    ) { M3Text(tr(R.string.clear)) }
                }
                if (showLogs) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        M3Text(
                            text = logText.ifEmpty { tr(R.string.auto_log_is_empty) },
                            color = Color.LightGray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (mode == 0) {
            item {
                val chosenCount = apps.count { selected[it.packageName] == true }
                val chosenBytes = apps.filter { selected[it.packageName] == true }.sumOf { it.totalBytes }
                InfoCard(tr(R.string.lbl_your_apps)) {
                    if (!appsLoaded) {
                        M3Text(text = tr(R.string.auto_reading_your_apps), color = Color.Gray, fontSize = 13.sp)
                    } else if (appsFailed) {
                        M3Text(text = tr(R.string.auto_apps_list_failed_reopen), color = Color.Gray, fontSize = 13.sp)
                    } else {
                        M3Text(
                            text = tr(R.string.auto_apps_installed_picked_to_back_up, apps.size, chosenCount, formatBackupBytes(chosenBytes)),
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                        FlowRow {
                            TextButton(onClick = {
                                for (app in apps) selected[app.packageName] = true
                            }) { M3Text(tr(R.string.auto_select_all), color = sovereignAccent) }
                            TextButton(onClick = { selected.clear() }) {
                                M3Text(tr(R.string.tf_clear_all), color = sovereignAccent)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            items(apps) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selected[app.packageName] = selected[app.packageName] != true
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = selected[app.packageName] == true,
                        onCheckedChange = { selected[app.packageName] = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        M3Text(text = app.label, color = Color.White, fontSize = 15.sp)
                        M3Text(
                            text = "${app.packageName} · v${app.versionName}",
                            color = Color.Gray,
                            fontSize = 11.sp
                        )
                    }
                    M3Text(
                        text = formatBackupBytes(app.totalBytes),
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
            item {
                Spacer(modifier = Modifier.height(8.dp))
                InfoCard(tr(R.string.lbl_extra_files)) {
                    M3Text(
                        text = if (extraFiles.isEmpty()) {
                            tr(R.string.auto_no_extra_files_picked_add_photos_documents)
                        } else {
                            tr(R.string.auto_file_s_picked, extraFiles.size)
                        },
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                    TextButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                        M3Text(tr(R.string.auto_add_files), color = sovereignAccent)
                    }
                    if (extraFiles.isNotEmpty()) {
                        TextButton(onClick = { extraFiles = emptyList() }) {
                            M3Text(tr(R.string.auto_clear_files), color = sovereignAccent)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                val chosenCount = apps.count { selected[it.packageName] == true }
                M3Button(
                    onClick = { backupFolderPicker.launch(null) },
                    enabled = !exporting && (chosenCount > 0 || extraFiles.isNotEmpty()),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sovereignAccent,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    M3Text(if (exporting) tr(R.string.sb_running) else tr(R.string.auto_choose_folder_back_up))
                }
                if (exporting) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        color = sovereignAccent,
                        modifier = Modifier.fillMaxWidth()
                    )
                    M3Text(text = exportProgress, color = Color.Gray, fontSize = 12.sp)
                }
                exportResult?.let { result ->
                    Spacer(modifier = Modifier.height(8.dp))
                    M3Text(text = result, color = Color.White, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        } else {
            item {
                InfoCard(tr(R.string.lbl_open_a_backup)) {
                    M3Text(
                        text = tr(R.string.auto_pick_the_folder_that_holds_the_backup_the),
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    M3Button(
                        onClick = { restoreFolderPicker.launch(null) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sovereignAccent,
                            contentColor = Color.Black
                        )
                    ) { M3Text(tr(R.string.auto_choose_backup_folder)) }
                    restoreNote?.let { note ->
                        Spacer(modifier = Modifier.height(4.dp))
                        M3Text(text = note, color = Color.Gray, fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            val man = manifest
            if (man != null) {
                item {
                    M3Text(
                        text = tr(R.string.auto_backup_from_app_s, man.createdAtLabel, man.apps.size),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                item {
                    val missingCount = man.apps.count {
                        packageVersionCode(context.packageManager, it.packageName) < it.versionCode
                    }
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        M3Button(
                            onClick = {
                                val treeUri = restoreTreeUri
                                val dirId = restoreDirId
                                if (treeUri != null && dirId != null && !installingAll && installingPkg == null) {
                                    val missing = man.apps.filter {
                                        packageVersionCode(context.packageManager, it.packageName) < it.versionCode
                                    }
                                    if (missing.isNotEmpty()) {
                                        installingAll = true
                                        cancelInstallAll = false
                                        installAllProgress = tr(R.string.ota_starting)
                                        scope.launch {
                                            val rooted = withContext(Dispatchers.IO) { RootBackup.available() }
                                            var doneCount = 0
                                            var haltNote: String? = null
                                            for (entry in missing) {
                                                if (cancelInstallAll) break
                                                doneCount++
                                                installAllProgress =
                                                    if (rooted) tr(R.string.auto_installing_of_root_no_prompts, doneCount, missing.size, entry.label)
                                                    else tr(R.string.auto_installing_of, doneCount, missing.size, entry.label)
                                                installingPkg = entry.packageName
                                                val result = withContext(Dispatchers.IO) {
                                                    if (rooted) rootInstallBackupApp(context, treeUri, dirId, entry)
                                                    else installBackupApp(context, treeUri, dirId, entry)
                                                }
                                                installResults[entry.packageName] = result
                                                installingPkg = null
                                                if (result == noInstallPermission()) {
                                                    haltNote = tr(R.string.auto_stopped_sovereign_needs_the_install_permis)
                                                    break
                                                }
                                                if (result == noAnswerFor(entry.label)) {
                                                    haltNote = tr(R.string.auto_stopped_one_install_never_answered_so_no_m)
                                                    break
                                                }
                                            }
                                            installAllProgress = haltNote ?: if (cancelInstallAll) {
                                                tr(R.string.auto_stopped_after_of_app_s_each_row_below_show, doneCount, missing.size)
                                            } else {
                                                tr(R.string.auto_install_all_finished_went_through_app_s_ea, doneCount)
                                            }
                                            installingAll = false
                                        }
                                    }
                                }
                            },
                            enabled = !installingAll && installingPkg == null && missingCount > 0,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = sovereignAccent,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            M3Text(
                                if (installingAll) tr(R.string.fp_installing)
                                else if (missingCount > 0) tr(R.string.auto_install_all_missing_apps, missingCount)
                                else tr(R.string.auto_everything_is_installed)
                            )
                        }
                        if (installingAll) {
                            Spacer(modifier = Modifier.height(4.dp))
                            M3Button(
                                onClick = { cancelInstallAll = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.DarkGray,
                                    contentColor = Color.White
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) { M3Text(tr(R.string.auto_stop_after_current_app)) }
                        }
                        if (installAllProgress.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            M3Text(text = installAllProgress, color = Color.Gray, fontSize = 12.sp)
                        }
                        M3Text(
                            text = if (rootedForRestore)
                                tr(R.string.auto_sovereign_has_root_so_every_app_installs_s)
                            else
                                tr(R.string.auto_android_still_shows_its_own_install_prompt),
                            color = Color.Gray,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                items(man.apps) { entry ->
                    val installedCode = packageVersionCode(context.packageManager, entry.packageName)
                    val status = when {
                        installedCode < 0 -> tr(R.string.sv_not_installed)
                        installedCode >= entry.versionCode -> tr(R.string.auto_installed_v_or_newer, installedCode)
                        else -> tr(R.string.auto_older_version_installed)
                    }
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                M3Text(text = entry.label, color = Color.White, fontSize = 15.sp)
                                M3Text(
                                    text = "${entry.packageName} · backup v${entry.versionName} · ${formatBackupBytes(entry.totalBytes)}",
                                    color = Color.Gray,
                                    fontSize = 11.sp
                                )
                                M3Text(text = status, color = Color.Gray, fontSize = 11.sp)
                            }
                            M3Button(
                                onClick = {
                                    val treeUri = restoreTreeUri
                                    val dirId = restoreDirId
                                    if (treeUri != null && dirId != null && installingPkg == null && !installingAll) {
                                        installingPkg = entry.packageName
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                if (RootBackup.available()) rootInstallBackupApp(context, treeUri, dirId, entry)
                                                else installBackupApp(context, treeUri, dirId, entry)
                                            }
                                            installResults[entry.packageName] = result
                                            installingPkg = null
                                        }
                                    }
                                },
                                enabled = installingPkg == null && !installingAll,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = sovereignAccent,
                                    contentColor = Color.Black
                                )
                            ) {
                                M3Text(if (installingPkg == entry.packageName) "..." else tr(R.string.ff_install))
                            }
                        }
                        installResults[entry.packageName]?.let { result ->
                            M3Text(text = result, color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
                if (man.extraFileNames.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        InfoCard(tr(R.string.lbl_files_in_this_backup)) {
                            for (name in man.extraFileNames) {
                                M3Text(text = name, color = Color.White, fontSize = 13.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            M3Button(
                                onClick = { filesDestPicker.launch(null) },
                                enabled = !copyingFiles,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = sovereignAccent,
                                    contentColor = Color.Black
                                )
                            ) {
                                M3Text(if (copyingFiles) tr(R.string.auto_copying) else tr(R.string.auto_copy_files_to_a_folder))
                            }
                            copyFilesResult?.let { result ->
                                Spacer(modifier = Modifier.height(4.dp))
                                M3Text(text = result, color = Color.Gray, fontSize = 12.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

private fun copyBackupFilesOut(
    context: Context,
    treeUri: Uri,
    backupDirId: String,
    fileNames: List<String>,
    destTreeUri: Uri
): String {
    val filesDirId = findChildDocument(context, treeUri, backupDirId, "files")
        ?: return tr(R.string.auto_couldnt_find_the_files_folder_in_this_back)
    val destRootId = rootDocumentId(destTreeUri)
    var copied = 0
    for (name in fileNames) {
        val sourceId = findChildDocument(context, treeUri, filesDirId, name) ?: continue
        val destId = createChildDocument(
            context, destTreeUri, destRootId, "application/octet-stream", name
        ) ?: return tr(R.string.auto_stopped_after_file_s_couldnt_create_in_the, copied, name)
        try {
            context.contentResolver.openInputStream(treeDocumentUri(treeUri, sourceId))?.use { input ->
                context.contentResolver.openOutputStream(treeDocumentUri(destTreeUri, destId))?.use { out ->
                    input.copyTo(out)
                }
            }
            copied++
        } catch (e: Exception) {
            return tr(R.string.auto_stopped_after_file_s_copying_failed, copied, name, e.message ?: "unknown error")
        }
    }
    return tr(R.string.auto_copied_of_file_s, copied, fileNames.size)
}

private fun noInstallPermission() = tr(R.string.auto_android_hasnt_given_sovereign_permission_t)
private fun noAnswerFor(label: String) = tr(R.string.auto_was_handed_to_androids_installer_but_sover, label)
