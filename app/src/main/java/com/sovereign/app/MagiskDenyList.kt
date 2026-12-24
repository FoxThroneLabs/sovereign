package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MagiskDenyList — Magisk's DenyList (hide root from chosen apps) through the
 * engine's own CLI, `magisk --denylist` (Magisk v31 native/src/core/deny/cli.cpp):
 *
 *   status        exit 0 when enforced
 *   enable/disable
 *   add PKG PROC  one row per process; ITEM_EXIST (already listed) exits 1
 *   rm PKG        removes every process of PKG; ITEM_NOT_EXIST exits 1
 *   ls            "pkg|proc" per line
 *
 * Using the CLI (not raw SQL) keeps magiskd's in-memory list in step and applies
 * at once. Every call goes through the foreign-root lane, so it works on any
 * Magisk root, Sovereign's own engine included. Blocking helpers are suspend;
 * call off the main thread.
 */
object MagiskDenyList {

    /** Package / process names reach a root shell: accept only the characters
     *  Android allows in them (process names may carry a ':' suffix). */
    private val SAFE_NAME = Regex("^[A-Za-z0-9._:]+$")

    private suspend fun run(cmd: String): FoxlinkLane.LaneResult? = ForeignRoot.execute(cmd)

    suspend fun isEnforced(): Boolean = withContext(Dispatchers.IO) {
        run("magisk --denylist status")?.exitCode == 0
    }

    suspend fun setEnforced(on: Boolean): Boolean = withContext(Dispatchers.IO) {
        run("magisk --denylist ${if (on) "enable" else "disable"}")?.exitCode == 0
    }

    /** Packages that have at least one process on the DenyList. */
    suspend fun packages(): Set<String> = withContext(Dispatchers.IO) {
        val out = run("magisk --denylist ls")?.output ?: return@withContext emptySet()
        out.lineSequence()
            .map { it.trim() }
            .filter { it.contains('|') }
            .map { it.substringBefore('|') }
            .filter { SAFE_NAME.matches(it) }
            .toSet()
    }

    /**
     * The app's main process plus every process its components declare, so a
     * multi-process app (e.g. "pkg:remote") is fully covered. Isolated services
     * run under a separate uid that Magisk tracks differently; they are skipped.
     */
    @Suppress("DEPRECATION")
    private fun processNames(context: Context, pkg: String): List<String> {
        val names = linkedSetOf(pkg)
        try {
            val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.MATCH_DISABLED_COMPONENTS
            val pi = context.packageManager.getPackageInfo(pkg, flags)
            pi.activities?.forEach { it.processName?.let(names::add) }
            pi.receivers?.forEach { it.processName?.let(names::add) }
            pi.providers?.forEach { it.processName?.let(names::add) }
            pi.services?.forEach { si ->
                if ((si.flags and ServiceInfo.FLAG_ISOLATED_PROCESS) == 0) si.processName?.let(names::add)
            }
        } catch (e: Exception) {
            // Package vanished or PM refused: the main process alone still covers most apps.
        }
        return names.filter { SAFE_NAME.matches(it) }
    }

    /** Hide root from [pkg]. Closes the app so it reopens without root. */
    suspend fun add(context: Context, pkg: String): Boolean = withContext(Dispatchers.IO) {
        if (!SAFE_NAME.matches(pkg)) return@withContext false
        var mainOk = false
        for (proc in processNames(context, pkg)) {
            val r = run("magisk --denylist add '$pkg' '$proc'")
            val ok = r != null && (r.exitCode == 0 || r.output.contains("already exists"))
            if (proc == pkg) mainOk = ok
        }
        if (mainOk) run("am force-stop '$pkg'")
        mainOk
    }

    /** Stop hiding root from [pkg] (all of its processes). */
    suspend fun remove(pkg: String): Boolean = withContext(Dispatchers.IO) {
        if (!SAFE_NAME.matches(pkg)) return@withContext false
        val r = run("magisk --denylist rm '$pkg'")
        r != null && (r.exitCode == 0 || r.output.contains("does not exist"))
    }
}
