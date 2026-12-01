package com.sovereign.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
            views.setTextViewText(R.id.widget_sub, "Tap to open your Vault")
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
            views.setTextViewText(R.id.widget_sub, "Ask Sage anything")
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
                BatteryManager.BATTERY_STATUS_CHARGING -> " - charging"
                BatteryManager.BATTERY_STATUS_FULL -> " - full"
                else -> ""
            }
            if (pct >= 0) "Battery: " + pct + "%" + suffix else "Battery: -"
        } catch (e: Exception) {
            "Battery: -"
        }
        val storageText = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = String.format(java.util.Locale.US, "%.1f", stat.availableBytes / 1000000000.0)
            "Storage: " + freeGb + " GB free"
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
