package com.sovereign.app

import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Sovereign's Shizuku bridge — the second of the two privilege paths.
 * (Magisk root is primary; Shizuku is the fallback for unrooted users.)
 * Decided with the two-path strategy; built 2026-10-21.
 *
 * Rules of the road:
 *  - Every entry point is safe to call when Shizuku isn't running:
 *    it answers "not ready" instead of throwing.
 *  - execute() runs shell-UID commands — NOT root. Partition writes
 *    and /data/adb still require su; this bridge is for the tier of
 *    work shell privileges can honestly do.
 */
object ShizukuBridge {

    const val PERMISSION_REQUEST_CODE = 20261021

    enum class State { NOT_RUNNING, NO_PERMISSION, READY }

    fun state(): State {
        if (!isAlive()) return State.NOT_RUNNING
        return if (hasPermission()) State.READY else State.NO_PERMISSION
    }

    fun isAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun hasPermission(): Boolean {
        if (!isAlive()) return false
        return try {
            Shizuku.checkSelfPermission() ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
    }

    /** Shows Shizuku's own permission dialog. The result arrives via
     *  the listener the UI registers (see addPermissionResultListener). */
    fun requestPermission() {
        if (!isAlive()) return
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (t: Throwable) {
            // Binder raced us; the UI re-checks state when it resumes.
        }
    }

    fun addPermissionResultListener(
        listener: Shizuku.OnRequestPermissionResultListener
    ) {
        Shizuku.addRequestPermissionResultListener(listener)
    }

    fun removePermissionResultListener(
        listener: Shizuku.OnRequestPermissionResultListener
    ) {
        Shizuku.removeRequestPermissionResultListener(listener)
    }

    /**
     * Runs [command] via `sh -c` in Shizuku's remote process and returns
     * combined output. Returns an "Error: ..." string (RootShell's
     * convention) when Shizuku isn't READY or the process fails to start.
     * Blocking — call from a background dispatcher.
     */
    fun execute(command: String): String {
        if (state() != State.READY) return "Error: Shizuku not ready"
        return try {
            val process = Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)
            val out = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream))
                .forEachLine { out.appendLine(it) }
            BufferedReader(InputStreamReader(process.errorStream))
                .forEachLine { out.appendLine(it) }
            val code = process.waitFor()
            val text = out.toString().trim()
            if (code != 0 && text.isEmpty()) "Error: exit $code" else text
        } catch (t: Throwable) {
            "Error: ${t.message}"
        }
    }
}
