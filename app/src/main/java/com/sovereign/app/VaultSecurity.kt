package com.sovereign.app

import android.content.Context

/**
 * Settings + counters for the Vault's Security & Privacy section
 * (approved 2026-12-06). Plain SharedPreferences: nothing here is a
 * secret — the auto-lock choice, the wipe toggle, and the failed
 * attempt counter. The counter lives in prefs on purpose, so it
 * survives app restarts and reboots.
 */
object VaultSecurity {
    private const val PREFS_NAME = "vault_security"
    private const val KEY_AUTO_LOCK_MODE = "auto_lock_mode"
    private const val KEY_WIPE_ENABLED = "wipe_enabled"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"

    const val WIPE_THRESHOLD = 10

    // Auto-lock modes: 0 = 1 minute, 1 = 5 minutes, 2 = 15 minutes,
    // 3 = only when leaving the Vault screens.
    const val MODE_1_MIN = 0
    const val MODE_5_MIN = 1
    const val MODE_15_MIN = 2
    const val MODE_ON_LEAVE = 3
    const val DEFAULT_MODE = MODE_5_MIN

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun autoLockMode(context: Context): Int =
        prefs(context).getInt(KEY_AUTO_LOCK_MODE, DEFAULT_MODE)

    fun setAutoLockMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_AUTO_LOCK_MODE, mode).apply()
    }

    fun autoLockLabel(mode: Int): String = when (mode) {
        MODE_1_MIN -> "1 minute"
        MODE_5_MIN -> "5 minutes"
        MODE_15_MIN -> "15 minutes"
        else -> "When I leave"
    }

    /** Lock timeout in ms, or null when the mode is "when I leave". */
    fun autoLockMillis(context: Context): Long? = when (autoLockMode(context)) {
        MODE_1_MIN -> 60_000L
        MODE_5_MIN -> 5 * 60_000L
        MODE_15_MIN -> 15 * 60_000L
        else -> null
    }

    fun wipeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WIPE_ENABLED, false)

    fun setWipeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WIPE_ENABLED, enabled).apply()
    }

    fun failedAttempts(context: Context): Int =
        prefs(context).getInt(KEY_FAILED_ATTEMPTS, 0)

    /** Records one failed real-vault unlock and returns the new count. */
    fun recordFailure(context: Context): Int {
        val next = failedAttempts(context) + 1
        prefs(context).edit().putInt(KEY_FAILED_ATTEMPTS, next).apply()
        return next
    }

    fun resetFailures(context: Context) {
        prefs(context).edit().putInt(KEY_FAILED_ATTEMPTS, 0).apply()
    }

    // In-memory last-activity stamp for the inactivity auto-lock.
    // Updated by the Vault UI on pointer activity and navigation.
    @Volatile
    var lastActivityAt: Long = System.currentTimeMillis()

    fun touch() {
        lastActivityAt = System.currentTimeMillis()
    }
}
