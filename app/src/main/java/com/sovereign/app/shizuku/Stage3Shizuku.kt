package com.sovereign.app.shizuku

import android.content.Context
import com.sovereign.app.RootShell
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
    suspend fun startServer(context: Context): String {
        val apk = context.applicationInfo.sourceDir
        val libDir = context.applicationInfo.nativeLibraryDir
        val cmd = "app_process -Djava.class.path=$apk -Dshizuku.library.path=$libDir " +
            "/system/bin --nice-name=sovereign_shizuku_server $SERVER_CLASS >$SERVER_LOG 2>&1 </dev/null & echo LAUNCHED"
        return RootShell.execute(cmd)
    }
}
