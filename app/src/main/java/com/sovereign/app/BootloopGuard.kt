package com.sovereign.app

import androidx.compose.ui.res.stringResource
// ─────────────────────────────────────────────────────────────────────────────
// Bootloop recovery — the app side of the tiered guard.
//
// The daemon's tiered bootloop guard can, after repeated failed boots, drop to:
//   Stage 1 "degraded"    — modules off, root still on.
//   Stage 2 "rescue-only" — root off too (sticky), daemon still reachable.
// Both are escaped by the daemon verb `rescue-clear all`, which is callable by
// the app peer WITHOUT root (it is a repair verb, served in degraded AND
// rescue-only mode). This file surfaces that: a boot-time notification that
// tells the user what happened, and an in-app "Re-enable root" button that
// calls rescue-clear. This is the non-fastboot recovery path the Stage-2 latch
// depends on — see the attempt-62 build notes.
//
// Everything here talks to the daemon over its authed socket (SovereignSu),
// never through RootShell, so it keeps working when root is off (Stage 2).
// ─────────────────────────────────────────────────────────────────────────────

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Raised when the user taps the bootloop recovery notification. The main screen
 * watches this and jumps to the Throne tab, where [RescueRecoveryCard] lives.
 */
object RecoveryLaunch {
    var requested by mutableStateOf(false)
}

object BootloopGuard {
    const val CHANNEL = "sovereign_bootloop"
    private const val NOTIF_ID = 0x50F1

    /**
     * The daemon's current mode: "full", "degraded", "rescue-only", or null when
     * the daemon is unreachable. Parsed from the `status` line's `mode=` field.
     */
    fun queryMode(): String? {
        val resp = SovereignSu.daemonCommand("status") ?: return null
        val m = Regex("""\bmode=(\S+)""").find(resp) ?: return null
        return m.groupValues[1]
    }

    /**
     * Clears the rescue latch: turns root and modules back on by clearing the
     * degraded + hard_degraded flags and resetting the boot counter. Works in
     * degraded and rescue-only mode (no root needed). Modules re-run on the next
     * boot. Returns the daemon's reply ("ok ..." on success) or null if the
     * daemon could not be reached.
     */
    fun clearRescue(): String? = SovereignSu.daemonCommand("rescue-clear all")

    /** Query the daemon and, if it is latched, post the matching notification. */
    fun maybeNotify(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        when (queryMode()) {
            "rescue-only" -> post(
                context, nm,
                "Sovereign: temporarily unrooted",
                "Your phone failed to boot 3 times in a row, so Sovereign temporarily turned off root to get you booting again. Tap to re-enable root."
            )
            "degraded" -> post(
                context, nm,
                "Sovereign: modules disabled",
                "Your phone failed to boot 3 times in a row, so Sovereign turned off your modules to get you booting. Root is still on — tap to review."
            )
            else -> nm.cancel(NOTIF_ID) // full, or daemon unreachable: nothing to show
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Bootloop recovery", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Tells you when Sovereign turned off modules or root after repeated failed boots."
                }
            )
        }
    }

    private fun post(context: Context, nm: NotificationManager, title: String, body: String) {
        val tap = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("sovereign_open", "recovery")
        }
        val pi = PendingIntent.getActivity(
            context, NOTIF_ID, tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }
}

/** Fires on boot; posts the recovery notification if the daemon is latched. */
class BootloopGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val appContext = context.applicationContext
        Thread {
            try {
                BootloopGuard.maybeNotify(appContext)
            } catch (_: Throwable) {
                // Recovery UI is also reachable in-app; never crash the boot receiver.
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Shown on the Throne screen only when the daemon is latched (Stage 1 or 2).
 * Renders nothing in normal (full) operation. The "Re-enable" button calls the
 * daemon's rescue-clear over the socket, so it works even when root is off.
 */
@Composable
fun RescueRecoveryCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf<String?>("loading") }
    var working by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        mode = withContext(Dispatchers.IO) { BootloopGuard.queryMode() }
    }

    // Only surface when latched; stay invisible in normal operation.
    if (!done && mode != "degraded" && mode != "rescue-only") return

    val hardOff = mode == "rescue-only"
    InfoCard(if (hardOff) "Recover root" else "Modules disabled") {
        Text(
            when {
                done -> "Root and your modules are back on. Reboot to finish bringing everything back cleanly."
                hardOff -> "Your phone failed to boot repeatedly, so Sovereign turned OFF root to get you booting again. Your modules are off too. Re-enable turns root and modules back on."
                else -> "Your phone failed to boot repeatedly, so Sovereign turned OFF your modules to get you booting. Root is still on. Re-enable turns your modules back on."
            },
            color = currentTheme().bodyText,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(10.dp))

        if (!done) {
            Button(
                onClick = {
                    if (working) return@Button
                    working = true
                    error = null
                    scope.launch {
                        val resp = withContext(Dispatchers.IO) { BootloopGuard.clearRescue() }
                        working = false
                        if (resp != null && resp.startsWith("ok")) {
                            BootloopGuard.cancel(context)
                            done = true
                        } else {
                            error = resp ?: "Couldn't reach the Sovereign daemon."
                        }
                    }
                },
                enabled = !working,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    when {
                        working -> "Working…"
                        hardOff -> "Re-enable root"
                        else -> "Re-enable modules"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error!!, color = Color(0xFFF87171), fontSize = 12.sp)
            }
        } else {
            Button(
                onClick = {
                    scope.launch { withContext(Dispatchers.IO) { SovereignSu.execShell("reboot") } }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.reboot_now), fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}
