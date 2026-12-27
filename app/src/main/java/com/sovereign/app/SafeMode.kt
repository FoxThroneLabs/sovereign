package com.sovereign.app

import android.content.Context

/**
 * The Foxgate's Safe Mode Ward: makes the next restart start Android in Safe Mode.
 *
 * Android reads [PROP] once while it starts and clears it itself, so it only ever
 * counts for one restart. Magisk reads the same setting and turns every module and
 * Zygisk off, so what was on is remembered first (EngineBootGuard) and offered back
 * afterwards. Versions up to 1.1.49 wrote [OLD_PROP], which nothing reads; that one
 * is only ever cleared, never carried over, so nobody restarts into Safe Mode by surprise.
 */
object SafeMode {
    private const val PROP = "persist.sys.safemode"
    private const val OLD_PROP = "persist.sys.safe_mode"

    /** True when the next restart goes into Safe Mode. */
    suspend fun isSet(): Boolean = RootShell.execute("getprop $PROP").trim() == "1"

    /** Sets or clears it, and reads it back. True when the phone took the change. */
    suspend fun set(context: Context, on: Boolean): Boolean {
        if (on) EngineBootGuard.beforeSafeMode(context)
        val now = RootShell.execute(
            "setprop $PROP '${if (on) "1" else ""}'; " +
                "[ -n \"$(getprop $OLD_PROP)\" ] && setprop $OLD_PROP ''; getprop $PROP"
        ).trim()
        val ok = if (on) now == "1" else now.isEmpty() || now == "0"
        if (on && !ok || !on && ok) EngineBootGuard.safeModeCalledOff(context)
        return ok
    }
}
