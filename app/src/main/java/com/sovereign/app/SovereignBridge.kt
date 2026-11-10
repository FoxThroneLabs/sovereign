package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

object SovereignBridge {

    enum class State { READY, NOT_RUNNING }

    private suspend fun runClient(context: Context, command: String): String = withContext(Dispatchers.IO) {
        val apkPath = context.applicationInfo.sourceDir
        val cmd = "CLASSPATH=$apkPath app_process /system/bin com.sovereign.app.SovereignDaemonClient $command"
        val output = RootShell.execute(cmd)
        output.trim()
    }

    suspend fun state(context: Context): State {
        if (!RootShell.isRooted()) return State.NOT_RUNNING
        val pingRes = runClient(context, "ping")
        return if (pingRes.trim() == "ok pong") State.READY else State.NOT_RUNNING
    }

    suspend fun execute(context: Context, command: String): String {
        val st = state(context)
        if (st != State.READY) return "Error: Daemon not ready"
        val res = runClient(context, command)
        return if (res.startsWith("ok") || res.startsWith("err")) {
            if (res.startsWith("ok")) res else "Error: $res"
        } else {
            "Error: $res"
        }
    }

    suspend fun getStatus(context: Context): String {
        return runClient(context, "status")
    }

    suspend fun getBootState(context: Context): String {
        return runClient(context, "boot-state")
    }

    suspend fun policyRead(context: Context): String = withContext(Dispatchers.IO) {
        val res = runClient(context, "spirit-policy-read")
        if (res.startsWith("ok ")) {
            res.substring(3).trim()
        } else if (res == "ok") {
            ""
        } else {
            res
        }
    }

    suspend fun policyWrite(context: Context, json: String): String = withContext(Dispatchers.IO) {
        val escapedJson = json.replace("'", "'\\''")
        runClient(context, "spirit-policy-write '$escapedJson'")
    }

    suspend fun authorize(context: Context, pkg: String, cert: String, scope: String): String = withContext(Dispatchers.IO) {
        runClient(context, "spirit-authorize $pkg $cert $scope")
    }

    suspend fun setSpiritEnabled(context: Context, on: Boolean): String = withContext(Dispatchers.IO) {
        runClient(context, "spirit-set-enabled ${if (on) 1 else 0}")
    }
}

fun getCertHash(context: Context, packageName: String): String? {
    return try {
        val pm = context.packageManager
        val certs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            info.signatures
        }
        val sig = certs?.firstOrNull() ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(sig.toByteArray())
        val sb = StringBuilder()
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        sb.toString().lowercase()
    } catch (e: Exception) {
        null
    }
}
