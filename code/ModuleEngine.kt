package com.sovereign.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * ModuleEngine — the app-side client of sovereignd's Module Engine
 * (daemon v0.7.0+). Clean-room Magisk-FORMAT support: this file and
 * the daemon read the published module layout (module.prop,
 * system/ overlay, system.prop, post-fs-data.sh / service.sh) and
 * Sovereign implements the runtime itself. Nothing here shells out
 * to Magisk; on a SOVEREINED device the old `magisk
 * --install-module` path is gone.
 *
 * The engine's home is the daemon's state dir (the vendor-seat
 * sovereign.rc runs sovereignd with --state-dir
 * /data/misc/vold/sovereign, so the modules live at
 * /data/misc/vold/sovereign/modules). The engine NEVER touches
 * /data/adb/modules —
 * that tree belongs to foreign roots, and modules there keep
 * working there; this client only ever lists and drives its own.
 *
 * Install discipline (Module v2, daemon v0.8.3+): the app only
 * points at the zip in shared storage — sovereignd reads it,
 * validates it (entry-name guard, module.prop parsed daemon-side),
 * unpacks it root-side into modules-incoming, and performs the
 * install. The pre-v2 flow (unpack + validate here, root-copy into
 * modules-incoming/<id>) survives as installZipLegacy and is used
 * only when the daemon does not know the module-install-zip verb
 * (a pre-57 build). Activation happens at the next boot, never
 * mid-session.
 *
 * Every function BLOCKS. Callers must be off the main thread.
 */
object ModuleEngine {

    private const val TAG = "ModuleEngine"
    // Mirrors the --state-dir in sovereign.rc (vendor-seat hosting).
    const val ENGINE_ROOT = "/data/misc/vold/sovereign"
    const val MODULES_DIR = "$ENGINE_ROOT/modules"
    const val INCOMING_DIR = "$ENGINE_ROOT/modules-incoming"
    private const val STAGE_PARENT = "/data/media/0/Sovereign/module-stage"

    data class EngineModule(
        val id: String,
        val name: String,
        val version: String,
        val versionCode: Long,
        val author: String,
        val description: String,
        val enabled: Boolean,
        val pendingRemove: Boolean,
        val onDisk: Boolean
    )

    /** True when sovereignd answers — i.e. this device is SOVEREINED. */
    fun isAvailable(): Boolean {
        return try {
            SovereignSu.ping() != null
        } catch (e: Exception) {
            false
        }
    }

