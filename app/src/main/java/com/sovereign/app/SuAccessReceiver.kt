package com.sovereign.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the su-request notification's Grant / Deny buttons, and watches for
 * newly installed apps so magiskd will call Sovereign's provider on their first
 * su request (see SuAccess / SovereignMagiskProvider).
 */
class SuAccessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            SuAccess.ACTION_GRANT, SuAccess.ACTION_GRANT_HOUR -> {
                val uid = intent.getIntExtra(SuAccess.EXTRA_UID, -1)
                if (uid < 0) return
                // Plain Grant is forever; the "1 hour" button sets an expiry.
                val until = if (intent.action == SuAccess.ACTION_GRANT_HOUR)
                    System.currentTimeMillis() / 1000L + SuAccess.HOUR_SEC else 0L
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { SuAccess.grant(app, uid, until) } finally { pending.finish() }
                }
            }
            SuAccess.ACTION_DENY -> {
                val uid = intent.getIntExtra(SuAccess.EXTRA_UID, -1)
                if (uid < 0) return
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { SuAccess.deny(app, uid) } finally { pending.finish() }
                }
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                // Re-arm the watcher after a reboot without the user opening the app.
                SuAccess.ensureChannel(app)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { SuAccess.seedWatch(app); SlowBoot.atBoot() } finally { pending.finish() }
                }
            }
            Intent.ACTION_PACKAGE_ADDED -> {
                // Skip the "replaced" half of an update — the uid is already watched.
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val uid = intent.getIntExtra(Intent.EXTRA_UID, -1)
                if (uid < 0) return
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        if (GrantSource.backend() == GrantSource.Backend.MAGISK) SuAccess.watchUid(uid)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
