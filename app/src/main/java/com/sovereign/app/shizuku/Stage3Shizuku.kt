package com.sovereign.app.shizuku

import android.content.Context
import com.sovereign.app.RootShell
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    fun isServerAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    fun statusText(): String {
        if (!isServerAlive()) return "Not running"
        return try {
            val version = Shizuku.getVersion()
            val uid = Shizuku.getUid()
            val who = if (uid == 0) "root" else if (uid == 2000) "shell" else "uid $uid"
            "Running — Shizuku API v$version · $who"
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
        autoScope.launch { ensureStarted(context) }
    }

    private suspend fun ensureStarted(context: Context) {
        if (isServerAlive()) return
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

    suspend fun startServer(context: Context): String {
        val apk = context.applicationInfo.sourceDir
        val libDir = context.applicationInfo.nativeLibraryDir
        val cmd = "app_process -Djava.class.path=$apk -Dshizuku.library.path=$libDir " +
            "/system/bin --nice-name=sovereign_shizuku_server $SERVER_CLASS >$SERVER_LOG 2>&1 </dev/null & echo LAUNCHED"
        return RootShell.execute(cmd)
    }
}
