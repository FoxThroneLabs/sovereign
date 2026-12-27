package com.sovereign.app

import android.content.Context
import android.os.Build
import java.io.File

/**
 * MagiskModuleEngine — installs and manages core-format modules in the
 * FOREIGN Magisk tree (/data/adb/modules/<id>) for devices rooted by Magisk,
 * or by Sovereign's own bundled Magisk engine, rather than SOVEREINED.
 *
 * Why this exists: on a foreign root the Sovereign daemon is not the ruler, so
 * ModuleEngine (its client) reports unavailable and the install flows fell back
 * to `magisk --install-module`. The bundled engine's /data/adb/magisk is not a
 * complete Magisk install, so that command aborts with "Incomplete Magisk
 * install" (seen on-device 2026-12-21). But a core-format module needs nothing
 * more than its files under /data/adb/modules/<id>; Magisk mounts every enabled
 * module from that tree on the next boot. This installs by hand through the
 * foreign-root lane — full `su`, so plain cp/mkdir/chmod, no `magisk` binary and
 * no daemon — which is exactly what Magisk's own installer ultimately does.
 *
 * Management (list, enable/disable, remove) of the foreign tree already lives in
 * the Modules tab (ls /data/adb/modules, touch/rm the disable + remove markers),
 * so this adds only the missing half: install. The helpers here mirror those
 * markers for callers that want them in one place.
 *
 * Core format only, matching the rest of Sovereign: module.prop + a system/
 * overlay (plus system.prop, post-fs-data.sh and service.sh, which Magisk runs
 * at boot). customize.sh is NOT executed here — an install-time script is the
 * one thing this path cannot honor without the full Magisk install it exists to
 * work around — so a module that ships one is refused rather than installed
 * half-applied.
 *
 * Every function BLOCKS. Call off the main thread.
 */
object MagiskModuleEngine {

    const val MODULES_DIR = "/data/adb/modules"

    /** The /data/media/0 twin of a shared-storage path, the view root reads
     *  reliably regardless of the FUSE mount. Mirrors ModuleEngine's twin. */
    private fun mediaTwin(path: String): String = when {
        path.startsWith("/storage/emulated/0/") ->
            "/data/media/0/" + path.removePrefix("/storage/emulated/0/")
        path.startsWith("/sdcard/") ->
            "/data/media/0/" + path.removePrefix("/sdcard/")
        else -> path
    }

    /** True when a foreign root can reach the Magisk module tree's parent. */
    suspend fun isAvailable(): Boolean {
        if (!RootShell.isRooted()) return false
        return RootShell.execute("test -d /data/adb && echo ok").contains("ok")
    }

