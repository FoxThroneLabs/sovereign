package com.sovereign.app

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * KernelRoot — Sovereign as the manager of a KernelPatch (APatch-style) kernel root.
 *
 * The kernel-patch method (ApatchPatcher) patches boot.img with KernelPatch and
 * this install's SuperKey. KernelPatch then carries its own su in the kernel, so no
 * daemon is needed: Sovereign drives it with KernelPatch's official userspace tool,
 * `kpatch` (bundled unmodified as libkpatch.so), authenticated by that SuperKey —
 * the same role APatch's own manager app plays. CLI contract, from KernelPatch
 * 0.14.0 user_deprecated/{main.c,su.c,android/sumgr.c}:
 *
 *   kpatch <KEY> hello                 -> prints "hello1158" when the patch is live
 *   kpatch <KEY> su -M -c <CMD>        -> runs CMD as root, global mount namespace;
 *                                         no -Z, so SELinux checks are bypassed
 *   kpatch <KEY> sumgr grant <UID>     -> that uid gets root by exec'ing the su path
 *   kpatch <KEY> sumgr revoke <UID>
 *   kpatch <KEY> sumgr list            -> one granted uid per line
 *   kpatch <KEY> sumgr path            -> current su path (default /system/bin/kp)
 *   kpatch <KEY> sumgr reset <PATH>
 *
 * The allowlist and su path live in kernel memory and are LOST AT EVERY REBOOT, so
 * Sovereign keeps the granted uids in its prefs and re-applies them (reapply())
 * at app launch and boot. The SuperKey never reaches a log.
 */
object KernelRoot {
    private const val TAG = "SovKernelRoot"
    private const val HELLO = "hello1158"
    private const val PREFS = "sovereign_prefs"
    private const val SUPERKEY_PREF = "apatch_superkey"   // written by ApatchPatcher
    private const val GRANTS_PREF = "kernel_su_grants"

    /** Where allowed apps find root. KernelPatch defaults to /system/bin/kp to stay
     *  clear of another root's su; root apps look for /system/bin/su, so use that.
     *  Apps that aren't allowed don't see it at all. */
    const val SU_PATH = "/system/bin/su"

    @Volatile private var appContext: Context? = null
    @Volatile private var activeCache: Boolean? = null

    /** Remember the app context so ForeignRoot (which has none) can use this lane. */
    fun register(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun context(): Context? = appContext

    private fun superKey(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(SUPERKEY_PREF, null)?.takeIf { it.isNotEmpty() }

    private fun tool(context: Context) =
        File(context.applicationInfo.nativeLibraryDir, "libkpatch.so")

    /** Run kpatch with this install's SuperKey. Null when there is no key or tool. */
    private fun run(context: Context, timeoutSec: Long, vararg args: String): FoxlinkLane.LaneResult? {
        val key = superKey(context) ?: return null
        val bin = tool(context)
        if (!bin.canExecute()) return null
        return try {
            val p = ProcessBuilder(listOf(bin.absolutePath, key) + args)
                .redirectErrorStream(true)
                .start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            FoxlinkLane.LaneResult(out.replace(key, "<superkey>"), p.exitValue())
        } catch (e: Exception) {
            null
        }
    }

    /** True when this phone runs a KernelPatch kernel that accepts OUR SuperKey. */
    fun isActive(context: Context): Boolean {
        activeCache?.let { return it }
        val ok = run(context, 5, "hello")?.output?.contains(HELLO) == true
        if (ok) activeCache = true          // a live patch stays live until reboot
        return ok
    }

    /** Run [command] as root through the kernel patch. Null when not available. */
    fun exec(context: Context, command: String, timeoutSec: Long = 120): FoxlinkLane.LaneResult? {
        if (!isActive(context)) return null
        return run(context, timeoutSec, "su", "-M", "-c", command)
    }

    private fun savedGrants(context: Context): Set<Int> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(GRANTS_PREF, emptySet())!!
            .mapNotNull { it.toIntOrNull() }.toSet()

    private fun saveGrants(context: Context, uids: Set<Int>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(GRANTS_PREF, uids.map { it.toString() }.toSet())
            .apply()
    }

    /** uids the kernel currently allows. */
    suspend fun grantedUids(context: Context): Set<Int> = withContext(Dispatchers.IO) {
        run(context, 10, "sumgr", "list")?.output.orEmpty()
            .lineSequence().mapNotNull { it.trim().toIntOrNull() }.toSet()
    }

    suspend fun grant(context: Context, uid: Int): Boolean = withContext(Dispatchers.IO) {
        if (uid < 0) return@withContext false
        ensureSuPath(context)
        val ok = run(context, 10, "sumgr", "grant", uid.toString())?.exitCode == 0
        if (ok) saveGrants(context, savedGrants(context) + uid)
        ok
    }

    suspend fun revoke(context: Context, uid: Int): Boolean = withContext(Dispatchers.IO) {
        if (uid < 0) return@withContext false
        val r = run(context, 10, "sumgr", "revoke", uid.toString())
        // Drop it from our list even if the kernel had already forgotten it.
        saveGrants(context, savedGrants(context) - uid)
        r != null
    }

    private fun ensureSuPath(context: Context) {
        val cur = run(context, 10, "sumgr", "path")?.output?.trim()?.lineSequence()?.firstOrNull()?.trim()
        if (cur != SU_PATH) run(context, 10, "sumgr", "reset", SU_PATH)
    }

    /** Re-apply the su path and every saved grant (they don't survive a reboot). */
    suspend fun reapply(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!isActive(context)) return@withContext false
        ensureSuPath(context)
        val live = grantedUids(context)
        var ok = true
        for (uid in savedGrants(context) - live) {
            if (run(context, 10, "sumgr", "grant", uid.toString())?.exitCode != 0) ok = false
        }
        Log.i(TAG, "re-applied kernel su path + ${savedGrants(context).size} grant(s), ok=$ok")
        ok
    }
}
