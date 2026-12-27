package com.sovereign.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.widget.RemoteViews
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Home-screen widgets (founder ask, Nov 30, 2026): a small family -
// Vault (straight into the Vault), Sage (straight into the Sage dialog),
// and Status (battery + storage at a glance). Taps raise a flag here;
// MainActivity captures the intent extra and SovereignApp acts on it.
object WidgetLaunch {
    var vaultRequested by mutableStateOf(false)
    var sageRequested by mutableStateOf(false)
}

private fun widgetPendingIntent(context: Context, target: String): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        putExtra("sovereign_widget_target", target)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return PendingIntent.getActivity(
        context,
        target.hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class VaultWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_shortcut)
            views.setImageViewResource(R.id.widget_icon, R.mipmap.ic_launcher)
            views.setTextViewText(R.id.widget_label, "Vault")
            views.setTextViewText(R.id.widget_sub, tr(R.string.wg_tap_to_open_your_vault))
            views.setOnClickPendingIntent(R.id.widget_root, widgetPendingIntent(context, "vault"))
            manager.updateAppWidget(id, views)
        }
    }
}

class SageWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_shortcut)
            views.setImageViewResource(R.id.widget_icon, R.mipmap.ic_launcher)
            views.setTextViewText(R.id.widget_label, "Sage")
            views.setTextViewText(R.id.widget_sub, tr(R.string.widget_sage_desc))
            views.setOnClickPendingIntent(R.id.widget_root, widgetPendingIntent(context, "sage"))
            manager.updateAppWidget(id, views)
        }
    }
}

class StatusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val batteryText = try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val suffix = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING -> (" " + tr(R.string.auto_charging))
                BatteryManager.BATTERY_STATUS_FULL -> (" " + tr(R.string.auto_full))
                else -> ""
            }
            if (pct >= 0) (tr(R.string.auto_battery) + " ") + pct + "%" + suffix else tr(R.string.auto_battery_2)
        } catch (e: Exception) {
            tr(R.string.auto_battery_2)
        }
        val storageText = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = String.format(java.util.Locale.US, "%.1f", stat.availableBytes / 1000000000.0)
            tr(R.string.auto_storage_gb_free, freeGb)
        } catch (e: Exception) {
            "Storage: -"
        }
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_status)
            views.setTextViewText(R.id.widget_status_battery, batteryText)
            views.setTextViewText(R.id.widget_status_storage, storageText)
            views.setOnClickPendingIntent(R.id.widget_root, widgetPendingIntent(context, "home"))
            manager.updateAppWidget(id, views)
        }
    }
}

