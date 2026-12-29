package com.sovereign.app

// Sovereign Snapshot -- ROOT tier (Claude's lane, 2026-12-22, from the team's
// "root data engine" handoff spec). This is the "full system snapshot, and I
// mean everything" layer that sits on top of Muse's non-root BackupTool.kt:
// that tier moves APKs + picked files; this tier adds the DATA -- every user
// app's private data, its external data, shared internal storage, and a
// reference + restore of system settings -- using root.
//
// It is self-contained (its own SAF + app-enumeration helpers) so it needs
// only a one-line call added to Muse's SovereignBackupScreen and never fights
// that file.
//
// Format, written into the user-picked SAF folder (matches the spec):
//
//   SovereignSnapshot-<yyyyMMdd-HHmm>/
//     manifest.json
//     apps/<pkg>/
//       base.apk, split_1.apk, ...        (self-contained reinstall)
//       data.tar.gz                        (/data/user/0/<pkg> [+ _de])
//       external.tar.gz                    (Android/{data,obb,media}/<pkg>)
//     storage/shared.tar.gz                (/data/media/0 minus per-app Android/)
//     settings/{global,secure,system}.txt  (reference + restore source)
//
// Restore order (matters): install APKs -> force-stop -> extract data ->
// chown to the app's NEW uid (uids change per install) -> restorecon the tree
// -> external data. Honest per-app verdicts, like tier 1.
//
// Honest limits (shown in the UI): keystore-bound secrets do not travel (true
// of SeedVault and nandroid too); this is an app-level snapshot from inside
// the running system, not a partition image; some apps detect restored data
// and still demand a fresh login.

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.Text as M3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object RootBackup {

    // Settings keys that identify the device; re-applying them on a restore can
    // wedge a phone (lost provisioning, mismatched android_id). We capture them
    // to the reference dump but never re-apply them. Everything else restores.
    private val SETTINGS_BRICK_KEYS = setOf(
        "android_id", "device_provisioned", "user_setup_complete",
        "setup_wizard_has_run", "bluetooth_address", "adb_enabled"
    )

    data class SnapApp(
        val packageName: String,
        val label: String,
        val versionName: String,
        val versionCode: Long,
        val apkPaths: List<String>
    )

    data class Progress(val phase: String, val done: Int, val total: Int)

    data class Outcome(val ok: Boolean, val message: String)

    data class SnapOptions(
        val storage: Boolean = true,
        val settings: Boolean = true,
        val home: Boolean = true,
        val wifi: Boolean = false,
        val messages: Boolean = false,
        val permissions: Boolean = false,
        val magisk: Boolean = false
    )

    // -----------------------------------------------------------------------
    // Capability
    // -----------------------------------------------------------------------

    suspend fun available(): Boolean = RootShell.isRooted()

    private suspend fun rootOk(cmd: String): Boolean {
        val out = RootShell.execute(cmd)
        return !out.startsWith("Error")
    }

    // -----------------------------------------------------------------------
    // App enumeration (all third-party apps, regardless of android:allowBackup
    // -- ignoring that opt-out is the whole point versus the stock backup API).
    // Our own package is skipped: we can't safely restore our data onto the
    // running app, and the APK is delivered by the updater, not a snapshot.
    // -----------------------------------------------------------------------

    /** Null when Android didn't give the list of apps. */
    fun enumerateUserApps(context: Context): List<SnapApp>? {
        val pm = context.packageManager
        val self = context.packageName
        val out = mutableListOf<SnapApp>()
        for (app in InstalledApps.apps(context) ?: return null) {
            if (app.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            if (app.packageName == self) continue
            val apks = mutableListOf<String>()
            app.sourceDir?.let { apks.add(it) }
            app.splitSourceDirs?.let { for (s in it) if (s != null) apks.add(s) }
            if (apks.isEmpty()) continue
            val pi = try { pm.getPackageInfo(app.packageName, 0) } catch (e: Exception) { null }
            val vc = if (pi == null) -1L else
                if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                else @Suppress("DEPRECATION") pi.versionCode.toLong()
            out.add(
                SnapApp(
                    packageName = app.packageName,
                    label = pm.getApplicationLabel(app).toString(),
                    versionName = pi?.versionName ?: "",
                    versionCode = vc,
                    apkPaths = apks
                )
            )
        }
        return out.sortedBy { it.label.lowercase(Locale.US) }
    }

    /** The current default launcher (package, label), whose data holds the home layout. */
    private fun defaultLauncher(context: Context): Pair<String, String>? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        val pkg = ri.activityInfo?.packageName ?: return null
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg }
        return pkg to label
    }

    // -----------------------------------------------------------------------
    // SAF helpers (DocumentsContract only -- self-contained, no shared deps)
    // -----------------------------------------------------------------------

    private fun docUri(tree: Uri, id: String) =
        DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun mkdir(ctx: Context, tree: Uri, parentId: String, name: String): String? = try {
        DocumentsContract.createDocument(
            ctx.contentResolver, docUri(tree, parentId),
            DocumentsContract.Document.MIME_TYPE_DIR, name
        )?.let { DocumentsContract.getDocumentId(it) }
    } catch (e: Exception) { null }

    private fun mkfile(ctx: Context, tree: Uri, parentId: String, mime: String, name: String): String? = try {
        DocumentsContract.createDocument(
            ctx.contentResolver, docUri(tree, parentId), mime, name
        )?.let { DocumentsContract.getDocumentId(it) }
    } catch (e: Exception) { null }

    private fun child(ctx: Context, tree: Uri, parentId: String, name: String): String? {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        try {
            ctx.contentResolver.query(kids, proj, null, null, null)?.use { c ->
                val di = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val ni = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (c.moveToNext()) if (c.getString(ni) == name) return c.getString(di)
            }
        } catch (e: Exception) { return null }
        return null
    }

    /** Copy a local file into a SAF document (creating it under parentId). */
    private fun pushToSaf(ctx: Context, tree: Uri, parentId: String, mime: String, name: String, local: File): Boolean {
        val id = mkfile(ctx, tree, parentId, mime, name) ?: return false
        return try {
            ctx.contentResolver.openOutputStream(docUri(tree, id))?.use { out ->
                local.inputStream().use { it.copyTo(out) }
            } != null
        } catch (e: Exception) { false }
    }

    private fun writeText(ctx: Context, tree: Uri, parentId: String, name: String, text: String): Boolean {
        val id = mkfile(ctx, tree, parentId, "text/plain", name) ?: return false
        return try {
            ctx.contentResolver.openOutputStream(docUri(tree, id))?.use { it.write(text.toByteArray()) }
            true
        } catch (e: Exception) { false }
    }

    /** Pull a SAF document down to a local file (the reverse bridge, for restore). */
    private fun pullFromSaf(ctx: Context, tree: Uri, fileId: String, local: File): Boolean = try {
        ctx.contentResolver.openInputStream(docUri(tree, fileId))?.use { input ->
            local.outputStream().use { input.copyTo(it) }
        } != null
    } catch (e: Exception) { false }

    // -----------------------------------------------------------------------
    // Root <-> app bridge. sovereignd returns captured stdout as a String, which
    // would OOM/corrupt a multi-GB tar, so root writes the archive to a temp the
    // app can read (its own external files dir), the app streams it to SAF, then
    // the temp is removed. Restore runs the bridge in reverse.
    // -----------------------------------------------------------------------

    private fun tempDir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(null), "snap_tmp")
        d.mkdirs()
        return d
    }

    /** Run a root pipeline that writes [temp]; success = temp exists and is non-empty. */
    private suspend fun rootWrite(cmd: String, temp: File): Boolean {
        temp.delete()
        RootShell.execute("$cmd ; chmod 0666 '${temp.absolutePath}' 2>/dev/null")
        return temp.exists() && temp.length() > 0
    }

    private suspend fun sha256(temp: File): String {
        val out = RootShell.execute("sha256sum '${temp.absolutePath}'")
        if (out.startsWith("Error")) return ""
        return out.trim().substringBefore(' ')
    }

    // -----------------------------------------------------------------------
    // Extras (Google-free, opt-in). Each is self-contained: capture writes under
    // extras/<name>/, restore reads it back. These cover the gaps a Google
    // account restore leaves (or the whole thing on a GApps-less ROM).
    // -----------------------------------------------------------------------

    // Wi-Fi: the saved-network store (SSIDs + credentials). Sensitive -- it's why
    // the UI warns to keep the backup private.
    private suspend fun captureWifi(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        val dirId = mkdir(ctx, tree, extrasId, "wifi") ?: return false
        var any = false
        for (src in listOf(
            "/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml",
            "/data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml",
            "/data/misc/wifi/WifiConfigStore.xml"
        )) {
            val name = src.substringAfterLast('/')
            val t = File(tmp, "wifi-$name")
            if (rootWrite("[ -f '$src' ] && cat '$src' > '${t.absolutePath}'", t)) {
                if (pushToSaf(ctx, tree, dirId, "text/xml", name, t)) any = true
                t.delete()
            }
        }
        return any
    }

    private suspend fun restoreWifi(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        val dirId = child(ctx, tree, extrasId, "wifi") ?: return false
        val targets = mapOf(
            "WifiConfigStore.xml" to listOf(
                "/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml",
                "/data/misc/wifi/WifiConfigStore.xml"
            ),
            "WifiConfigStoreSoftAp.xml" to listOf(
                "/data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml"
            )
        )
        var any = false
        for ((name, dests) in targets) {
            val fid = child(ctx, tree, dirId, name) ?: continue
            val t = File(tmp, "wifi-$name")
            if (!pullFromSaf(ctx, tree, fid, t)) continue
            for (dest in dests) {
                if (rootOk("[ -d '${dest.substringBeforeLast('/')}' ]")) {
                    RootShell.execute("cp '${t.absolutePath}' '$dest'")
                    RootShell.execute("chown system:system '$dest'")
                    RootShell.execute("chmod 0600 '$dest'")
                    RootShell.execute("restorecon '$dest'")
                    any = true
                    break
                }
            }
            t.delete()
        }
        return any
    }

    // Texts: the telephony provider's databases (SMS/MMS, APNs). Contained --
    // replacing this provider's data doesn't touch contacts.
    private suspend fun captureMessages(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        val dirId = mkdir(ctx, tree, extrasId, "messages") ?: return false
        val t = File(tmp, "telephony.tar.gz")
        val cmd = "sh -c \"tar -cf - -C /data/data/com.android.providers.telephony databases 2>/dev/null\" 2>/dev/null | gzip -1 > '${t.absolutePath}'"
        if (rootWrite(cmd, t)) {
            val ok = pushToSaf(ctx, tree, dirId, "application/gzip", "telephony.tar.gz", t)
            t.delete(); return ok
        }
        return false
    }

    private suspend fun restoreMessages(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        val dirId = child(ctx, tree, extrasId, "messages") ?: return false
        val fid = child(ctx, tree, dirId, "telephony.tar.gz") ?: return false
        val t = File(tmp, "telephony.tar.gz")
        if (!pullFromSaf(ctx, tree, fid, t)) return false
        val pkg = "com.android.providers.telephony"
        RootShell.execute("am force-stop $pkg")
        RootShell.execute("chmod 0644 '${t.absolutePath}'")
        RootShell.execute("sh -c \"gzip -dc '${t.absolutePath}' | tar -xf - -C /data/data/$pkg\"")
        val uid = RootShell.execute("stat -c %u /data/data/$pkg").trim()
        if (uid.isNotEmpty() && !uid.startsWith("Error"))
            RootShell.execute("chown -R $uid:$uid /data/data/$pkg/databases")
        RootShell.execute("restorecon -R /data/data/$pkg")
        t.delete()
        return true
    }

    // Per-app permissions + special access (appops). Re-granted on restore so
    // you don't re-approve dozens of prompts; failures are harmless.
    private suspend fun capturePermissions(ctx: Context, tree: Uri, extrasId: String, apps: List<SnapApp>): Boolean {
        val dirId = mkdir(ctx, tree, extrasId, "permissions") ?: return false
        val arr = JSONArray()
        for (app in apps) {
            val pkg = app.packageName
            val dump = RootShell.execute("dumpsys package $pkg")
            if (dump.startsWith("Error")) continue
            val granted = JSONArray()
            // Only RUNTIME permissions can be re-granted with `pm grant`; install/
            // signature perms throw "not a changeable permission type". dumpsys
            // splits them into "install permissions:" and "runtime permissions:"
            // blocks, so scope the scan to the runtime block (empty if absent).
            val runtimeBlock = dump.substringAfter("runtime permissions:", "")
            Regex("([\\w.]+): granted=true").findAll(runtimeBlock).forEach { granted.put(it.groupValues[1]) }
            val ops = JSONArray()
            val opdump = RootShell.execute("cmd appops get $pkg")
            if (!opdump.startsWith("Error"))
                Regex("(?m)^\\s*([A-Z_]+): allow").findAll(opdump).forEach { ops.put(it.groupValues[1]) }
            if (granted.length() > 0 || ops.length() > 0)
                arr.put(JSONObject().put("package", pkg).put("granted", granted).put("appops", ops))
        }
        return writeText(ctx, tree, dirId, "permissions.json", arr.toString())
    }

    private suspend fun restorePermissions(ctx: Context, tree: Uri, extrasId: String): Boolean {
        val dirId = child(ctx, tree, extrasId, "permissions") ?: return false
        val fid = child(ctx, tree, dirId, "permissions.json") ?: return false
        val text = try {
            ctx.contentResolver.openInputStream(docUri(tree, fid))?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) { null } ?: return false
        val arr = try { JSONArray(text) } catch (e: Exception) { return false }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pkg = o.optString("package")
            if (!RootShell.execute("pm path $pkg").contains("package:")) continue
            o.optJSONArray("granted")?.let { for (k in 0 until it.length()) RootShell.execute("pm grant $pkg ${it.getString(k)}") }
            o.optJSONArray("appops")?.let { for (k in 0 until it.length()) RootShell.execute("cmd appops set $pkg ${it.getString(k)} allow") }
        }
        return true
    }

    // Magisk setup: /data/adb (modules, denylist, configs). Restore needs Magisk
    // already installed on the target; reboot after.
    private suspend fun captureMagisk(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        if (!rootOk("[ -d /data/adb ]")) return false
        val dirId = mkdir(ctx, tree, extrasId, "magisk") ?: return false
        val t = File(tmp, "data_adb.tar.gz")
        val cmd = "sh -c \"tar -cf - -C /data adb 2>/dev/null\" 2>/dev/null | gzip -1 > '${t.absolutePath}'"
        if (rootWrite(cmd, t)) {
            val ok = pushToSaf(ctx, tree, dirId, "application/gzip", "data_adb.tar.gz", t)
            t.delete(); return ok
        }
        return false
    }

    private suspend fun restoreMagisk(ctx: Context, tree: Uri, extrasId: String, tmp: File): Boolean {
        val dirId = child(ctx, tree, extrasId, "magisk") ?: return false
        val fid = child(ctx, tree, dirId, "data_adb.tar.gz") ?: return false
        val t = File(tmp, "data_adb.tar.gz")
        if (!pullFromSaf(ctx, tree, fid, t)) return false
        RootShell.execute("chmod 0644 '${t.absolutePath}'")
        RootShell.execute("sh -c \"gzip -dc '${t.absolutePath}' | tar -xf - -C /data\"")
        RootShell.execute("restorecon -R /data/adb")
        t.delete()
        return true
    }

    // -----------------------------------------------------------------------
    // CREATE SNAPSHOT
    // -----------------------------------------------------------------------

    suspend fun createSnapshot(
        context: Context,
        treeUri: Uri,
        opts: SnapOptions,
        onProgress: (Progress) -> Unit
    ): Outcome = withContext(Dispatchers.IO) {
        if (!RootShell.isRooted())
            return@withContext Outcome(false, tr(R.string.auto_root_isnt_available_so_the_full_snapshot_c))

        try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) { /* live grant still covers this run */ }

        val tree = treeUri
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        // Before any folder is made: a snapshot without the apps would look complete.
        val apps = enumerateUserApps(context) ?: return@withContext Outcome(false, tr(R.string.auto_apps_list_failed_reopen))
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val snapId = mkdir(context, tree, rootId, "SovereignSnapshot-$stamp")
            ?: return@withContext Outcome(false, tr(R.string.auto_couldnt_create_the_snapshot_folder_where_y))
        val appsId = mkdir(context, tree, snapId, "apps")
            ?: return@withContext Outcome(false, tr(R.string.auto_couldnt_create_the_apps_folder_in_the_snap))

        val tmp = tempDir(context)
        val manifestApps = JSONArray()
        var count = 0

        for (app in apps) {
            count++
            onProgress(Progress("Snapshotting ${app.label}", count, apps.size))
            val pkg = app.packageName
            val appId = mkdir(context, tree, appsId, pkg) ?: continue
            val entry = JSONObject().put("package", pkg).put("label", app.label)
                .put("versionName", app.versionName).put("versionCode", app.versionCode)

            // APKs (self-contained reinstall)
            val apkNames = JSONArray()
            var apkBytes = 0L
            app.apkPaths.forEachIndexed { i, path ->
                val name = if (i == 0) "base.apk" else "split_$i.apk"
                // Root reads /data/app; copy to the app-readable temp, push to SAF.
                val t = File(tmp, "$pkg-$name")
                if (rootWrite("cat '$path' > '${t.absolutePath}'", t)) {
                    if (pushToSaf(context, tree, appId, "application/vnd.android.package-archive", name, t)) {
                        apkNames.put(name); apkBytes += t.length()
                    }
                    t.delete()
                }
            }
            entry.put("apks", apkNames).put("apkBytes", apkBytes)

            // Internal data: /data/user/0/<pkg> (+ device-encrypted _de if present).
            // tar relative to the parent so the archive holds "<pkg>/...". No
            // SELinux xattrs -- restore regenerates contexts with restorecon,
            // because the appid categories in a context change with the new uid.
            val ctxLine = RootShell.execute("ls -dZ /data/user/0/$pkg 2>/dev/null").trim()
            entry.put("dataContext", ctxLine.substringBefore(' ').takeIf { !ctxLine.startsWith("Error") } ?: "")
            val dataTmp = File(tmp, "$pkg-data.tar.gz")
            val deClause = " ; [ -d /data/user_de/0/$pkg ] && tar -rf - -C /data/user_de/0 $pkg"
            val dataCmd = "sh -c \"tar -cf - -C /data/user/0 $pkg 2>/dev/null$deClause\" 2>/dev/null | gzip -1 > '${dataTmp.absolutePath}'"
            if (rootWrite(dataCmd, dataTmp)) {
                if (pushToSaf(context, tree, appId, "application/gzip", "data.tar.gz", dataTmp)) {
                    entry.put("dataBytes", dataTmp.length()).put("dataSha256", sha256(dataTmp))
                }
                dataTmp.delete()
            }

            // External data: Android/{data,obb,media}/<pkg> when present.
            val extTmp = File(tmp, "$pkg-external.tar.gz")
            val extCmd = "cd /data/media/0 && tar -cf - " +
                "\$(for d in Android/data/$pkg Android/obb/$pkg Android/media/$pkg; do [ -e \"\$d\" ] && echo \"\$d\"; done) " +
                "2>/dev/null | gzip -1 > '${extTmp.absolutePath}'"
            if (rootWrite("sh -c \"$extCmd\"", extTmp)) {
                if (pushToSaf(context, tree, appId, "application/gzip", "external.tar.gz", extTmp)) {
                    entry.put("externalBytes", extTmp.length())
                }
                extTmp.delete()
            }

            manifestApps.put(entry)
        }

        // Shared internal storage: /data/media/0 outside the per-app Android/ dirs.
        var storageIncluded = false
        if (opts.storage) {
            onProgress(Progress(tr(R.string.auto_archiving_internal_storage), apps.size, apps.size))
            val storId = mkdir(context, tree, snapId, "storage")
            val storTmp = File(tmp, "shared.tar.gz")
            // Exclude Android/ (per-app, captured above + holds our own temp).
            val storCmd = "cd /data/media/0 && tar -cf - --exclude=./Android . 2>/dev/null | gzip -1 > '${storTmp.absolutePath}'"
            if (storId != null && rootWrite("sh -c \"$storCmd\"", storTmp)) {
                if (pushToSaf(context, tree, storId, "application/gzip", "shared.tar.gz", storTmp)) storageIncluded = true
                storTmp.delete()
            }
        }

        // Settings: global/secure/system dumps (reference + restore source).
        var settingsIncluded = false
        if (opts.settings) {
            val setId = mkdir(context, tree, snapId, "settings")
            if (setId != null) {
                var any = false
                for (ns in listOf("global", "secure", "system")) {
                    val dump = RootShell.execute("settings list $ns")
                    if (!dump.startsWith("Error")) {
                        if (writeText(context, tree, setId, "$ns.txt", dump)) any = true
                    }
                }
                settingsIncluded = any
            }
        }

        // Home layout: the default launcher's data (its layout DB). Stored in a
        // per-launcher folder so each ROM's layout stays separate, and restore
        // only ever applies the one matching the launcher running on the target.
        var homeLayout: JSONObject? = null
        if (opts.home) {
            onProgress(Progress(tr(R.string.auto_saving_home_layout), apps.size, apps.size))
            val launcher = defaultLauncher(context)
            if (launcher != null) {
                val lpkg = launcher.first
                val llabel = launcher.second
                val homeId = mkdir(context, tree, snapId, "homelayouts")
                val romId = homeId?.let { mkdir(context, tree, it, lpkg) }
                if (romId != null) {
                    val t = File(tmp, "launcher-$lpkg.tar.gz")
                    if (rootWrite("sh -c \"tar -cf - -C /data/user/0 $lpkg 2>/dev/null\" 2>/dev/null | gzip -1 > '${t.absolutePath}'", t)) {
                        if (pushToSaf(context, tree, romId, "application/gzip", "launcher-data.tar.gz", t)) {
                            val rom = RootShell.execute("getprop ro.build.display.id").trim()
                            val romName = if (rom.isBlank() || rom.startsWith("Error")) (Build.DISPLAY ?: "") else rom
                            val meta = JSONObject().put("launcher", lpkg).put("launcherLabel", llabel)
                                .put("romName", romName).put("fingerprint", Build.FINGERPRINT ?: "")
                                .put("android", Build.VERSION.RELEASE ?: "")
                                .put("createdAt", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
                            writeText(context, tree, romId, "meta.json", meta.toString(2))
                            homeLayout = JSONObject().put("launcher", lpkg).put("launcherLabel", llabel).put("romName", romName)
                        }
                        t.delete()
                    }
                }
            }
        }

        // Extras (Google-free, opt-in).
        var wifiInc = false; var msgInc = false; var permInc = false; var magInc = false
        if (opts.wifi || opts.messages || opts.permissions || opts.magisk) {
            val extrasId = mkdir(context, tree, snapId, "extras")
            if (extrasId != null) {
                if (opts.wifi) { onProgress(Progress(tr(R.string.auto_saving_wi_fi), apps.size, apps.size)); wifiInc = captureWifi(context, tree, extrasId, tmp) }
                if (opts.messages) { onProgress(Progress(tr(R.string.auto_saving_texts), apps.size, apps.size)); msgInc = captureMessages(context, tree, extrasId, tmp) }
                if (opts.permissions) { onProgress(Progress(tr(R.string.auto_saving_permissions), apps.size, apps.size)); permInc = capturePermissions(context, tree, extrasId, apps) }
                if (opts.magisk) { onProgress(Progress(tr(R.string.auto_saving_magisk_setup), apps.size, apps.size)); magInc = captureMagisk(context, tree, extrasId, tmp) }
            }
        }

        // Manifest
        val manifest = JSONObject()
            .put("format", "sovereign-snapshot").put("version", 1).put("root", true)
            .put("createdAt", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
            .put("device", Build.MODEL ?: "").put("fingerprint", Build.FINGERPRINT ?: "")
            .put("android", Build.VERSION.RELEASE ?: "").put("sdk", Build.VERSION.SDK_INT)
            .put("apps", manifestApps)
            .put("storageIncluded", storageIncluded)
            .put("settingsIncluded", settingsIncluded)
            .put("homeLayout", homeLayout ?: JSONObject.NULL)
            .put("wifiIncluded", wifiInc)
            .put("messagesIncluded", msgInc)
            .put("permissionsIncluded", permInc)
            .put("magiskIncluded", magInc)
        val manId = mkfile(context, tree, snapId, "application/json", "manifest.json")
        if (manId != null) {
            try {
                context.contentResolver.openOutputStream(docUri(tree, manId))?.use {
                    it.write(manifest.toString(2).toByteArray())
                }
            } catch (e: Exception) {
                return@withContext Outcome(false, tr(R.string.auto_data_was_copied_but_manifest_json_couldnt))
            }
        }
        tmp.deleteRecursively()

        val storNote = if (storageIncluded) tr(R.string.auto_internal_storage) else ""
        val setNote = if (settingsIncluded) tr(R.string.auto_settings) else ""
        val homeNote = if (homeLayout != null) tr(R.string.auto_home_layout) else ""
        val extras = mutableListOf<String>()
        if (wifiInc) extras.add(tr(R.string.wi_fi)); if (msgInc) extras.add(tr(R.string.auto_texts))
        if (permInc) extras.add(tr(R.string.auto_permissions)); if (magInc) extras.add(tr(R.string.auto_magisk_setup))
        val extraNote = if (extras.isEmpty()) "" else ", " + extras.joinToString(", ")
        Outcome(true, tr(R.string.auto_snapshot_done_app_s_with_data_in_sovereign, manifestApps.length(), storNote, setNote, homeNote, extraNote, stamp))
    }

    // -----------------------------------------------------------------------
    // RESTORE SNAPSHOT
    // -----------------------------------------------------------------------

    /** Locate the snapshot dir + its manifest under the picked tree (forgiving one level). */
    private fun openSnapshot(context: Context, tree: Uri): Pair<String, JSONObject>? {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        var dirId = rootId
        var manId = child(context, tree, rootId, "manifest.json")
        if (manId == null) {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
            val proj = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            try {
                context.contentResolver.query(kids, proj, null, null, null)?.use { c ->
                    val di = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val ni = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    while (c.moveToNext()) {
                        val nm = c.getString(ni) ?: ""
                        if (nm.startsWith("SovereignSnapshot")) {
                            val inner = child(context, tree, c.getString(di), "manifest.json")
                            if (inner != null) { dirId = c.getString(di); manId = inner; break }
                        }
                    }
                }
            } catch (e: Exception) { return null }
        }
        val mId = manId ?: return null
        val text = try {
            context.contentResolver.openInputStream(docUri(tree, mId))?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) { null } ?: return null
        return try {
            val j = JSONObject(text)
            if (j.optString("format") != "sovereign-snapshot") null else Pair(dirId, j)
        } catch (e: Exception) { null }
    }

    /**
     * Install the base + splits for one package via a root pm session -- silent,
     * no system install prompt. Public so the non-root backup tier can reuse it
     * on a rooted device and skip the per-app PackageInstaller confirmations.
     * [appDirId] is the SAF id of an apps/<pkg> folder holding the named APKs.
     */
    suspend fun installApksAsRoot(context: Context, tree: Uri, appDirId: String, apkNames: List<String>): Boolean =
        installApks(context, tree, appDirId, apkNames)

    /** Install the base + splits for one package via a root pm session. */
    private suspend fun installApks(context: Context, tree: Uri, appDirId: String, apkNames: List<String>): Boolean {
        if (apkNames.isEmpty()) return false
        val tmp = tempDir(context)
        val staged = mutableListOf<String>()
        for (name in apkNames) {
            val fid = child(context, tree, appDirId, name) ?: return false
            val local = File(tmp, "inst-$name")
            if (!pullFromSaf(context, tree, fid, local)) return false
            val dst = "/data/local/tmp/sov-restore-$name"
            if (!rootOk("cp '${local.absolutePath}' '$dst'")) { local.delete(); return false }
            staged.add(dst); local.delete()
        }
        val create = RootShell.execute("pm install-create -r -t")
        val sid = Regex("\\[(\\d+)]").find(create)?.groupValues?.get(1)
            ?: Regex("(\\d+)").find(create)?.groupValues?.get(1)
        var ok = sid != null
        if (sid != null) {
            staged.forEachIndexed { i, path ->
                val sz = RootShell.execute("stat -c %s '$path'").trim()
                val w = RootShell.execute("pm install-write -S $sz $sid split$i '$path'")
                if (w.startsWith("Error")) ok = false
            }
            val commit = RootShell.execute("pm install-commit $sid")
            if (commit.startsWith("Error") || commit.contains("Failure")) ok = false
        }
        staged.forEach { RootShell.execute("rm -f '$it'") }
        return ok
    }

    suspend fun restoreSnapshot(
        context: Context,
        treeUri: Uri,
        opts: SnapOptions,
        onProgress: (Progress) -> Unit
    ): Outcome = withContext(Dispatchers.IO) {
        if (!RootShell.isRooted())
            return@withContext Outcome(false, tr(R.string.auto_root_isnt_available_so_app_data_cant_be_re))
        val opened = openSnapshot(context, treeUri)
            ?: return@withContext Outcome(false, tr(R.string.auto_that_folder_doesnt_hold_a_sovereign_snapsh))
        val (dirId, manifest) = opened
        val tree = treeUri
        val appsId = child(context, tree, dirId, "apps")
            ?: return@withContext Outcome(false, tr(R.string.auto_the_snapshot_has_no_apps_folder))
        val appsArr = manifest.optJSONArray("apps") ?: JSONArray()
        val tmp = tempDir(context)
        var restored = 0; var failed = 0

        for (i in 0 until appsArr.length()) {
            val e = appsArr.getJSONObject(i)
            val pkg = e.optString("package")
            val label = e.optString("label", pkg)
            onProgress(Progress("Restoring $label", i + 1, appsArr.length()))
            val appDirId = child(context, tree, appsId, pkg) ?: run { failed++; continue }

            // 1. Install APKs.
            val apkNames = mutableListOf<String>()
            e.optJSONArray("apks")?.let { for (k in 0 until it.length()) apkNames.add(it.getString(k)) }
            val installed = installApks(context, tree, appDirId, apkNames) ||
                RootShell.execute("pm path $pkg").contains("package:")
            if (!installed) { failed++; continue }

            // 2. Force-stop before touching data.
            RootShell.execute("am force-stop $pkg")

            // 3-5. Internal data: extract, chown to the NEW uid, restorecon.
            val dataFid = child(context, tree, appDirId, "data.tar.gz")
            if (dataFid != null) {
                val local = File(tmp, "$pkg-data.tar.gz")
                if (pullFromSaf(context, tree, dataFid, local)) {
                    RootShell.execute("chmod 0644 '${local.absolutePath}'")
                    // Replace current data with the archived tree.
                    RootShell.execute("sh -c \"rm -rf /data/user/0/$pkg/* /data/user/0/$pkg/.[!.]* 2>/dev/null; gzip -dc '${local.absolutePath}' | tar -xf - -C /data/user/0\"")
                    val uid = RootShell.execute("stat -c %u /data/user/0/$pkg").trim()
                    if (uid.isNotEmpty() && !uid.startsWith("Error")) {
                        RootShell.execute("chown -R $uid:$uid /data/user/0/$pkg")
                        RootShell.execute("[ -d /data/user_de/0/$pkg ] && chown -R $uid:$uid /data/user_de/0/$pkg")
                    }
                    RootShell.execute("restorecon -R /data/user/0/$pkg")
                    RootShell.execute("[ -d /data/user_de/0/$pkg ] && restorecon -R /data/user_de/0/$pkg")
                    local.delete()
                }
            }

            // External data.
            val extFid = child(context, tree, appDirId, "external.tar.gz")
            if (extFid != null) {
                val local = File(tmp, "$pkg-external.tar.gz")
                if (pullFromSaf(context, tree, extFid, local)) {
                    RootShell.execute("chmod 0644 '${local.absolutePath}'")
                    RootShell.execute("sh -c \"gzip -dc '${local.absolutePath}' | tar -xf - -C /data/media/0\"")
                    local.delete()
                }
            }
            restored++
        }

        // Shared storage.
        if (opts.storage && manifest.optBoolean("storageIncluded")) {
            onProgress(Progress(tr(R.string.auto_restoring_internal_storage), appsArr.length(), appsArr.length()))
            val storId = child(context, tree, dirId, "storage")
            val fid = storId?.let { child(context, tree, it, "shared.tar.gz") }
            if (fid != null) {
                val local = File(tmp, "shared.tar.gz")
                if (pullFromSaf(context, tree, fid, local)) {
                    RootShell.execute("chmod 0644 '${local.absolutePath}'")
                    RootShell.execute("sh -c \"gzip -dc '${local.absolutePath}' | tar -xf - -C /data/media/0\"")
                    local.delete()
                }
            }
        }

        // Settings (skip the device-identity keys that brick a restore).
        if (opts.settings && manifest.optBoolean("settingsIncluded")) {
            onProgress(Progress(tr(R.string.auto_applying_settings), appsArr.length(), appsArr.length()))
            val setId = child(context, tree, dirId, "settings")
            if (setId != null) {
                for (ns in listOf("system", "secure", "global")) {
                    val fid = child(context, tree, setId, "$ns.txt") ?: continue
                    val text = try {
                        context.contentResolver.openInputStream(docUri(tree, fid))?.use { it.readBytes().toString(Charsets.UTF_8) }
                    } catch (e: Exception) { null } ?: continue
                    for (line in text.lineSequence()) {
                        val k = line.substringBefore('=', "").trim()
                        val v = line.substringAfter('=', "").trim()
                        if (k.isEmpty() || k in SETTINGS_BRICK_KEYS) continue
                        RootShell.execute("settings put $ns $k '$v'")
                    }
                }
            }
        }

        // Home layout: apply only the saved layout whose launcher matches the one
        // running on THIS ROM -- a layout can't cross launchers.
        var homeNote = ""
        if (opts.home) {
            val launcher = defaultLauncher(context)
            val homeId = child(context, tree, dirId, "homelayouts")
            if (launcher != null && homeId != null) {
                val lpkg = launcher.first
                val romId = child(context, tree, homeId, lpkg)
                if (romId != null) {
                    val fid = child(context, tree, romId, "launcher-data.tar.gz")
                    if (fid != null) {
                        val local = File(tmp, "launcher-$lpkg.tar.gz")
                        if (pullFromSaf(context, tree, fid, local)) {
                            RootShell.execute("am force-stop $lpkg")
                            RootShell.execute("chmod 0644 '${local.absolutePath}'")
                            RootShell.execute("sh -c \"rm -rf /data/user/0/$lpkg/* /data/user/0/$lpkg/.[!.]* 2>/dev/null; gzip -dc '${local.absolutePath}' | tar -xf - -C /data/user/0\"")
                            val uid = RootShell.execute("stat -c %u /data/user/0/$lpkg").trim()
                            if (uid.isNotEmpty() && !uid.startsWith("Error"))
                                RootShell.execute("chown -R $uid:$uid /data/user/0/$lpkg")
                            RootShell.execute("restorecon -R /data/user/0/$lpkg")
                            RootShell.execute("am force-stop $lpkg")
                            local.delete()
                            homeNote = (" " + tr(R.string.auto_home_layout_restored))
                        }
                    }
                } else {
                    homeNote = (" " + tr(R.string.auto_this_snapshots_home_layout_is_for_a_differ))
                }
            }
        }

        // Extras (Google-free, opt-in).
        var extraNote = ""
        val extrasId = child(context, tree, dirId, "extras")
        if (extrasId != null) {
            if (opts.wifi && manifest.optBoolean("wifiIncluded")) {
                onProgress(Progress(tr(R.string.auto_restoring_wi_fi), appsArr.length(), appsArr.length()))
                if (restoreWifi(context, tree, extrasId, tmp)) extraNote += (" " + tr(R.string.auto_wi_fi_restored_reboot))
            }
            if (opts.messages && manifest.optBoolean("messagesIncluded")) {
                onProgress(Progress(tr(R.string.auto_restoring_texts), appsArr.length(), appsArr.length()))
                if (restoreMessages(context, tree, extrasId, tmp)) extraNote += (" " + tr(R.string.auto_texts_restored))
            }
            if (opts.permissions && manifest.optBoolean("permissionsIncluded")) {
                onProgress(Progress(tr(R.string.auto_restoring_permissions), appsArr.length(), appsArr.length()))
                if (restorePermissions(context, tree, extrasId)) extraNote += (" " + tr(R.string.auto_permissions_restored))
            }
            if (opts.magisk && manifest.optBoolean("magiskIncluded")) {
                onProgress(Progress(tr(R.string.auto_restoring_magisk_setup), appsArr.length(), appsArr.length()))
                if (restoreMagisk(context, tree, extrasId, tmp)) extraNote += (" " + tr(R.string.auto_magisk_setup_restored_reboot))
            }
        }

        tmp.deleteRecursively()
        val tail = if (failed > 0) (" " + tr(R.string.auto_couldnt_be_restored, failed)) else ""
        Outcome(restored > 0, tr(R.string.auto_restored_app_s_with_their_data_reboot_to_l, restored, tail, homeNote, extraNote))
    }
}