    /**
     * Install a core-format module zip into /data/adb/modules/<id>. Unpacks and
     * validates in the app first (zip-slip guarded by ModuleEngine.unpackModuleZip),
     * then root-copies the tree into place and normalizes perms. Returns the
     * module id on success, or an "Error: ..." string the UI can show verbatim.
     * A reboot activates it, the same as any Magisk module.
     */
    suspend fun installZip(context: Context, zipFile: File): String {
        if (!RootShell.isRooted()) return ("Error: " + tr(R.string.auto_no_root_to_install_a_module))
        val tree = ModuleEngine.unpackModuleZip(context, zipFile)
            ?: return ("Error: " + tr(R.string.auto_not_a_valid_module_zip))
        try {
            val prop = ModuleEngine.parseModuleProp(File(tree, "module.prop").readText())
            val id = prop["id"] ?: return ("Error: " + tr(R.string.auto_module_prop_has_no_id))
            if (!ModuleEngine.validModuleId(id)) return ("Error: " + tr(R.string.auto_module_id_is_invalid, id))

            // With the engine's /data/adb/magisk environment in place (MagiskEnv),
            // Magisk's own installer works, so use it: it runs customize.sh and
            // stages the module exactly like the stock Magisk app. The unpack above
            // still validated the zip (zip-slip, module.prop, id) first.
            if (MagiskEnv.isComplete()) {
                val zipPath = mediaTwin(zipFile.absolutePath)
                val out = RootShell.execute(
                    "magisk --install-module \"$zipPath\" 2>&1; echo SOV_RC=\$?"
                )
                if (out.contains("SOV_RC=0")) return id
                val why = out.lines().map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("SOV_RC=") }
                    .takeLast(3).joinToString(" / ")
                return ("Error: " + tr(R.string.auto_magisks_installer_failed)) + if (why.isNotEmpty()) ": $why" else ""
            }

            if (File(tree, "customize.sh").isFile) {
                return ("Error: " + tr(R.string.auto_this_module_uses_customize_sh_which_the_ma))
            }

            val dest = "$MODULES_DIR/$id"
            val src = mediaTwin(tree.absolutePath)
            // Fresh install/update: drop any previous copy of this id, then copy
            // the whole validated tree in (cp -a preserves the layout).
            val copy = RootShell.execute(
                "rm -rf \"$dest\" && mkdir -p \"$MODULES_DIR\" && cp -a \"$src\" \"$dest\" && echo done"
            )
            if (!copy.contains("done")) {
                return ("Error: " + tr(R.string.auto_could_not_write_the_module_to, dest))
            }
            if (!RootShell.execute("test -f \"$dest/module.prop\" && echo ok").contains("ok")) {
                return ("Error: " + tr(R.string.auto_module_files_did_not_copy_correctly))
            }

            // Normalize perms (dirs 0755, files 0644, scripts 0755) and make sure
            // no stale disable/remove marker keeps Magisk from mounting it.
            RootShell.execute(
                "find \"$dest\" -type d -exec chmod 0755 {} \\; ; " +
                "find \"$dest\" -type f -exec chmod 0644 {} \\; ; " +
                "find \"$dest\" -name '*.sh' -exec chmod 0755 {} \\; ; " +
                "rm -f \"$dest/disable\" \"$dest/remove\""
            )

            // Zygisk-format awareness. A module with a zygisk/ payload is loaded
            // into other processes by the root's Zygisk at boot — nothing extra
            // to mark, Magisk picks up $MODPATH/zygisk/<abi>.so automatically. We
            // only sanity-check that a .so for THIS device's ABI shipped, and
            // warn (not fail) if not, since a module may legitimately target
            // other arches. The .so keeps the 0644 set above, which is correct.
            if (RootShell.execute("test -d \"$dest/zygisk\" && echo yes").contains("yes")) {
                val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a"
                val hasSo = RootShell.execute(
                    "test -f \"$dest/zygisk/$abi.so\" && echo yes"
                ).contains("yes")
                if (!hasSo) {
                    return ("Error: " + tr(R.string.auto_zygisk_module_has_no_payload_for_this_devi, abi))
                }
            }
            return id
        } catch (e: Exception) {
            return "Error: ${e.message ?: "install failed"}"
        } finally {
            tree.deleteRecursively()
            tree.parentFile
                ?.takeIf { it.name.startsWith("module-unpack-") }
                ?.deleteRecursively()
        }
    }

    /** Enable (rm disable) or disable (touch disable) a module. Next boot applies. */
    suspend fun setEnabled(id: String, enabled: Boolean): Boolean {
        if (!ModuleEngine.validModuleId(id)) return false
        val dest = "$MODULES_DIR/$id"
        val cmd = if (enabled) "rm -f \"$dest/disable\" && echo ok"
        else "touch \"$dest/disable\" && echo ok"
        return RootShell.execute(cmd).contains("ok")
    }

    /** Mark for removal at next boot (Magisk convention: a 'remove' marker). */
    suspend fun markRemove(id: String): Boolean {
        if (!ModuleEngine.validModuleId(id)) return false
        return RootShell.execute("touch \"$MODULES_DIR/$id/remove\" && echo ok").contains("ok")
    }

    suspend fun unmarkRemove(id: String): Boolean {
        if (!ModuleEngine.validModuleId(id)) return false
        return RootShell.execute("rm -f \"$MODULES_DIR/$id/remove\" && echo ok").contains("ok")
    }

    /** True if an installed module carries a Zygisk payload (needs Zygisk on). */
    suspend fun isZygiskModule(id: String): Boolean {
        if (!ModuleEngine.validModuleId(id)) return false
        return RootShell.execute("test -d \"$MODULES_DIR/$id/zygisk\" && echo ok").contains("ok")
    }
}
