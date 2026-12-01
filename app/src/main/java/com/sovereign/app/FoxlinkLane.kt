package com.sovereign.app

import android.content.Context
import com.flyfishxu.kadb.Kadb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foxlink's persistent shell lane.
 *
 * Before this object existed, "Connected" in the Foxlink card meant a
 * one-shot test: open a Kadb connection, echo SOVEREIGN_LANE_OK, close.
 * No feature could use the lane, so on an unrooted phone every shell
 * command still died at the absent root daemon.
 *
 * FoxlinkLane holds ONE Kadb session open after the same verified echo,
 * and RootShell routes commands through it whenever sovereignd cannot
 * answer. Commands run as the adb shell user (uid 2000) — more than an
 * app, less than root — which is exactly the Foxlink tier: reads like
 * getprop / dumpsys / settings get and shell-writable settings work;
 * root-only writes fail with the shell's own permission errors, never
 * a fake success.
 *
 * Honesty rules:
 *  - A session is only "connected" after the verify echo round-trips.
 *  - A heartbeat re-verifies the session every 45 s; two consecutive
 *    failures drop the session and clear the Connected status, so the
 *    UI can never claim a lane that is not actually there.
 *  - execute() returns null when no command ran (no session, no known
 *    endpoint, reconnect failed) so callers keep their original error
 *    instead of a fabricated empty success.
 */
object FoxlinkLane {

    data class LaneResult(val output: String, val exitCode: Int)

    private const val VERIFY_COMMAND = "echo SOVEREIGN_LANE_OK"
    private const val VERIFY_TOKEN = "SOVEREIGN_LANE_OK"
    private const val HEARTBEAT_COMMAND = "echo SOVEREIGN_LANE_HB"
    private const val HEARTBEAT_TOKEN = "SOVEREIGN_LANE_HB"
    private const val SHELL_TIMEOUT_MS = 30_000L
    private const val HEARTBEAT_TIMEOUT_MS = 10_000L
    private const val HEARTBEAT_INTERVAL_MS = 45_000L
    private const val HEARTBEAT_MAX_FAILURES = 2

    private val laneScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()

    @Volatile
    private var session: Kadb? = null

    @Volatile private var lastRunTimedOut = false

    @Volatile
    private var endpointHost: String? = null

    @Volatile
    private var endpointPort: Int = -1

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var lastError: String? = null
        private set

    private var heartbeatJob: Job? = null

    fun isConnected(): Boolean = session != null

    fun hasEndpoint(): Boolean = endpointHost != null && endpointPort > 0

    fun noteContext(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Opens a session to [host]:[port] and verifies it with the lane
     * echo before calling it connected. Replaces any existing session.
     * Returns true only when the echo round-tripped on the new session.
     */
    suspend fun connect(context: Context, host: String, port: Int): Boolean {
        noteContext(context)
        WirelessAdb.ensureIdentity(context)
        return sessionMutex.withLock {
            openSessionLocked(host, port)
        }
    }

    /**
     * Runs [command] on the lane as the shell user. Reconnects once from
     * the last known endpoint when the session is missing or dies
     * mid-command. Returns null when no command actually ran.
     */
    suspend fun execute(command: String): LaneResult? {
        runOnce(command)?.let { return it }
        // A timed-out command may still be running on the device -
        // re-issuing it on a fresh session could apply it twice.
        // Only a session that died before/while sending earns a retry.
        if (lastRunTimedOut) {
            lastRunTimedOut = false
            return null
        }
        if (!reconnect()) return null
        return runOnce(command)
    }

    /** Closes the lane and clears the Connected status. */
    fun disconnect() {
        stopHeartbeat()
        val stale = session
        session = null
        if (stale != null) {
            laneScope.launch { try { stale.close() } catch (ignored: Exception) {} }
        }
        if (WirelessDebuggingManager.status.value is WirelessStatus.Connected) {
            WirelessDebuggingManager.setStatus(WirelessStatus.Idle)
        }
    }

    private suspend fun runOnce(command: String): LaneResult? {
        val kadb = session ?: return null
        return try {
            sessionMutex.withLock {
                // The session may have been dropped while waiting.
                if (session !== kadb) return null
                val response = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                    kadb.shell(command)
                }
                if (response == null) {
                    lastRunTimedOut = true
                    throw IllegalStateException("lane shell timed out")
                }
                LaneResult(response.output, response.exitCode)
            }
        } catch (e: Exception) {
            dropSession(kadb)
            null
        }
    }

    private suspend fun reconnect(): Boolean {
        val host = endpointHost ?: return false
        val port = endpointPort
        if (port <= 0) return false
        val context = appContext ?: return false
        WirelessAdb.ensureIdentity(context)
        return sessionMutex.withLock {
            if (session != null) {
                true
            } else {
                openSessionLocked(host, port)
            }
        }
    }

    /** Caller must hold sessionMutex. */
    private suspend fun openSessionLocked(host: String, port: Int): Boolean {
        closeSessionLocked()
        return try {
            val kadb = Kadb.create(host, port)
            val response = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                kadb.shell(VERIFY_COMMAND)
            }
            if (response != null && response.exitCode == 0 &&
                response.output.contains(VERIFY_TOKEN)
            ) {
                session = kadb
                endpointHost = host
                endpointPort = port
                lastError = null
                startHeartbeatLocked()
                true
            } else {
                lastError = if (response == null) {
                    "Lane test timed out"
                } else {
                    val detail = response.output.trim()
                    "Lane test failed (exit ${response.exitCode})" +
                        if (detail.isNotBlank()) ": $detail" else ""
                }
                try { kadb.close() } catch (ignored: Exception) {}
                false
            }
        } catch (e: Exception) {
            lastError = "Connection failed: ${e.message ?: e.javaClass.simpleName}"
            false
        }
    }

    private fun dropSession(expected: Kadb) {
        if (session === expected) {
            session = null
            stopHeartbeat()
            laneScope.launch { try { expected.close() } catch (ignored: Exception) {} }
            if (WirelessDebuggingManager.status.value is WirelessStatus.Connected) {
                WirelessDebuggingManager.setStatus(
                    WirelessStatus.Failed("Foxlink lane lost")
                )
            }
        }
    }

    /** Caller must hold sessionMutex. */
    private fun closeSessionLocked() {
        stopHeartbeat()
        val stale = session
        session = null
        if (stale != null) {
            try { stale.close() } catch (ignored: Exception) {}
        }
    }

    /** Caller must hold sessionMutex (or be disconnect()). */
    private fun startHeartbeatLocked() {
        stopHeartbeat()
        heartbeatJob = laneScope.launch {
            var failures = 0
            while (isActive) {
                delay(HEARTBEAT_INTERVAL_MS)
                val kadb = session ?: break
                // Never queue behind a long feature command; a busy
                // lane is a live lane, so a skipped beat is not a failure.
                if (!sessionMutex.tryLock()) continue
                val ok = try {
                    if (session !== kadb) {
                        true
                    } else {
                        val response = withTimeoutOrNull(HEARTBEAT_TIMEOUT_MS) {
                            kadb.shell(HEARTBEAT_COMMAND)
                        }
                        response != null && response.output.contains(HEARTBEAT_TOKEN)
                    }
                } catch (e: Exception) {
                    false
                } finally {
                    sessionMutex.unlock()
                }
                if (ok) {
                    failures = 0
                } else {
                    failures++
                    if (failures >= HEARTBEAT_MAX_FAILURES) {
                        dropSession(kadb)
                        break
                    }
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }
}