// ---------------------------------------------------------------------------
// UI -- dropped into Muse's SovereignBackupScreen with a single call.
// ---------------------------------------------------------------------------

@Composable
fun RootSnapshotCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var includeStorage by remember { mutableStateOf(true) }
    var includeSettings by remember { mutableStateOf(true) }
    var includeHome by remember { mutableStateOf(true) }
    var includeWifi by remember { mutableStateOf(false) }
    var includeMessages by remember { mutableStateOf(false) }
    var includePerms by remember { mutableStateOf(false) }
    var includeMagisk by remember { mutableStateOf(false) }

    fun buildOpts() = RootBackup.SnapOptions(
        storage = includeStorage, settings = includeSettings, home = includeHome,
        wifi = includeWifi, messages = includeMessages,
        permissions = includePerms, magisk = includeMagisk
    )
    var busy by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(Unit) {
        rooted = withContext(Dispatchers.IO) { RootBackup.available() }
    }

    val snapshotPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null && !busy) {
            busy = true; result = null; phase = tr(R.string.ota_starting)
            scope.launch {
                val o = RootBackup.createSnapshot(context, treeUri, buildOpts()) { p ->
                    phase = "${p.phase} (${p.done}/${p.total})"
                }
                busy = false; phase = ""; result = o.message
            }
        }
    }

    val restorePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null && !busy) {
            busy = true; result = null; phase = tr(R.string.auto_reading_snapshot)
            scope.launch {
                val o = RootBackup.restoreSnapshot(context, treeUri, buildOpts()) { p ->
                    phase = "${p.phase} (${p.done}/${p.total})"
                }
                busy = false; phase = ""; result = o.message
            }
        }
    }

    InfoCard(tr(R.string.lbl_full_snapshot_root_everything)) {
        when (rooted) {
            null -> M3Text(tr(R.string.auto_checking_for_root), color = Color.Gray, fontSize = 13.sp)
            false -> M3Text(
                tr(R.string.auto_this_captures_every_apps_private_data_your),
                color = Color.Gray, fontSize = 13.sp
            )
            true -> {
                M3Text(
                    tr(R.string.auto_captures_everything_restorable_each_apps_a),
                    color = Color.Gray, fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                M3Text(
                    tr(R.string.auto_honest_limits_keystore_bound_secrets_some),
                    color = Color(0xFF9A9A9A), fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeStorage, onCheckedChange = { includeStorage = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.sb_include_storage), color = Color.White, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeSettings, onCheckedChange = { includeSettings = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.auto_include_system_settings), color = Color.White, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeHome, onCheckedChange = { includeHome = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.auto_include_home_layout_per_launcher), color = Color.White, fontSize = 13.sp)
                }
                Spacer(Modifier.height(6.dp))
                M3Text(tr(R.string.auto_extras_optional_in_case_youre_not_using_go),
                    color = Color(0xFF9A9A9A), fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeWifi, onCheckedChange = { includeWifi = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.auto_wi_fi_networks_passwords), color = Color.White, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeMessages, onCheckedChange = { includeMessages = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text("Texts (SMS/MMS)", color = Color.White, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includePerms, onCheckedChange = { includePerms = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.auto_app_permissions_special_access), color = Color.White, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeMagisk, onCheckedChange = { includeMagisk = it },
                        colors = CheckboxDefaults.colors(checkedColor = sovereignAccent))
                    M3Text(tr(R.string.auto_magisk_setup_modules_denylist), color = Color.White, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth()) {
                    M3Button(
                        onClick = {
                            pending = {
                                snapshotPicker.launch(null)
                            }
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth()
                    ) { M3Text(if (busy) tr(R.string.bg2_working) else tr(R.string.auto_create_full_snapshot)) }
                    Spacer(Modifier.height(8.dp))
                    M3Button(
                        onClick = {
                            pending = {
                                restorePicker.launch(null)
                            }
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2E), contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) { M3Text(tr(R.string.auto_restore_a_snapshot)) }
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(color = sovereignAccent, modifier = Modifier.fillMaxWidth())
                    M3Text(phase, color = Color.Gray, fontSize = 12.sp)
                }
                result?.let {
                    Spacer(Modifier.height(8.dp))
                    M3Text(it, color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }

    if (rooted == true) ScheduledBackupCard()

    pending?.let { action ->
        ConfirmActionDialog(
            title = tr(R.string.auto_full_root_snapshot),
            message = tr(R.string.auto_this_reads_or_restores_every_apps_private),
            confirmText = tr(R.string.cg_continue),
            onConfirm = { pending = null; action() },
            onDismiss = { pending = null }
        )
    }
}