// Quick Toggles widget (Dec 8, 2026 round): the Home grid's 15 toggles on
// the launcher, same 4-column layout and same on/off colors as the
// in-app QuickToggle. State lives in sovereign_prefs
// ("widget_toggle_<label>") because the in-app tiles keep only ephemeral
// compose state.
//
// Tap behavior, honestly split:
// - 12 toggles run the exact same command the in-app tile runs, through
//   the same RootShell lane (sovereignd, Foxlink fallback): Doze, Perf,
//   Night, Hide Root, Saver, Cooling, DND, Sync, Location, SELinux,
//   Charge, Data Saver.
// - 3 tiles open the app instead, because their in-app action needs the
//   app itself: AdBlock (module check + hosts download + reboot toasts),
//   Freeze (batch pm loop over the bloatware list), Spaces (turning one
//   on means picking a space in the Modules tab).
class QuickTogglesWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_TOGGLE) return
        val label = intent.getStringExtra(EXTRA_LABEL) ?: return
        if (label in OPEN_APP_TOGGLES) {
            val launch = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            try {
                context.startActivity(launch)
            } catch (e: Exception) {
                // Launcher hiccup; nothing else sensible to do from here.
            }
            return
        }
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val key = "widget_toggle_$label"
        val newState = !prefs.getBoolean(key, false)
        prefs.edit().putBoolean(key, newState).apply()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runWidgetToggle(context, label, newState)
            } catch (e: Exception) {
                // Lane failures come back as "Error: ..." strings; a throw
                // means the same thing. The tile still shows the requested
                // state — the in-app tile flips without checking too.
            } finally {
                refreshAll(context)
                pending.finish()
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            manager.updateAppWidget(id, buildViews(context))
        }
    }

    private fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, QuickTogglesWidgetProvider::class.java)
        )
        for (id in ids) {
            manager.updateAppWidget(id, buildViews(context))
        }
    }

    private fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_toggles)
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        WIDGET_TOGGLES.forEachIndexed { index, (icon, label) ->
            val tileId = resId(context, "tile_$index")
            val iconId = resId(context, "ticon_$index")
            val labelId = resId(context, "tlabel_$index")
            if (tileId == 0 || iconId == 0 || labelId == 0) return@forEachIndexed
            views.setTextViewText(iconId, icon)
            views.setTextViewText(labelId, label)
            val isOn = label !in OPEN_APP_TOGGLES && prefs.getBoolean("widget_toggle_$label", false)
            views.setInt(
                tileId,
                "setBackgroundResource",
                if (isOn) R.drawable.widget_tile_on else R.drawable.widget_tile_off
            )
            val tapIntent = Intent(context, QuickTogglesWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE
                putExtra(EXTRA_LABEL, label)
            }
            val pending = PendingIntent.getBroadcast(
                context,
                index,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(tileId, pending)
        }
        return views
    }

    private fun resId(context: Context, name: String): Int =
        context.resources.getIdentifier(name, "id", context.packageName)

    private suspend fun runWidgetToggle(context: Context, label: String, isOn: Boolean) {
        when (label) {
            "Doze" -> RootShell.execute(if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce")
            "Perf" -> RootShell.execute(
                if (isOn) "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo performance > \$p/scaling_governor; done"
                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
            )
            "Night" -> RootShell.execute(if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0")
            "Hide Root" -> RootShell.execute(
                if (isOn) "magisk --sqlite \"UPDATE settings SET value=1 WHERE key='denylist'\""
                else "magisk --sqlite \"UPDATE settings SET value=0 WHERE key='denylist'\""
            )
            "Saver" -> RootShell.execute(if (isOn) "settings put global low_power 1" else "settings put global low_power 0")
            "Cooling" -> RootShell.execute(
                if (isOn) "am kill-all; for p in /sys/devices/system/cpu/cpufreq/policy*; do echo powersave > \$p/scaling_governor; done"
                else "for p in /sys/devices/system/cpu/cpufreq/policy*; do echo sched_pixel > \$p/scaling_governor; done"
            )
            "DND" -> RootShell.execute(if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0")
            "Sync" -> RootShell.execute(if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0")
            "Location" -> RootShell.execute(if (isOn) "settings put secure location_mode 3" else "settings put secure location_mode 0")
            "SELinux" -> RootShell.execute(if (isOn) "setenforce 1" else "setenforce 0")
            "Charge" -> applyChargeLimitToggle(context, isOn)
            "Data Saver" -> RootShell.execute(if (isOn) "cmd netpolicy set restrict-background true" else "cmd netpolicy set restrict-background false")
        }
    }

    companion object {
        private const val ACTION_TOGGLE = "com.sovereign.app.widget.TOGGLE"
        private const val EXTRA_LABEL = "label"
        private val OPEN_APP_TOGGLES = setOf("AdBlock", "Freeze", "Spaces")
        private val WIDGET_TOGGLES = listOf(
            "💤" to "Doze", "🚫" to "AdBlock", "⚡" to "Perf", "🌙" to "Night",
            "👻" to "Hide Root", "❄️" to "Freeze", "🔋" to "Saver",
            "🌡️" to "Cooling", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
            "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Data Saver"
        )
    }
}
