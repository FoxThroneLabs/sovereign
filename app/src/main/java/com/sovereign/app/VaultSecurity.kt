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
        MODE_1_MIN -> tr(R.string.auto_1_minute)
        MODE_5_MIN -> tr(R.string.auto_5_minutes)
        MODE_15_MIN -> tr(R.string.auto_15_minutes)
        else -> tr(R.string.vs_when_i_leave)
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

    // ---- Automatic backup (per store) ----
    // Each store (real / decoy) has its own destination folder, its own
    // on/off switch, its own backup file base name, and its own
    // last-backup bookkeeping. Nothing here is shared between stores:
    // one store's automatic backup never reads or touches the other's
    // settings. The backup passphrase itself is NOT here — it lives
    // inside each store's encrypted payload (see SovereignVault).
    private const val KEY_AB_ENABLED = "ab_enabled"
    private const val KEY_AB_TREE_URI = "ab_tree_uri"
    private const val KEY_AB_BASE_NAME = "ab_base_name"
    private const val KEY_AB_LAST_AT = "ab_last_at"
    private const val KEY_AB_LAST_ERROR = "ab_last_error"

    private fun abKey(base: String, decoy: Boolean): String =
        if (decoy) base + "_decoy" else base + "_real"

    fun autoBackupEnabled(context: Context, decoy: Boolean): Boolean =
        prefs(context).getBoolean(abKey(KEY_AB_ENABLED, decoy), false)

    fun setAutoBackupEnabled(context: Context, decoy: Boolean, enabled: Boolean) {
        prefs(context).edit().putBoolean(abKey(KEY_AB_ENABLED, decoy), enabled).apply()
    }

    /** The SAF tree URI of the folder this store backs up to; null when not chosen. */
    fun autoBackupTreeUri(context: Context, decoy: Boolean): String? =
        prefs(context).getString(abKey(KEY_AB_TREE_URI, decoy), null)

    fun setAutoBackupTreeUri(context: Context, decoy: Boolean, uri: String?) {
        val edit = prefs(context).edit()
        if (uri == null) edit.remove(abKey(KEY_AB_TREE_URI, decoy)) else edit.putString(abKey(KEY_AB_TREE_URI, decoy), uri)
        edit.apply()
    }

    /** This store's backup file base name (see VaultBackupNames). */
    fun autoBackupBaseName(context: Context, decoy: Boolean): String =
        prefs(context).getString(abKey(KEY_AB_BASE_NAME, decoy), null) ?: VaultBackupNames.DEFAULT_BASE

    fun setAutoBackupBaseName(context: Context, decoy: Boolean, base: String) {
        prefs(context).edit().putString(abKey(KEY_AB_BASE_NAME, decoy), base).apply()
    }

    /** When this store's last automatic backup succeeded, epoch ms; 0 when never. */
    fun autoBackupLastAt(context: Context, decoy: Boolean): Long =
        prefs(context).getLong(abKey(KEY_AB_LAST_AT, decoy), 0L)

    fun setAutoBackupLastAt(context: Context, decoy: Boolean, at: Long) {
        prefs(context).edit().putLong(abKey(KEY_AB_LAST_AT, decoy), at).apply()
    }

    /** Why this store's last automatic backup failed, in plain words; null when it worked. */
    fun autoBackupLastError(context: Context, decoy: Boolean): String? =
        prefs(context).getString(abKey(KEY_AB_LAST_ERROR, decoy), null)

    fun setAutoBackupLastError(context: Context, decoy: Boolean, error: String?) {
        val edit = prefs(context).edit()
        if (error == null) edit.remove(abKey(KEY_AB_LAST_ERROR, decoy)) else edit.putString(abKey(KEY_AB_LAST_ERROR, decoy), error)
        edit.apply()
    }

    /** Forget one store's automatic-backup bookkeeping (its vault was deleted). */
    fun clearAutoBackup(context: Context, decoy: Boolean) {
        prefs(context).edit()
            .remove(abKey(KEY_AB_ENABLED, decoy))
            .remove(abKey(KEY_AB_TREE_URI, decoy))
            .remove(abKey(KEY_AB_BASE_NAME, decoy))
            .remove(abKey(KEY_AB_LAST_AT, decoy))
            .remove(abKey(KEY_AB_LAST_ERROR, decoy))
            .apply()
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
