package com.sovereign.app

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Run commands as root through a FOREIGN provider's `su` (Magisk, KernelSU,
 * APatch, or any other PATH su) when Sovereign's own daemon is not the ruler.
 *
 * Why this exists (reviewer catch #1): RootProviders.detect() already *detects*
 * a foreign provider — it even runs `su -c id` to prove it — but every real
 * root OPERATION in the app went only through SovereignSu (the daemon). On a
 * Magisk/KernelSU/APatch phone that meant "detected, but unusable." RootShell
 * now tries this lane when the daemon can't answer, so the app's root features
 * work under whichever provider rules the device.
 *
 * The result type is FoxlinkLane.LaneResult so RootShell can treat the daemon,
 * this foreign lane, and the Foxlink shell lane uniformly.
 *
 * Contract:
 *   - returns null  -> no foreign su is present/usable on PATH (caller should
 *     keep falling back, e.g. to the Foxlink shell lane). `su` missing throws
 *     IOException from ProcessBuilder; a timeout also yields null.
 *   - returns LaneResult(output, exitCode) -> a foreign su ran the command.
 *     exitCode 0 is success; nonzero (e.g. the manager denied the request, or
 *     the command itself failed) is the foreign root's honest answer and is
 *     surfaced, never masked by a silent shell fallback.
 *
 * stdout and stderr are merged (redirectErrorStream) to match LaneResult's
 * single `output`, exactly as the Foxlink/ADB shell lane already does.
 */
object ForeignRoot {

    /** Mirrors SovereignSu's handshake timeout budget for a root command. */
    private const val TIMEOUT_SECONDS = 120L

    private fun run(command: List<String>, timeoutSeconds: Long): FoxlinkLane.LaneResult? {
        return try {
            val p = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            // Close stdin now: a held-open stdin hangs a su that reads to EOF.
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            FoxlinkLane.LaneResult(out, p.exitValue())
        } catch (e: Exception) {
            // IOException => no `su` on PATH. Any failure => let the caller fall through.
            null
        }
    }

    /** The su path that last proved uid=0, cached so execute() reuses it. */
    @Volatile private var workingSu: String? = null

    /**
     * Ordered su candidates. The decisive ones come from THIS process's own
     * mount namespace: an app is forked from zygote, so it inherits whatever
     * tmpfs Magisk mounted (e.g. /debug_ramdisk) wherever it landed on this
     * ROM — reading /proc/self/mountinfo finds it without guessing. Bare "su"
     * stays in the list for ROMs/providers that do put su on PATH; the fixed
     * paths cover the rest (KernelSU/APatch included via PATH "su").
     *
     * This is why detection is ROM-independent: we never assume PATH.
     */
    fun suCandidates(): List<String> {
        val found = LinkedHashSet<String>()
        runCatching {
            File("/proc/self/mountinfo").readLines().forEach { line ->
                // the magisk core tmpfs line: "... - tmpfs magisk rw,..."
                // (skip its .magisk/worker + .magisk/pts submounts).
                val mp = line.split(" ").getOrNull(4)
                if (mp != null && line.contains(" - tmpfs magisk ") &&
                    !mp.contains("/.magisk")
                ) {
                    found.add("$mp/su")
                }
            }
        }
        found.add("/debug_ramdisk/su")
        found.add("su")
        found.add("/sbin/su")
        found.add("/system/bin/su")
        found.add("/system/xbin/su")
        return found.toList()
    }

    /**
     * First candidate su that proves uid=0 right now (cached). magiskd
     * auto-allows the manager (com.sovereign.app), so the real su grants
     * silently. Null when no candidate yields root.
     */
    private fun firstWorkingSu(): String? {
        workingSu?.let { return it }
        // On a kernel-patch-only phone there is no su for us at all; don't re-probe
        // every candidate before every command. Re-check after a minute.
        if (System.currentTimeMillis() < noSuUntil) return null
        for (su in suCandidates()) {
            val r = run(listOf(su, "-c", "id"), 6L)
            if (r != null && r.exitCode == 0 && r.output.contains("uid=0")) {
                workingSu = su
                return su
            }
        }
        noSuUntil = System.currentTimeMillis() + 60_000L
        return null
    }

    @Volatile private var noSuUntil = 0L

    /** Kernel-patch root (KernelPatch + this install's SuperKey), when no su answers. */
    private fun kernelLane(command: String): FoxlinkLane.LaneResult? {
        val ctx = KernelRoot.context() ?: return null
        return KernelRoot.exec(ctx, command, TIMEOUT_SECONDS)
    }

    /**
     * Run a shell command as root via a foreign `su -c`. Null when no foreign
     * su is usable; otherwise the merged output and the command's exit code.
     */
    suspend fun execute(command: String): FoxlinkLane.LaneResult? =
        withContext(Dispatchers.IO) {
            val su = firstWorkingSu() ?: return@withContext kernelLane(command)
            // Put the engine's own bin dir (where this `su` lives, alongside the
            // `magisk` applet, busybox, resetprop, …) on PATH. The forked engine
            // does not always export it into the shell `su -c` spawns, so a bare
            // `magisk ...` can fail "command not found" even though root works —
            // which is what left the Throne grant cards and denylist/Zygisk reads
            // dead on a Magisk-engine phone. Harmless when su is already on PATH.
            val dir = su.substringBeforeLast('/', "")
            val cmd = if (dir.isNotEmpty()) "export PATH=$dir:\$PATH; $command" else command
            run(listOf(su, "-c", cmd), TIMEOUT_SECONDS)
        }

    /**
     * Starts [command] as root and hands over the process, for a command that is fed on
     * standard input or answers with raw bytes. The caller closes it. Null without root.
     */
    suspend fun start(command: String): Process? = withContext(Dispatchers.IO) {
        val su = firstWorkingSu()
            ?: return@withContext KernelRoot.context()?.let { KernelRoot.start(it, command) }
        try { ProcessBuilder(su, "-c", command).start() } catch (_: Exception) { null }
    }

    /** True when a foreign su proves root right now (`<su> -c id` => uid=0). */
    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        firstWorkingSu() != null || KernelRoot.context()?.let { KernelRoot.isActive(it) } == true
    }
}
