package com.sovereign.app

import android.content.Context
import android.provider.Settings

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
    private const val ASKED_AT_BOOT = "safe_mode_asked_at_boot"

    private fun prefs(c: Context) = c.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    private fun global(c: Context, key: String) = Settings.Global.getInt(c.contentResolver, key, 0)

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
        // Android turns airplane mode on in Safe Mode and leaves it on; note it was off.
        val note = on && ok && global(context, Settings.Global.AIRPLANE_MODE_ON) == 0
        prefs(context).edit().apply {
            if (note) putInt(ASKED_AT_BOOT, global(context, Settings.Global.BOOT_COUNT)) else remove(ASKED_AT_BOOT)
        }.apply()
        return ok
    }

    /** After Safe Mode: airplane mode off again, when it was off before. Sovereign never runs in Safe Mode itself. */
    suspend fun putAirplaneModeBack(context: Context) {
        val asked = prefs(context).getInt(ASKED_AT_BOOT, -1)
        if (asked < 0 || global(context, Settings.Global.BOOT_COUNT) <= asked) return   // not asked, or not restarted yet
        if (global(context, Settings.Global.AIRPLANE_MODE_ON) == 1) {
            RootShell.execute("cmd connectivity airplane-mode disable")
            if (global(context, Settings.Global.AIRPLANE_MODE_ON) == 1) return   // no root yet: try at the next look
        }
        prefs(context).edit().remove(ASKED_AT_BOOT).apply()
    }
}
