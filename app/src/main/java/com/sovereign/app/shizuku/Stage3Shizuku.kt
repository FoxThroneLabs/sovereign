package com.sovereign.app.shizuku

import com.sovereign.app.R
import com.sovereign.app.tr
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import com.google.gson.Gson
import com.sovereign.app.RootShell
import rikka.shizuku.server.ConfigManager
import rikka.shizuku.server.ServerConstants
import rikka.shizuku.server.SovereignConfig
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Stage 3 — app-side controller for Sovereign's Shizuku server.
 *
 * The server is Sovereign's own process (rikka.shizuku.server
 * .SovereignShizukuService) running with shell identity. It is bootstrapped
 * through whichever shell lane Sovereign already has — the Foxlink lane on
 * stock, the daemon/root path when rooted — by running app_process against
 * Sovereign's own APK, the same mechanism Shizuku's starter uses. After
 * bootstrap the server lives on its own; the lane was only the launchpad.
 * This app then talks to it through the standard Shizuku client API, the
 * same way Shizuku's manager app talks to its server.
 */
object Stage3Shizuku {

    const val SERVER_CLASS = "rikka.shizuku.server.SovereignShizukuService"
    const val SERVER_LOG = "/data/local/tmp/sov_shizuku.log"
    const val EVENTS_LOG = "/data/local/tmp/sov_shizuku_events.log"

    fun isServerAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    // ---- Watchdog + uptime tracking ----
    // aliveSinceMs is when this app first observed the current server
    // alive, persisted across app restarts. It is a lower bound on the
    // server's true uptime (the server may predate tracking), so the
    // status line never overstates how long it has been up.
    @Volatile private var appContext: Context? = null
    @Volatile private var aliveSinceMs: Long = 0L
    private val watchdogStarted = AtomicBoolean(false)

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("stage3_shizuku", Context.MODE_PRIVATE)

    private fun noteAlive() {
        if (aliveSinceMs == 0L) {
            aliveSinceMs = System.currentTimeMillis()
            appContext?.let { ctx ->
                try {
                    prefs(ctx).edit().putLong("alive_since_ms", aliveSinceMs).apply()
                } catch (e: Exception) {
                    // Persistence is a courtesy; the in-memory value works.
                }
            }
        }
    }

    private fun noteDead() {
        if (aliveSinceMs != 0L) {
            aliveSinceMs = 0L
            appContext?.let { ctx ->
                try {
                    prefs(ctx).edit().remove("alive_since_ms").apply()
                } catch (e: Exception) {
                    // Same courtesy rule as noteAlive.
                }
            }
        }
    }

    private fun formatDuration(ms: Long): String {
        val mins = ms / 60000
        return when {
            mins < 1 -> tr(R.string.s3_just_now)
            mins < 60 -> mins.toString() + "m"
            else -> (mins / 60).toString() + "h " + (mins % 60).toString() + "m"
        }
    }

    /**
     * The watchdog: while the app process lives, re-check the server
     * every minute and relaunch it through ensureStarted when it has
     * died (the low-memory killer is the usual suspect). Started once
     * from the app-launch and lane-ready hooks; the relaunch itself
     * still rides whichever shell lane is available, so a dead lane
     * just means the next tick tries again.
     */
    private fun startWatchdog(context: Context) {
        appContext = context.applicationContext
        if (aliveSinceMs == 0L) {
            try {
                aliveSinceMs = prefs(context).getLong("alive_since_ms", 0L)
            } catch (e: Exception) {
                // Fresh start - tracking begins at first observation.
            }
        }
        if (!watchdogStarted.compareAndSet(false, true)) return
        autoScope.launch {
            while (true) {
                delay(60_000)
                try {
                    if (isServerAlive()) {
                        noteAlive()
                    } else {
                        noteDead()
                        ensureStarted(context)
                    }
                } catch (e: Exception) {
                    // Next tick retries.
                }
            }
        }
    }

    fun statusText(): String {
        if (!isServerAlive()) {
            noteDead()
            return "Not running"
        }
        noteAlive()
        return try {
            val version = Shizuku.getVersion()
            val uid = Shizuku.getUid()
            val who = if (uid == 0) "root" else if (uid == 2000) "shell" else "uid $uid"
            val since = aliveSinceMs
            val up = if (since > 0L) {
                " · up " + formatDuration(System.currentTimeMillis() - since)
            } else {
                ""
            }
            "Running — Shizuku API v$version · $who$up"
        } catch (e: Exception) {
            "Running"
        }
    }

    /**
     * Launch the server through the current shell lane. Returns the lane's
     * reply; the server detaches (setsid) so it survives the lane session.
     */
    private val autoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startInFlight = AtomicBoolean(false)
    private val retryRequested = AtomicBoolean(false)