    /** The daemon ledger merged with on-disk flags. Null when the
     *  engine does not answer (foreign root / daemon down) — the
     *  caller falls back to the foreign tree, honestly labeled. */
    fun list(): List<EngineModule>? {
        val resp = SovereignSu.daemonCommand("module-list") ?: return null
        if (!resp.startsWith("ok ")) return null
        return try {
            val root = JSONObject(resp.removePrefix("ok ").trim())
            val arr = root.getJSONArray("modules")
            val out = mutableListOf<EngineModule>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    EngineModule(
                        id = o.getString("id"),
                        name = o.optString("name", o.getString("id")),
                        version = o.optString("version", ""),
                        versionCode = o.optLong("version_code", 0),
                        author = o.optString("author", ""),
                        description = o.optString("description", ""),
                        enabled = o.optBoolean("enabled", true),
                        pendingRemove = o.optBoolean("pending_remove", false),
                        onDisk = o.optBoolean("on_disk", false)
                    )
                )
            }
            out
        } catch (e: Exception) {
            Log.e(TAG, "module-list parse failed: ${e.message}")
            null
        }
    }

    private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    fun validModuleId(id: String): Boolean {
        return id.length <= 64 && ID_PATTERN.matches(id)
    }

    /** Parse module.prop text the same way the daemon does. */
    fun parseModuleProp(text: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            out[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
        }
        return out
    }

    /** The /data/media/0 twin of a shared-storage path — the same
     *  file reached through the media path sovereignd can read,
     *  instead of the /storage/emulated/0 view it cannot. Mirrors
     *  RootAppStoreBackend.mediaTwinPath (Round 15). Paths that
     *  are not shared storage pass through unchanged. */
    private fun mediaTwinPath(path: String): String = when {
        path.startsWith("/storage/emulated/0/") ->
            "/data/media/0/" + path.removePrefix("/storage/emulated/0/")
        path.startsWith("/sdcard/") ->
            "/data/media/0/" + path.removePrefix("/sdcard/")
        else -> path
    }

    /**
     * Unpack [zipFile] into a staging dir in SHARED storage
     * (Download/Sovereign/module-unpack-<ts>), with a zip-slip guard on
     * every entry. Returns the dir that directly contains
     * module.prop (some zips wrap the module in a single top
     * folder), or null when no valid module.prop with a valid id
     * exists.
     *
     * Round 27: the unpack used to land in the app's private
     * cache, and the root copy that stages the module died there
     * — sovereignd's SELinux domain has no read grant on
     * app-private data, so the staging cp exited 1 on every
     * module (proven on-device 2026-11-03, Battery Guardian and
     * Sovereign Core; manual downloads changed nothing because
     * the unpack still landed in the cache). Shared storage is
     * the route the daemon can read (Stage A.22), the same door
     * the Root App Store installs through.
     *
     * Round 28: Round 27 put the unpack in /sdcard/Sovereign —
     * but sovereignd created that folder AS ROOT (mode 2700) for
     * its own module-stage area on 2026-11-03, so the app can
     * never mkdir inside it; the unpack died silently on that
     * mkdir (proven on-device 2026-11-04: stat showed uid 0 /
     * mode 2700, and a run-as mkdir probe as the app was denied).
     * The unpack now lands in Download/Sovereign, the app-owned
     * folder RomDownloader already uses; its /data/media/0 twin
     * is the same shared ground the daemon stages APKs from,
     * and the daemon's own stage area stays under its root-owned
     * Sovereign folder, which root writes fine.
     */
    fun unpackModuleZip(context: Context, zipFile: File): File? {
        val stage = File(
            File(
                Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                ),
                "Sovereign"
            ),
            "module-unpack-${System.currentTimeMillis()}"
        )
        if (!stage.mkdirs()) {
            Log.e(TAG, "unpack: cannot create staging dir ${stage.path}")
            return null
        }
        try {
            val stageCanon = stage.canonicalPath
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val target = File(stage, entry.name)
                    // Zip-slip guard: the entry must stay inside stage.
                    if (!target.canonicalPath.startsWith(stageCanon + File.separator)) {
                        Log.e(TAG, "zip entry escapes staging: ${entry.name}")
                        stage.deleteRecursively()
                        return null
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { out -> zis.copyTo(out) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "unpack failed: ${e.message}")
            stage.deleteRecursively()
            return null
        }
        val direct = File(stage, "module.prop")
        if (direct.isFile) return stage
        // Single wrapped folder form: <stage>/<folder>/module.prop
        val subs = stage.listFiles { f -> f.isDirectory } ?: emptyArray()
        for (sub in subs) {
            if (File(sub, "module.prop").isFile) return sub
        }
        stage.deleteRecursively()
        return null
    }

    /**
     * Copy a user-picked zip (content URI from the system picker)
     * into the app cache so the rest of the install flow can treat
     * it like any downloaded module file. Null when the URI cannot
     * be read. BLOCKS — call off the main thread.
     */
    fun copyPickedZip(context: Context, uri: Uri): File? {
        return try {
            val out = File(context.cacheDir, "module-picked-${System.currentTimeMillis()}.zip")
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { ins -> FileOutputStream(out).use { o -> ins.copyTo(o) } }
            if (out.length() > 0) out else null
        } catch (e: Exception) {
            Log.e(TAG, "copyPickedZip failed: ${e.message}")
            null
        }
    }

    /**
     * Module v2 install (daemon v0.8.3+): hand sovereignd the zip
     * itself. The zip must sit in shared storage for the daemon to
     * read it — store downloads already land in Download/Sovereign;
     * a zip from the app cache (a user-picked file copied by
     * copyPickedZip) is first copied there by the app, which owns
     * that folder. The daemon validates the archive, unpacks it
     * root-side, and installs; this function never unpacks and
     * never stages a tree. Returns the module id on success, or an
     * "Error: ..." string the UI can show verbatim. Falls back to
     * the legacy unpack-and-stage flow when the running daemon
     * predates the module-install-zip verb.
     */
    suspend fun installZip(context: Context, zipFile: File): String {
        if (!isAvailable()) return "Error: module engine unavailable (not SOVEREINED)"
        val shared = sharedZipForDaemon(zipFile)
            ?: return "Error: could not stage module zip in shared storage"
        // Only a copy this function made is deleted afterwards; a
        // zip that already lived in shared storage is the caller's.
        val madeCopy = shared !== zipFile
        try {
            val resp = SovereignSu.daemonCommand(
                "module-install-zip ${mediaTwinPath(shared.absolutePath)}"
            ) ?: return installZipLegacy(context, zipFile)
            if (resp.startsWith("ok")) {
                // Daemon answers "ok installed <id>".
                val id = resp.removePrefix("ok").trim()
                    .removePrefix("installed").trim()
                    .ifEmpty { return "Error: engine answered without a module id" }
                return id
            }
            val err = resp.removePrefix("err ").trim()
            // A pre-v2 daemon refuses or does not know the verb —
            // the legacy flow is the honest fallback on that build.
            if (err.contains("unknown") || err.contains("forbidden")) {
                return installZipLegacy(context, zipFile)
            }
            return "Error: $err"
        } catch (e: Exception) {
            return "Error: ${e.message ?: "install failed"}"
        } finally {
            if (madeCopy) shared.delete()
        }
    }

    /** The zip [file] as a file in shared storage: itself when it
     *  already lives there (either the /storage/emulated/0 or the
     *  /sdcard view), otherwise a copy in Download/Sovereign — the
     *  app-owned shared folder (Round 28). Null when the copy
     *  cannot be made. */
    private fun sharedZipForDaemon(zipFile: File): File? {
        val path = zipFile.absolutePath
        if (path.startsWith("/storage/emulated/0/") || path.startsWith("/sdcard/")) {
            return zipFile
        }
        return try {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                ),
                "Sovereign"
            )
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, "module-zip-${System.currentTimeMillis()}.zip")
            FileInputStream(zipFile).use { ins ->
                FileOutputStream(out).use { o -> ins.copyTo(o) }
            }
            if (out.length() > 0) out else null
        } catch (e: Exception) {
            Log.e(TAG, "sharedZipForDaemon failed: ${e.message}")
            null
        }
    }

    /**
     * Legacy full install (pre-v2 daemons): unpack + validate here, root-copy into the
     * daemon's incoming dir, then the daemon validates again and
     * moves it into modules/<id>. Returns the module id on success,
     * or an "Error: ..." string the UI can show verbatim.
     */
    private suspend fun installZipLegacy(context: Context, zipFile: File): String {
        if (!isAvailable()) return "Error: module engine unavailable (not SOVEREINED)"
        val tree = unpackModuleZip(context, zipFile) ?: return "Error: not a valid module zip"
        try {
            val propText = File(tree, "module.prop").readText()
            val prop = parseModuleProp(propText)
            val id = prop["id"] ?: return "Error: module.prop has no id"
            if (!validModuleId(id)) return "Error: module id is invalid: $id"
            // Stage through shared storage: the root shell that
            // copies into the daemon's state dir reads the unpack
            // tree through its /data/media/0 twin (the same route
            // the adblock hosts file already uses). Round 27: the
            // twin is load-bearing — the app path lives under
            // /storage/emulated/0, which sovereignd cannot read.
            //
            // Round 29: the copy itself is file-by-file cat, the
            // one daemon read route proven on-device (APK installs
            // cat single files out of Download/Sovereign at exit
            // 0). The old cp -r of the whole unpack tree exited 1
            // on 2026-11-04 with the failing link hidden inside
            // the compound command; the app now enumerates its own
            // tree, the root shell never has to list or recurse
            // into an app-created directory, and every step fails
            // under its own name.
            // Round 30: no rm anywhere in shared staging. The
            // Round 29 split proved the prepare step itself is
            // what dies (both modules, 2026-11-04): the daemon
            // can CREATE in its stage tree — it made the tree on
            // 2026-11-03 — but removing the existing tree fails,
            // a remove-grant gap on the daemon/policy side. Until
            // that is fixed daemon-side, every install stages
            // into a FRESH timestamped dir (mkdir only, the proven
            // primitive) and stale stage dirs are simply left
            // behind; they are a few KB each.
            val sharedStage = "$STAGE_PARENT/$id-${System.currentTimeMillis()}"
            val prepOut = RootShell.execute(
                "mkdir -p $sharedStage && echo staged"
            )
            if (!prepOut.contains("staged")) {
                return "Error: could not stage module files (prepare)"
            }
            val base = tree.canonicalFile
            val treeFiles = tree.walkTopDown().filter { it.isFile }.toList()
            for (f in treeFiles) {
                val rel = f.canonicalFile.relativeTo(base).path
                    .replace(File.separatorChar, '/')
                val dst = "$sharedStage/$rel"
                val parent = dst.substringBeforeLast('/', sharedStage)
                if (parent != sharedStage) {
                    val mkOut = RootShell.execute("mkdir -p $parent && echo ok")
                    if (!mkOut.contains("ok")) {
                        return "Error: could not stage module files (mkdir $rel)"
                    }
                }
                val catOut = RootShell.execute(
                    "cat \"${mediaTwinPath(f.absolutePath)}\" > \"$dst\" && echo ok"
                )
                if (!catOut.contains("ok")) {
                    return "Error: could not stage module files (copy $rel)"
                }
            }
            // Round 31: no chmod. A chmod -R on the stage tree
            // exited 1 on 2026-11-04 (both modules, after every
            // cat landed at exit 0) — setattr is the same grant
            // family as the remove gap, missing for the shared
            // tree. Exec-bit normalization is owed daemon-side:
            // the engine's installer must set script perms in its
            // own state dir, where its grants live. Verify when
            // module-install is first exercised.
            val incoming = "$INCOMING_DIR/$id"
            // Round 30: no rm here either (same remove gap) —
            // mkdir the incoming dir; the shared stage dir is
            // left behind.
            // Round 31: the handoff is per-file cat too, from the
            // stage tree into modules-incoming. cp -r needs to
            // LIST the stage tree, and listing is unproven on a
            // tree whose grant set has already failed remove and
            // setattr; mkdir + cat are the primitives this flow
            // has actually proven tonight.
            val mkIn = RootShell.execute("mkdir -p $incoming && echo ok")
            if (!mkIn.contains("ok")) {
                return "Error: could not hand module to the engine (mkdir)"
            }
            for (f in treeFiles) {
                val rel = f.canonicalFile.relativeTo(base).path
                    .replace(File.separatorChar, '/')
                val dst = "$incoming/$rel"
                val parent = dst.substringBeforeLast('/', incoming)
                if (parent != incoming) {
                    val mkOut = RootShell.execute("mkdir -p $parent && echo ok")
                    if (!mkOut.contains("ok")) {
                        return "Error: could not hand module to the engine (mkdir $rel)"
                    }
                }
                val catOut = RootShell.execute(
                    "cat \"$sharedStage/$rel\" > \"$dst\" && echo ok"
                )
                if (!catOut.contains("ok")) {
                    return "Error: could not hand module to the engine (copy $rel)"
                }
            }
            val resp = SovereignSu.daemonCommand("module-install $id")
                ?: return "Error: engine did not answer"
            return if (resp.startsWith("ok")) id else "Error: ${resp.removePrefix("err ")}"
        } catch (e: Exception) {
            return "Error: ${e.message ?: "install failed"}"
        } finally {
            tree.deleteRecursively()
            // Wrapped-zip form: tree is a subfolder — remove the
            // now-empty unpack dir itself as well.
            tree.parentFile
                ?.takeIf { it.name.startsWith("module-unpack-") }
                ?.deleteRecursively()
        }
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean {
        if (!validModuleId(id)) return false
        val resp = SovereignSu.daemonCommand("module-set-enabled $id ${if (enabled) 1 else 0}")
        return resp?.startsWith("ok") == true
    }

    /** Format semantics: removal is a flag the engine honors at
     *  the next boot — never an instant delete. */
    fun markRemove(id: String): Boolean {
        if (!validModuleId(id)) return false
        val resp = SovereignSu.daemonCommand("module-remove $id")
        return resp?.startsWith("ok") == true
    }

    fun unmarkRemove(id: String): Boolean {
        if (!validModuleId(id)) return false
        val resp = SovereignSu.daemonCommand("module-unremove $id")
        return resp?.startsWith("ok") == true
    }
}
