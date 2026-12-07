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
 * ModuleEngine — the app-side client of sovereignd's Module Engine.
 * Clean-room Magisk-FORMAT support: the daemon reads the published
 * module layout (module.prop, system/ overlay, system.prop,
 * post-fs-data.sh / service.sh) and Sovereign implements the runtime
 * itself. Nothing here shells out to Magisk.
 *
 * The engine's home is the daemon's state dir, /data/adb/sovereign
 * (sovereignd's default --state-dir), so modules live in
 * /data/adb/sovereign/modules. The engine NEVER touches
 * /data/adb/modules — that tree belongs to foreign roots, and modules
 * there keep working there; this client only ever lists and drives
 * its own.
 *
 * Install (Module v2, daemon v0.8.3+; phase 1, December 2026): the
 * app only points at the zip in shared storage — sovereignd reads
 * it, validates it (entry names, sizes, CRCs, module.prop) and
 * unpacks it root-side. There is no app-side install path any more:
 * the old unpack-and-root-copy flow (installZipLegacy) and the
 * `magisk --install-module` fallbacks are gone. Activation happens at
 * the next boot, never mid-session.
 *
 * Every function BLOCKS. Callers must be off the main thread.
 */
object ModuleEngine {

    private const val TAG = "ModuleEngine"
    /** sovereignd's state dir (its default --state-dir). */
    const val ENGINE_ROOT = "/data/adb/sovereign"
    const val MODULES_DIR = "$ENGINE_ROOT/modules"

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
     * Unpack [zipFile] for INSPECTION ONLY (Module X-Ray) into the
     * app's private cache, with a zip-slip guard on every entry.
     * Returns the dir that directly contains module.prop (some zips
     * wrap the module in a single top folder), the unpack root when
     * there is no module.prop, or null when the zip cannot be read.
     * Nothing unpacked here is ever installed — installs go through
     * the daemon (installZip). Call [discardUnpacked] when done.
     */
    fun unpackModuleZip(context: Context, zipFile: File): File? {
        val stage = File(context.cacheDir, "module-unpack-${System.currentTimeMillis()}")
        if (!stage.mkdirs()) {
            Log.e(TAG, "unpack: cannot create ${stage.path}")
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
        if (File(stage, "module.prop").isFile) return stage
        // Single wrapped folder form: <stage>/<folder>/module.prop
        val subs = stage.listFiles { f -> f.isDirectory } ?: emptyArray()
        for (sub in subs) {
            if (File(sub, "module.prop").isFile) return sub
        }
        return stage
    }

    /** Delete a tree unpackModuleZip returned, wrapper folder included. */
    fun discardUnpacked(dir: File) {
        val root = if (dir.name.startsWith("module-unpack-")) dir else dir.parentFile
        if (root != null && root.name.startsWith("module-unpack-")) {
            root.deleteRecursively()
        }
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
     * Install a module: hand sovereignd the zip itself. The zip must
     * sit in shared storage for the daemon to read it — store
     * downloads already land in Download/Sovereign; a zip from the
     * app cache (a user-picked file copied by copyPickedZip) is first
     * copied there by the app, which owns that folder. Returns the
     * module id on success, or an "Error: ..." string the UI can
     * show verbatim.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun installZip(context: Context, zipFile: File): String {
        if (!isAvailable()) {
            return "Error: Sovereign's module engine isn't running (sovereignd did not answer)"
        }
        val shared = sharedZipForDaemon(zipFile)
            ?: return "Error: could not stage module zip in shared storage"
        // Only a copy this function made is deleted afterwards; a
        // zip that already lived in shared storage is the caller's.
        val madeCopy = shared !== zipFile
        try {
            val resp = SovereignSu.daemonCommand(
                "module-install-zip ${mediaTwinPath(shared.absolutePath)}"
            ) ?: return "Error: the module engine did not answer"
            if (resp.startsWith("ok")) {
                // Daemon answers "ok installed <id>".
                val id = resp.removePrefix("ok").trim()
                    .removePrefix("installed").trim()
                    .ifEmpty { return "Error: engine answered without a module id" }
                return id
            }
            val err = resp.removePrefix("err ").trim()
            // A pre-v0.8.3 daemon does not know the verb: root peers
            // get unknown-command, the app peer gets forbidden.
            if (err == "unknown-command" || err == "forbidden") {
                return "Error: this sovereignd is too old to install modules (needs v0.8.3+)"
            }
            return "Error: $err"
        } catch (e: Exception) {
            return "Error: ${e.message ?: "install failed"}"
        } finally {
            if (madeCopy) shared.delete()
        }
    }

    /** The zip [zipFile] as a file in shared storage: itself when it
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
