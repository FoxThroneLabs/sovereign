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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

private fun loadInstalledUserApps(context: Context): List<BackupAppInfo> {
    val pm = context.packageManager
    val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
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
    ) ?: return ExportOutcome(false, "Couldn't create the backup folder in the place you picked. Try a local folder or a USB drive.")

    val appsDirId = createChildDocument(
        context, treeUri, backupDirId,
        DocumentsContract.Document.MIME_TYPE_DIR, "apps"
    ) ?: return ExportOutcome(false, "Couldn't create the apps folder inside the backup.")

    val manifestApps = JSONArray()
    var done = 0
    for (app in selectedApps) {
        onProgress(done, selectedApps.size, app.label)
        val appDirId = createChildDocument(
            context, treeUri, appsDirId,
            DocumentsContract.Document.MIME_TYPE_DIR, app.packageName
        ) ?: return ExportOutcome(false, "Stopped at ${app.label}: couldn't create its folder.")
        val fileNames = JSONArray()
        var copiedBytes = 0L
        app.apkPaths.forEachIndexed { index, path ->
            val fileName = if (index == 0) "base.apk" else "split_$index.apk"
            val docId = createChildDocument(
                context, treeUri, appDirId, "application/vnd.android.package-archive", fileName
            ) ?: return ExportOutcome(false, "Stopped at ${app.label}: couldn't create $fileName.")
            val docUri = treeDocumentUri(treeUri, docId)
            try {
                cr.openOutputStream(docUri)?.use { out ->
                    File(path).inputStream().use { input -> copiedBytes += input.copyTo(out) }
                } ?: return ExportOutcome(false, "Stopped at ${app.label}: couldn't open $fileName for writing.")
            } catch (e: Exception) {
                return ExportOutcome(false, "Stopped at ${app.label}: ${e.message ?: "copy failed"}")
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
        ) ?: return ExportOutcome(false, "Apps are backed up, but the files folder couldn't be created.")
        for (fileUri in extraFiles) {
            val name = queryDisplayName(context, fileUri)
            val docId = createChildDocument(
                context, treeUri, filesDirId, "application/octet-stream", name
            ) ?: return ExportOutcome(false, "Apps are backed up, but $name couldn't be added.")
            val docUri = treeDocumentUri(treeUri, docId)
            try {
                cr.openInputStream(fileUri)?.use { input ->
                    cr.openOutputStream(docUri)?.use { out -> input.copyTo(out) }
                }
            } catch (e: Exception) {
                return ExportOutcome(false, "Apps are backed up, but copying $name failed: ${e.message ?: "unknown error"}")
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
    ) ?: return ExportOutcome(false, "Apps were copied, but the backup list (manifest.json) couldn't be written, so this backup can't be restored from. Delete the partial folder and try again.")
    val manifestUri = treeDocumentUri(treeUri, manifestId)
    cr.openOutputStream(manifestUri)?.use { out ->
        out.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
    }
    val totalApps = selectedApps.size
    val filesNote = if (extraFiles.isNotEmpty()) " and ${extraFiles.size} file(s)" else ""
    return ExportOutcome(true, "Backup done: $totalApps app(s)$filesNote saved in SovereignBackup-$stamp.")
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
// Restore install (PackageInstaller session, user confirms in system prompt)
// ---------------------------------------------------------------------------

private suspend fun installBackupApp(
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
        return "Android hasn't given Sovereign permission to install apps. Allow \"Install unknown apps\" for Sovereign, then tap Install again."
    }
    val appsDirId = findChildDocument(context, treeUri, backupDirId, "apps")
        ?: return "Couldn't find the apps folder in this backup."
    val appDirId = findChildDocument(context, treeUri, appsDirId, app.packageName)
        ?: return "Couldn't find ${app.label}'s folder in this backup."
    val fileUris = mutableListOf<Uri>()
    for (name in app.fileNames) {
        val docId = findChildDocument(context, treeUri, appDirId, name)
            ?: return "Couldn't find $name in this backup."
        fileUris.add(treeDocumentUri(treeUri, docId))
    }
    return runBackupInstallSession(appContext, fileUris, app)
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
        val opened = installer.openSession(installer.createSession(params))
        session = opened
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
        return "Couldn't hand ${app.label} to the installer: ${e.message ?: "unknown error"}"
    }

    val activeSession = session ?: return "Couldn't open an install session for ${app.label}."
    val action = "com.sovereign.app.BACKUP_INSTALL_STATUS"
    val outcome = withTimeoutOrNull(180_000L) {
        suspendCancellableCoroutine<String> { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiveContext: Context, intent: Intent) {
                    val status = intent.getIntExtra(
                        PackageInstaller.EXTRA_STATUS,
                        PackageInstaller.STATUS_FAILURE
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
                                continuation.resume("failed:" + (reason ?: "installer error $status"))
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
                    continuation.resume("failed:" + (e.message ?: "couldn't start the install"))
                }
            }
        }
    }
    try {
        activeSession.close()
    } catch (ignored: Exception) {
    }
    return when {
        outcome == null ->
            "${app.label} was handed to Android's installer, but Sovereign didn't hear back in time. If you confirmed, it will finish installing -- check your app list."
        outcome == "installed" -> {
            if (packageVersionCode(context.packageManager, app.packageName) >= 0) {
                "${app.label} installed and confirmed."
            } else {
                "The installer reported success for ${app.label}, but Sovereign couldn't confirm the package afterwards. Check your app list."
            }
        }
        outcome == "cancelled" -> "Install of ${app.label} was cancelled in the system installer -- nothing was installed."
        outcome.startsWith("failed:") -> "The system installer couldn't install ${app.label}: ${outcome.removePrefix("failed:")}"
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

    // Backup state
    var apps by remember { mutableStateOf<List<BackupAppInfo>>(emptyList()) }
    var appsLoaded by remember { mutableStateOf(false) }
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
    var copyingFiles by remember { mutableStateOf(false) }
    var copyFilesResult by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            apps = loadInstalledUserApps(context)
        }
        appsLoaded = true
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
            exportProgress = "Starting..."
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    exportBackup(context, treeUri, chosen, extraFiles) { doneCount, total, label ->
                        exportProgress = "Backing up $label ($doneCount of $total)"
                    }
                }
                exporting = false
                exportProgress = ""
                exportResult = outcome.message
            }
        }
    }

    val restoreFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            restoreNote = "Reading backup..."
            scope.launch {
                val read = withContext(Dispatchers.IO) {
                    readBackupManifest(context, treeUri)
                }
                if (read == null) {
                    manifest = null
                    restoreTreeUri = null
                    restoreDirId = null
                    restoreNote = "That folder doesn't hold a Sovereign backup I can read (no manifest.json found)."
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
                    text = "← Back to Tools",
                    color = sovereignAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            TabHeader("💾", "Sovereign Backup", "Save your apps and files, restore them anywhere")
            InfoCard("What this tier does") {
                M3Text(
                    text = "Backs up your installed apps (the APK files) and any files you pick, into a folder you choose -- a USB drive, an SD card, anywhere. On the new phone or ROM, open the same folder here and reinstall everything. " +
                        "App data (logins, settings inside other apps) can't be read without root -- the full root snapshot below captures all of it.",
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
                ) { M3Text("Back up") }
                M3Button(
                    onClick = { mode = 1 },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == 1) sovereignAccent else Color(0xFF2A2A2E),
                        contentColor = if (mode == 1) Color.Black else Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { M3Text("Restore") }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (mode == 0) {
            item {
                val chosenCount = apps.count { selected[it.packageName] == true }
                val chosenBytes = apps.filter { selected[it.packageName] == true }.sumOf { it.totalBytes }
                InfoCard("Your apps") {
                    if (!appsLoaded) {
                        M3Text(text = "Reading your apps...", color = Color.Gray, fontSize = 13.sp)
                    } else {
                        M3Text(
                            text = "${apps.size} apps installed. $chosenCount picked, ${formatBackupBytes(chosenBytes)} to back up.",
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                        Row {
                            TextButton(onClick = {
                                for (app in apps) selected[app.packageName] = true
                            }) { M3Text("Select all", color = sovereignAccent) }
                            TextButton(onClick = { selected.clear() }) {
                                M3Text("Select none", color = sovereignAccent)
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
                InfoCard("Extra files") {
                    M3Text(
                        text = if (extraFiles.isEmpty()) {
                            "No extra files picked. Add photos, documents, anything you want carried over."
                        } else {
                            "${extraFiles.size} file(s) picked."
                        },
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                    TextButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                        M3Text("Add files", color = sovereignAccent)
                    }
                    if (extraFiles.isNotEmpty()) {
                        TextButton(onClick = { extraFiles = emptyList() }) {
                            M3Text("Clear files", color = sovereignAccent)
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
                    M3Text(if (exporting) "Backing up..." else "Choose folder & back up")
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
                InfoCard("Open a backup") {
                    M3Text(
                        text = "Pick the folder that holds the backup (the SovereignBackup folder, or the folder above it).",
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
                    ) { M3Text("Choose backup folder") }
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
                        text = "Backup from ${man.createdAtLabel} · ${man.apps.size} app(s)",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                items(man.apps) { entry ->
                    val installedCode = packageVersionCode(context.packageManager, entry.packageName)
                    val status = when {
                        installedCode < 0 -> "Not installed"
                        installedCode >= entry.versionCode -> "Installed (v$installedCode or newer)"
                        else -> "Older version installed"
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
                                    if (treeUri != null && dirId != null && installingPkg == null) {
                                        installingPkg = entry.packageName
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                installBackupApp(context, treeUri, dirId, entry)
                                            }
                                            installResults[entry.packageName] = result
                                            installingPkg = null
                                        }
                                    }
                                },
                                enabled = installingPkg == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = sovereignAccent,
                                    contentColor = Color.Black
                                )
                            ) {
                                M3Text(if (installingPkg == entry.packageName) "..." else "Install")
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
                        InfoCard("Files in this backup") {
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
                                M3Text(if (copyingFiles) "Copying..." else "Copy files to a folder")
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
        ?: return "Couldn't find the files folder in this backup."
    val destRootId = rootDocumentId(destTreeUri)
    var copied = 0
    for (name in fileNames) {
        val sourceId = findChildDocument(context, treeUri, filesDirId, name) ?: continue
        val destId = createChildDocument(
            context, destTreeUri, destRootId, "application/octet-stream", name
        ) ?: return "Stopped after $copied file(s): couldn't create $name in the folder you picked."
        try {
            context.contentResolver.openInputStream(treeDocumentUri(treeUri, sourceId))?.use { input ->
                context.contentResolver.openOutputStream(treeDocumentUri(destTreeUri, destId))?.use { out ->
                    input.copyTo(out)
                }
            }
            copied++
        } catch (e: Exception) {
            return "Stopped after $copied file(s): copying $name failed (${e.message ?: "unknown error"})."
        }
    }
    return "Copied $copied of ${fileNames.size} file(s)."
}