    /**
     * Auto-start hook, fired when the Foxlink lane connects: if the
     * server is not already alive, bootstrap it through the new lane.
     * This is what makes Stage 3 survive reboots without a manual tap -
     * once Sovereign runs and its lane comes up, the server follows.
     */
    fun onLaneReady(context: Context) {
        startWatchdog(context)
        autoScope.launch {
            delay(600)
            ensureStarted(context)
        }
    }

    /**
     * Auto-start hook for app launch: covers the rooted/daemon path and
     * the case where the lane is already up. Harmless when no shell
     * path exists yet - the launch simply fails, and the lane hook
     * retries when the lane connects.
     */
    fun onAppLaunch(context: Context) {
        startWatchdog(context)
        autoScope.launch { ensureStarted(context) }
    }

    private suspend fun ensureStarted(context: Context) {
        if (isServerAlive()) {
            noteAlive()
            return
        }
        if (!startInFlight.compareAndSet(false, true)) {
            // Another attempt is already running (e.g. the app-launch
            // hook fired just before the lane came up, and its attempt
            // is still walking the slow daemon-first path). Ask it to
            // run once more when it finishes instead of losing this
            // trigger - that race cost one auto-start on 2026-11-25.
            retryRequested.set(true)
            return
        }
        try {
            startServer(context.applicationContext)
            repeat(10) {
                delay(700)
                if (isServerAlive()) return
            }
        } catch (e: Exception) {
            // No shell path yet - the lane hook will retry on connect.
        } finally {
            startInFlight.set(false)
            if (retryRequested.compareAndSet(true, false) && !isServerAlive()) {
                ensureStarted(context)
            }
        }
    }

    /** Kill the running server (if any) and bring a fresh one up. */
    suspend fun restartServer(context: Context): String {
        RootShell.execute("pidof sovereign_shizuku_server | xargs -r kill; echo done")
        noteDead()
        delay(700)
        ensureStarted(context)
        return if (isServerAlive()) tr(R.string.s3_server_restarted) else tr(R.string.s3_restart_underway_the_watchdog_will_finish)
    }

    /**
     * The server's process id, located the same way restartServer
     * locates it - pidof on the server's nice name through the shell
     * lane. Null when the server is not running or the lane is down.
     */
    suspend fun serverPid(): Int? = withContext(Dispatchers.IO) {
        try {
            val out = RootShell.execute("pidof sovereign_shizuku_server")
            out.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Compact identity line for the Stage 3 card: the server PID and
     * the Shizuku API version the running server reports (the same
     * Shizuku.getVersion() call statusText uses). When the server is
     * down the PID reads "not running" instead of the line failing.
     */
    suspend fun serverInfoText(): String {
        if (!isServerAlive()) return tr(R.string.s3_server_pid_not_running)
        val pid = serverPid()
        val version = try {
            Shizuku.getVersion()
        } catch (e: Exception) {
            null
        }
        val pidPart = if (pid != null) "Server PID: $pid" else "Server PID: unknown"
        val verPart = if (version != null) "Shizuku API v$version" else "Shizuku API version unknown"
        return "$pidPart \u00b7 $verPart"
    }

    /**
     * Live proof that the deep API works: run a process through the
     * server (IShizukuService.newProcess) and return its first output
     * line - for the shell server that reads uid=2000(shell).
     */
    suspend fun selfTestNewProcess(): String = withContext(Dispatchers.IO) {
        try {
            // Shizuku.newProcess is private in the upstream client API
            // (clients are expected to work through binder wrappers);
            // for a self-test we call it reflectively - it is our own
            // vendored copy, so the signature is pinned.
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("id"), null, null) as Process
            val out = process.inputStream.bufferedReader().readText().trim()
            process.waitFor()
            out.lineSequence().firstOrNull()?.take(90) ?: "no output"
        } catch (e: Exception) {
            "failed: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * P4 proof: bind Sovereign's own demo user service through the
     * standard Shizuku user-service path and ping it. The service runs
     * in its own app_process with the server's identity, so a pong
     * carrying uid=2000 proves the full addUserService round trip -
     * process fork, binder hand-off, transact - not just newProcess.
     */
    suspend fun selfTestUserService(context: Context): String = withContext(Dispatchers.IO) {
        if (!isServerAlive()) return@withContext "server not running"
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, DemoUserService::class.java.name)
        ).daemon(false).version(1)
        val deferred = CompletableDeferred<IBinder?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                deferred.complete(service)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                // The result (or timeout) already decided the outcome.
            }
        }
        try {
            Shizuku.bindUserService(args, conn)
            val binder = withTimeoutOrNull(15_000) { deferred.await() }
                ?: return@withContext "timed out waiting for the user service"
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                val ok = binder.transact(DemoUserService.TRANSACTION_PING, data, reply, 0)
                if (!ok) "transact refused" else reply.readString() ?: "empty reply"
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (e: Exception) {
            "failed: " + (e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                Shizuku.unbindUserService(args, conn, true)
            } catch (e: Exception) {
                // Already gone - the test result stands either way.
            }
        }
    }

