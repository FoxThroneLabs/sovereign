package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Charge Alarm: Sovereign watches while the phone charges and sounds off
 * when the battery reaches the target the user picked, so a phone charging
 * in another room can call its owner back. A small foreground service holds
 * a battery-change listener ONLY while the alarm is enabled; it latches
 * after firing and re-arms when the phone is unplugged and plugged again.
 * No root needed - this is stock Android battery broadcasts, read honestly.
 */
object ChargeAlarm {
    private const val PREFS = "sovereign_prefs"
    const val KEY_ENABLED = "charge_alarm_enabled"
    const val KEY_TARGET = "charge_alarm_target"
    const val KEY_SOUND = "charge_alarm_sound"
    const val KEY_LAST_FIRED = "charge_alarm_last_fired"

    private const val WATCH_CHANNEL = "charge_alarm_watch"
    private const val ALERT_CHANNEL = "charge_alarm_alert"
    private const val WATCH_ID = 7401
    private const val ALERT_ID = 7402

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun target(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_TARGET, 100)

    fun soundOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SOUND, true)

    fun lastFired(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_FIRED, "") ?: ""

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(WATCH_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(WATCH_CHANNEL, tr(R.string.auto_charge_alarm_watcher), NotificationManager.IMPORTANCE_LOW).apply {
                    description = tr(R.string.ca_shown_while_charge_alarm_is_watching)
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(ALERT_CHANNEL) == null) {
            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            nm.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL, tr(R.string.charge_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = tr(R.string.ca_sounds_when_your_battery_reaches_the)
                    setSound(alarmSound, null)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                }
            )
        }
    }

    fun startWatcher(context: Context) {
        ensureChannels(context)
        try {
            ContextCompat.startForegroundService(context, Intent(context, ChargeAlarmService::class.java))
        } catch (e: Exception) {
            // Android can refuse a background foreground-service start. The
            // card re-arms the watcher whenever Sovereign is opened, and the
            // state shown there never claims a watcher that is not running.
        }
    }

    fun stopWatcher(context: Context) {
        try {
            context.stopService(Intent(context, ChargeAlarmService::class.java))
        } catch (e: Exception) { }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.cancel(WATCH_ID)
    }

    fun watcherNotification(context: Context, level: Int?, target: Int): android.app.Notification {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = launch?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val text = if (level != null) tr(R.string.auto_watching_now_alarm_at, level, target) else tr(R.string.ca_watching_alarm_at, target)
        return NotificationCompat.Builder(context, WATCH_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle(tr(R.string.ca_charge_alarm_is_watching))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    fun fireAlarm(context: Context, level: Int, target: Int) {
        ensureChannels(context)
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = launch?.let {
            PendingIntent.getActivity(context, 1, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val builder = NotificationCompat.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle(tr(R.string.ca_charge_target_reached))
            .setContentText(tr(R.string.ca_battery_is_at_your_target_was, level, target))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pending)
        if (!soundOn(context)) {
            builder.setSilent(true)
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(ALERT_ID, builder.build())
        val stamp = localDateFormat("MMMdjmm").format(java.util.Date())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAST_FIRED, stamp).apply()
    }

    fun batterySnapshot(context: Context): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }
}

class ChargeAlarmService : Service() {
    private var firedLatch = false
    private var receiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ChargeAlarm.ensureChannels(this)
        val target = ChargeAlarm.target(this)
        val (level, _) = ChargeAlarm.batterySnapshot(this)
        startWatcherForeground(level.takeIf { it >= 0 }, target)
        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                val pct = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                if (plugged == 0) {
                    firedLatch = false
                    return
                }
                val tgt = ChargeAlarm.target(ctx)
                startWatcherForeground(pct.takeIf { it >= 0 }, tgt)
                if (charging && pct >= tgt && !firedLatch) {
                    firedLatch = true
                    ChargeAlarm.fireAlarm(ctx, pct, tgt)
                }
            }
        }
        registerReceiver(br, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        receiver = br
    }

    private fun startWatcherForeground(level: Int?, target: Int) {
        val notification = ChargeAlarm.watcherNotification(this, level, target)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(7401, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(7401, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        receiver?.let { try { unregisterReceiver(it) } catch (e: Exception) { } }
        receiver = null
        super.onDestroy()
    }
}

/**
 * The charger was plugged in or out. Android doesn't deliver its own broadcast for that
 * to an app that isn't running ("Background execution not allowed"), so it comes from
 * Sovereign's System UI module, through [PlugReceiver].
 */
private fun onPlug(context: Context, plugged: Boolean) {
    if (plugged) ChargeAnim.maybeShow(context)
    if (ChargeAlarm.isEnabled(context)) {
        if (plugged) ChargeAlarm.startWatcher(context) else ChargeAlarm.stopWatcher(context)
    }
}

/** Only System UI can reach this one (see the permission in the manifest). */
class PlugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.sovereign.app.PLUGGED" -> onPlug(context, true)
            "com.sovereign.app.UNPLUGGED" -> onPlug(context, false)
        }
    }
}

class ChargeAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> onPlug(context, true)
            Intent.ACTION_POWER_DISCONNECTED -> onPlug(context, false)
            Intent.ACTION_BOOT_COMPLETED ->
                if (ChargeAlarm.isEnabled(context)) ChargeAlarm.startWatcher(context)
        }
    }
}

/** Says what is still missing before Sovereign can notice the charger; nothing when all is set. */
@Composable
fun PlugTriggerNote() {
    val context = LocalContext.current
    var status by remember { mutableStateOf<PowerMenuIntegration.Status?>(null) }
    LaunchedEffect(Unit) {
        status = withContext(Dispatchers.IO) { PowerMenuIntegration.detect(context) }
    }
    val text = status?.let { plugNote(it) } ?: return
    Spacer(modifier = Modifier.height(8.dp))
    Text(stringResource(text), color = Color(0xFFF59E0B), fontSize = 12.sp)
}

internal fun plugNote(s: PowerMenuIntegration.Status): Int? = when {
    !s.rooted -> R.string.auto_plug_needs_root
    !s.installed || s.installedVersion!! < PowerMenuIntegration.PLUG_VERSION -> R.string.auto_plug_needs_module
    s.waitingForRestart -> R.string.auto_plug_needs_restart
    s.tripped || !s.zygiskOn -> R.string.auto_plug_module_off
    else -> null
}

@Composable
fun ChargeAlarmCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(ChargeAlarm.KEY_ENABLED, false)) }
    var target by remember { mutableStateOf(prefs.getInt(ChargeAlarm.KEY_TARGET, 100)) }
    var sound by remember { mutableStateOf(prefs.getBoolean(ChargeAlarm.KEY_SOUND, true)) }
    var lastFired by remember { mutableStateOf(ChargeAlarm.lastFired(context)) }
    var snapshot by remember { mutableStateOf(ChargeAlarm.batterySnapshot(context)) }

    LaunchedEffect(enabled) {
        if (enabled) ChargeAlarm.startWatcher(context)
        snapshot = ChargeAlarm.batterySnapshot(context)
        lastFired = ChargeAlarm.lastFired(context)
    }

    InfoCard(stringResource(R.string.lbl_charge_alarm)) {
        Text(
            stringResource(R.string.sovereign_watches_while_your_phone_charges_and_s),
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        StatusRow(stringResource(R.string.lbl_battery_now), if (snapshot.first >= 0) "${snapshot.first}%${if (snapshot.second) stringResource(R.string.sv_suffix_charging) else ""}" else "Unknown", snapshot.first >= 0)
        StatusRow(stringResource(R.string.lbl_watcher), if (enabled) "On" else "Off", enabled)
        if (lastFired.isNotBlank()) {
            StatusRow(stringResource(R.string.lbl_last_alarm), lastFired, true)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.alarm_at), color = Color.Gray, fontSize = 14.sp)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf(80, 90, 100).forEach { pct ->
                Button(
                    onClick = {
                        target = pct
                        prefs.edit().putInt(ChargeAlarm.KEY_TARGET, pct).apply()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (target == pct) sovereignAccent else Color(0xFF2A2A35),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text("$pct%") }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sound), color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = sound,
                onCheckedChange = { on ->
                    sound = on
                    prefs.edit().putBoolean(ChargeAlarm.KEY_SOUND, on).apply()
                }
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.charge_alarm), color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    enabled = on
                    prefs.edit().putBoolean(ChargeAlarm.KEY_ENABLED, on).apply()
                    if (on) {
                        SageAlerts.ensurePermission(context)
                        ChargeAlarm.startWatcher(context)
                    } else {
                        ChargeAlarm.stopWatcher(context)
                    }
                    snapshot = ChargeAlarm.batterySnapshot(context)
                }
            )
        }
        if (enabled) PlugTriggerNote()
    }
}
