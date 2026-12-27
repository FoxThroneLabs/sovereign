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

    /** Which guard latched: Sovereign's daemon, Magisk's own safe mode, or
     *  Sovereign's boot-script guard (KernelSU / APatch). See EngineBootGuard. */
    enum class Source { DAEMON, MAGISK, SCRIPT }

    /** A latched guard. [mode] is "degraded" (modules off) or "rescue-only" (root off, daemon only). */
    data class Latch(val mode: String, val source: Source)

    /** The latched guard right now, or null when nothing is latched. Blocking-safe on IO. */
    suspend fun currentLatch(context: Context, atBoot: Boolean = false): Latch? {
        when (val m = queryMode()) {
            "degraded", "rescue-only" -> return Latch(m, Source.DAEMON)
            null -> {}               // no daemon: ask the engine guard
            else -> return null      // daemon answers "full"
        }
        val st = EngineBootGuard.refresh(context, atBoot)
        if (!st.tripped) return null
        return Latch("degraded", if (st.engine == EngineBootGuard.Engine.MAGISK) Source.MAGISK else Source.SCRIPT)
    }

    /** Turn back on what the latched guard turned off. True on success. */
    suspend fun recover(context: Context, latch: Latch): Boolean = when (latch.source) {
        Source.DAEMON -> withContext(Dispatchers.IO) { clearRescue() }?.startsWith("ok") == true
        else -> EngineBootGuard.reEnable(context)
    }

    /** At boot: check every guard and, if one is latched, post the matching notification. */
    fun maybeNotify(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        val latch = kotlinx.coroutines.runBlocking { currentLatch(context, atBoot = true) }
        when {
            latch == null -> nm.cancel(NOTIF_ID)
            latch.mode == "rescue-only" -> post(
                context, nm,
                tr(R.string.bg_sovereign_temporarily_unrooted),
                tr(R.string.bg_your_phone_failed_to_boot_3_2)
            )
            latch.source == Source.MAGISK -> post(
                context, nm,
                tr(if (EngineBootGuard.safeModeWasChosen(context)) R.string.safe_mode_over_title else R.string.bg_magisk_safe_mode_title),
                tr(if (EngineBootGuard.safeModeWasChosen(context)) R.string.safe_mode_over_body else R.string.bg_magisk_safe_mode_body)
            )
            else -> post(
                context, nm,
                tr(R.string.bg_sovereign_modules_disabled),
                tr(R.string.bg_your_phone_failed_to_boot_3)
            )
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, tr(R.string.bg_bootloop_recovery), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = tr(R.string.bg_tells_you_when_sovereign_turned_off)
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
                kotlinx.coroutines.runBlocking { SafeMode.putAirplaneModeBack(appContext) }
                AutoUnroot.notifyIfUnrooted(appContext)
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
    var latch by remember { mutableStateOf<BootloopGuard.Latch?>(null) }
    var working by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        latch = withContext(Dispatchers.IO) { BootloopGuard.currentLatch(context) }
    }

    // Only surface when latched; stay invisible in normal operation.
    val l = latch ?: return
    val hardOff = l.mode == "rescue-only"
    InfoCard(if (hardOff) tr(R.string.bg_recover_root) else tr(R.string.bg_modules_disabled)) {
        Text(
            when {
                done && l.source != BootloopGuard.Source.DAEMON -> tr(R.string.bg_modules_back_after_reboot)
                done -> tr(R.string.bg_root_and_your_modules_are_back)
                hardOff -> tr(R.string.bg_your_phone_failed_to_boot_repeatedly_2)
                l.source == BootloopGuard.Source.MAGISK ->
                    tr(if (EngineBootGuard.safeModeWasChosen(context)) R.string.safe_mode_over_card else R.string.bg_magisk_safe_mode_card)
                else -> tr(R.string.bg_your_phone_failed_to_boot_repeatedly)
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
                        val ok = BootloopGuard.recover(context, l)
                        working = false
                        if (ok) {
                            BootloopGuard.cancel(context)
                            done = true
                        } else {
                            error = if (l.source == BootloopGuard.Source.DAEMON)
                                tr(R.string.bg_couldn_t_reach_the_sovereign_daemon)
                            else tr(R.string.bg_couldnt_reenable_no_root)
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
                        working -> tr(R.string.bg2_working)
                        hardOff -> tr(R.string.bg_re_enable_root)
                        else -> tr(R.string.bg_re_enable_modules)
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
                    scope.launch { withContext(Dispatchers.IO) { RootShell.execute("reboot") } }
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

/**
 * Rescue Mode rows on the Tools screen: which Bootloop Guard protects this phone
 * (Sovereign's daemon, Magisk's own, Sovereign's boot script, or none needed),
 * and a one-paragraph explanation of what it does.
 */
@Composable
fun BootGuardStatus() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var engine by remember { mutableStateOf<EngineBootGuard.Engine?>(null) }
    LaunchedEffect(Unit) { engine = EngineBootGuard.engine(context) }

    val e = engine
    val (guard, guardOn) = when (e) {
        null -> "\u2026" to false
        EngineBootGuard.Engine.DAEMON -> tr(R.string.bg_guard_on_daemon) to true
        EngineBootGuard.Engine.MAGISK -> tr(R.string.bg_guard_on_script) to true
        EngineBootGuard.Engine.KERNELSU, EngineBootGuard.Engine.APATCH -> tr(R.string.bg_guard_on_script) to true
        EngineBootGuard.Engine.KERNEL_PATCH -> tr(R.string.bg_guard_not_needed) to true
        EngineBootGuard.Engine.NONE -> tr(R.string.sv_not_active) to false
    }
    StatusRow(stringResource(R.string.lbl_bootloop_guard), guard, guardOn)
    val daemon = e == EngineBootGuard.Engine.DAEMON
    if (e == EngineBootGuard.Engine.MAGISK) {
        AutoUnrootRow()
    } else {
        StatusRow(
            stringResource(R.string.lbl_auto_unroot_on_error),
            if (daemon) tr(R.string.bg_guard_on_daemon) else tr(R.string.sv_not_active),
            daemon
        )
    }
    Spacer(modifier = Modifier.height(4.dp))
    val explain = when (e) {
        null -> ""
        EngineBootGuard.Engine.DAEMON -> tr(R.string.bg_explain_daemon)
        EngineBootGuard.Engine.MAGISK ->
            tr(R.string.bg_explain_script, EngineBootGuard.SCRIPT_FAILED_BOOTS) + " " +
                tr(R.string.bg_explain_autounroot, EngineBootGuard.UNROOT_FAILED_BOOTS - EngineBootGuard.SCRIPT_FAILED_BOOTS)
        EngineBootGuard.Engine.KERNELSU, EngineBootGuard.Engine.APATCH ->
            tr(R.string.bg_explain_script, EngineBootGuard.SCRIPT_FAILED_BOOTS)
        EngineBootGuard.Engine.KERNEL_PATCH -> tr(R.string.bg_explain_kernel)
        EngineBootGuard.Engine.NONE -> tr(R.string.bg_explain_none)
    }
    if (explain.isNotEmpty()) Text(explain, color = Color(0xFF9CA3AF), fontSize = 12.sp)
}

/**
 * Auto-Unroot switch (Magisk engine): on by default. Turning it on prepares the
 * stock image for the running slot (AutoUnroot.arm); off removes it.
 */
@Composable
private fun AutoUnrootRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(AutoUnroot.isEnabled(context)) }
    var armed by remember { mutableStateOf<AutoUnroot.Armed?>(null) }
    LaunchedEffect(on) {
        armed = null
        armed = if (on) AutoUnroot.arm(context) else AutoUnroot.Armed.OFF
    }
    val (text, good) = when (armed) {
        null -> tr(R.string.bg_autounroot_preparing) to true
        AutoUnroot.Armed.ON -> tr(R.string.bg_autounroot_on, EngineBootGuard.UNROOT_FAILED_BOOTS) to true
        AutoUnroot.Armed.OFF -> tr(R.string.bg_autounroot_off) to false
        AutoUnroot.Armed.UNAVAILABLE -> tr(R.string.bg_autounroot_unavailable) to false
    }
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.lbl_auto_unroot_on_error), color = Color.Gray, fontSize = 14.sp)
            Text(
                text,
                color = if (good) Color(0xFF4ADE80) else Color(0xFFF87171),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        androidx.compose.material3.Switch(
            checked = on,
            enabled = armed != null,
            onCheckedChange = { v ->
                scope.launch {
                    AutoUnroot.setEnabled(context, v)
                    on = v
                }
            }
        )
    }
}
