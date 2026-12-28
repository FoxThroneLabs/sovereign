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
 * daemon is needed.
 *
 * Who may talk to the kernel: KernelPatch answers a supercall only from root, from
 * uids on its su allowlist, or from its TRUSTED MANAGER (package name + v2 signing
 * cert compiled into kpimg). ApatchPatcher writes Sovereign's own package and cert
 * into that table at patch time, so on a kernel Sovereign patched, Sovereign is the
 * manager from the first boot, with no bootstrap step.
 *
 * Two tools, both authenticated by the SuperKey:
 *   libsovkp.so (ours, native/sovkp) - hello / list / path / reset / grant / revoke.
 *     The key goes on stdin, never argv. Needed because kpatch 0.14.0's
 *     `sumgr grant` passes the uid where the kernel expects a su_profile pointer, so
 *     every grant fails (-EFAULT).
 *   libkpatch.so (KernelPatch's own, unmodified) - only `su -M -c <CMD>`: runs CMD
 *     as root in the global mount namespace (that path works).
 *
 * The allowlist and su path live in kernel memory and are LOST AT EVERY REBOOT, so
 * Sovereign keeps the granted uids in its prefs and re-applies them (reapply())
 * at app launch and boot. The SuperKey never reaches a log.
 */
object KernelRoot {
    private const val TAG = "SovKernelRoot"
    private const val HELLO = "hello1158"
    private const val PREFS = "sovereign_prefs"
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

    /** The SuperKey this install patched with. A kernel that trusts Sovereign as its
     *  manager answers us whatever the key, so if app data was cleared (key lost) a
     *  fresh one still works there and is what the next patch will use. */
    private fun superKey(context: Context): String = ApatchPatcher.getOrCreateSuperKey(context)

    private fun lib(context: Context, name: String) =
        File(context.applicationInfo.nativeLibraryDir, name)

    /** Manager calls through libsovkp.so; the SuperKey goes on stdin. */
    private fun run(context: Context, timeoutSec: Long, vararg args: String): FoxlinkLane.LaneResult? =
        launch(context, "libsovkp.so", keyOnStdin = true, timeoutSec = timeoutSec, args = args.toList())

    /** Root commands through KernelPatch's own kpatch (`su -M -c`). */
    private fun kpatchSu(context: Context, timeoutSec: Long, command: String): FoxlinkLane.LaneResult? =
        launch(context, "libkpatch.so", keyOnStdin = false, timeoutSec = timeoutSec,
            args = listOf("su", "-M", "-c", command))

    private fun launch(
        context: Context, tool: String, keyOnStdin: Boolean, timeoutSec: Long, args: List<String>,
    ): FoxlinkLane.LaneResult? {
        val key = superKey(context)
        val bin = lib(context, tool)
        if (!bin.canExecute()) return null.also { Log.w(TAG, "$tool not executable") }
        return try {
            val cmd = if (keyOnStdin) listOf(bin.absolutePath) + args
                      else listOf(bin.absolutePath, key) + args
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.outputStream.use { if (keyOnStdin) it.write((key + "\n").toByteArray()) }
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            val clean = out.replace(key, "<superkey>")
            if (args.firstOrNull() == "hello") Log.i(TAG, "hello: exit=${p.exitValue()} out=${clean.trim().take(200)}")
            FoxlinkLane.LaneResult(clean, p.exitValue())
        } catch (e: Exception) {
            Log.w(TAG, "$tool run failed: ${e.javaClass.simpleName}: ${e.message?.replace(key, "<superkey>")}")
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
        return kpatchSu(context, timeoutSec, command)
    }

    /** Like [exec], but hands over the running process (see ForeignRoot.start). */
    fun start(context: Context, command: String): Process? {
        if (!isActive(context)) return null
        val bin = lib(context, "libkpatch.so")
        return try {
            ProcessBuilder(bin.absolutePath, superKey(context), "su", "-M", "-c", command).start()
        } catch (e: Exception) {
            Log.w(TAG, "start failed: ${e.javaClass.simpleName}")
            null
        }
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
        run(context, 10, "list")?.output.orEmpty()
            .lineSequence().mapNotNull { it.trim().toIntOrNull() }.toSet()
    }

    suspend fun grant(context: Context, uid: Int): Boolean = withContext(Dispatchers.IO) {
        if (uid < 0) return@withContext false
        ensureSuPath(context)
        val ok = run(context, 10, "grant", uid.toString())?.exitCode == 0
        if (ok) saveGrants(context, savedGrants(context) + uid)
        ok
    }

    suspend fun revoke(context: Context, uid: Int): Boolean = withContext(Dispatchers.IO) {
        if (uid < 0) return@withContext false
        val r = run(context, 10, "revoke", uid.toString())
        // Drop it from our list even if the kernel had already forgotten it.
        saveGrants(context, savedGrants(context) - uid)
        r != null
    }

    private fun ensureSuPath(context: Context) {
        val cur = run(context, 10, "path")?.output?.trim()?.lineSequence()?.firstOrNull()?.trim()
        if (cur != SU_PATH) run(context, 10, "reset", SU_PATH)
    }

    /** Re-apply the su path and every saved grant (they don't survive a reboot). */
    suspend fun reapply(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!isActive(context)) return@withContext false
        ensureSuPath(context)
        val live = grantedUids(context)
        var ok = true
        for (uid in savedGrants(context) - live) {
            if (run(context, 10, "grant", uid.toString())?.exitCode != 0) ok = false
        }
        Log.i(TAG, "re-applied kernel su path + ${savedGrants(context).size} grant(s), ok=$ok")
        ok
    }
}
