package com.sovereign.app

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

    /**
     * Run a shell command as root via a foreign `su -c`. Null when no foreign
     * su is usable; otherwise the merged output and the command's exit code.
     */
    suspend fun execute(command: String): FoxlinkLane.LaneResult? =
        withContext(Dispatchers.IO) {
            run(listOf("su", "-c", command), TIMEOUT_SECONDS)
        }

    /** True when a foreign su proves root right now (`su -c id` => uid=0). */
    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        val r = run(listOf("su", "-c", "id"), 6L)
        r != null && r.exitCode == 0 && r.output.contains("uid=0")
    }
}