    /**
     * Clear a recorded grant (or denial) for one uid through the
     * server's own manager call. The server force-stops the app,
     * removes any user services it was running, and persists the
     * cleared flags - the checker then reads the app as Never asked.
     * Returns false when the server is unreachable.
     */
    suspend fun revokeGrant(uid: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            Shizuku.updateFlagsForUid(uid, ConfigManager.MASK_PERMISSION, 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** One line of the server's event log (see ShizukuEventLog). */
    data class ServerEvent(
        val timeMs: Long,
        val type: String,
        val detail: String
    )

    /**
     * The server's event log, newest first. Read through the shell
     * lane like the grant store; an unreachable lane or a missing
     * file (server never ran) both read as an empty list.
     */
    suspend fun readEvents(): List<ServerEvent> = withContext(Dispatchers.IO) {
        try {
            val out = RootShell.execute("tail -n 80 $EVENTS_LOG 2>/dev/null")
            out.lineSequence().mapNotNull { line ->
                val parts = line.split("|", limit = 3)
                if (parts.size == 3) {
                    parts[0].toLongOrNull()?.let { ServerEvent(it, parts[1], parts[2]) }
                } else {
                    null
                }
            }.toList().reversed()
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun startServer(context: Context): String {
        val apk = context.applicationInfo.sourceDir
        val libDir = context.applicationInfo.nativeLibraryDir
        val cmd = "app_process -Djava.class.path=$apk -Dshizuku.library.path=$libDir " +
            "/system/bin --nice-name=sovereign_shizuku_server $SERVER_CLASS >$SERVER_LOG 2>&1 </dev/null & echo LAUNCHED"
        return RootShell.execute(cmd)
    }

    /**
     * One installed Shizuku client app and its grant state in Sovereign's
     * Stage 3 store: "Granted", "Denied", "Never asked", or "Unknown"
     * when the store could not be read (no shell lane yet).
     */
    data class ClientApp(
        val packageName: String,
        val label: String,
        val uid: Int,
        val state: String
    )

    /**
     * The Shizuku-app checker: enumerate installed apps that request the
     * API_V23 permission (the same filter the server pushes its binder
     * to), then read each one's grant state from the server's own store
     * at /data/user_de/0/com.android.shell/sovereign_shizuku.json through
     * the shell lane. A view over that store - never a second store.
     */
    suspend fun listClientApps(context: Context): List<ClientApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val infos = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }
        } catch (e: Exception) {
            emptyList()
        }

        var storeKnown = true
        var flagsByUid: Map<Int, Int> = emptyMap()
        // The store read rides the shell lane; on a cold open the lane may
        // still be connecting when the card first scans, so one retry after
        // a short wait before falling back to "Unknown" states.
        var attempt = 0
        while (true) {
            try {
                val out = RootShell.execute(
                    "if [ -f /data/user_de/0/com.android.shell/sovereign_shizuku.json ]; then " +
                        "echo SOV_HAVE; cat /data/user_de/0/com.android.shell/sovereign_shizuku.json; " +
                        "else echo SOV_NONE; fi"
                )
                when {
                    out.contains("SOV_NONE") -> {
                        // No store file yet = no grant decisions recorded.
                        storeKnown = true
                        flagsByUid = emptyMap()
                    }
                    out.contains("SOV_HAVE") -> {
                        storeKnown = true
                        val json = out.substringAfter("SOV_HAVE").trim()
                        val cfg = Gson().fromJson(json, SovereignConfig::class.java)
                        if (cfg?.packages != null) {
                            flagsByUid = cfg.packages.associate { it.uid to it.flags }
                        }
                    }
                    else -> storeKnown = false
                }
            } catch (e: Exception) {
                storeKnown = false
            }
            if (storeKnown || attempt >= 1) break
            attempt++
            delay(1500)
        }

        val result = ArrayList<ClientApp>()
        for (pi in infos) {
            val perms = pi.requestedPermissions ?: continue
            if (!perms.contains(ServerConstants.PERMISSION)) continue
            val ai = pi.applicationInfo ?: continue
            if (pi.packageName == context.packageName) continue
            val flags = flagsByUid[ai.uid]
            val state = when {
                !storeKnown -> "Unknown"
                flags == null -> "Never asked"
                (flags and ConfigManager.FLAG_ALLOWED) != 0 -> "Granted"
                (flags and ConfigManager.FLAG_DENIED) != 0 -> "Denied"
                else -> "Never asked"
            }
            val label = try {
                pm.getApplicationLabel(ai).toString()
            } catch (e: Exception) {
                pi.packageName
            }
            result.add(ClientApp(pi.packageName, label, ai.uid, state))
        }
        result.sortBy { it.label.lowercase() }
        result
    }
}
