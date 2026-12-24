package com.sovereign.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Sage Alerts: Sage taps the user on the shoulder instead of waiting to be
 * asked. A periodic worker checks a short list of things worth interrupting
 * for (battery low and unplugged, storage nearly full) and posts a Sage
 * notification, at most once per issue per day. Every alert is also written
 * into Sage's chat history, so opening the chat shows what Sage said.
 */
object SageAlerts {
    private const val CHANNEL_ID = "sage_alerts"
    private const val WORK_NAME = "sage_alerts_periodic"
    private const val PREFS = "sovereign_prefs"
    private const val ENABLED_KEY = "sage_alerts_enabled"
    private const val REQ_POST_NOTIFICATIONS = 7301

    private const val ID_BATTERY = 7301
    private const val ID_STORAGE = 7302
    private const val ID_TEST = 7303
    private const val ID_CRASH = 7304
    private const val ID_BATTERYFULL = 7305

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED_KEY, true)

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun ensurePermission(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            (context as? Activity)?.let {
                ActivityCompat.requestPermissions(
                    it,
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    REQ_POST_NOTIFICATIONS
                )
            }
        }
    }

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SageAlertsWorker>(2, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Sage Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                channel.description = tr(R.string.sa_sage_taps_your_shoulder_when_something)
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun postAlert(context: Context, id: Int, text: String) {
        if (!canPost(context)) return
        createChannel(context)
        val openApp = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            id,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(tr(R.string.sa_sage))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
        SageAI.noteProactive(context, text)
    }

    fun postTestAlert(context: Context) {
        postAlert(
            context,
            ID_TEST,
            "Sage Alerts are on. I'll tap your shoulder when something needs you. 🧙"
        )
    }

    private fun sentToday(context: Context, issue: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString("sage_alert_sent_" + issue, "") == LocalDate.now().toString()
    }

    private fun stampToday(context: Context, issue: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("sage_alert_sent_" + issue, LocalDate.now().toString())
            .apply()
    }

    fun runChecks(context: Context) {
        if (!isEnabled(context) || !canPost(context)) return

        val gatePrefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val predictionsOn = gatePrefs.getBoolean("sage_predictions", true)
        val diagnoseOn = gatePrefs.getBoolean("sage_auto_diagnose", true)

        // Battery: low and not charging. (Predictions gate)
        if (predictionsOn) try {
            val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (batteryIntent != null) {
                val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                if (level >= 0 && scale > 0) {
                    val pct = level * 100 / scale
                    if (!charging && pct <= 25 && !sentToday(context, "battery")) {
                        postAlert(context, ID_BATTERY, "Battery at " + pct + "% and not charging — plug in when you can.")
                        stampToday(context, "battery")
                    }
                    // Battery Coach: the other end of the charge window. Sitting
                    // at 100% plugged in wears the battery; nudge at 85%+ (once a day).
                    if (charging && pct >= 85 && !sentToday(context, "batteryfull")) {
                        postAlert(context, ID_BATTERYFULL, "Battery at " + pct + "% and still plugged in — the gentle zone for this battery is roughly 20-85%, so unplug when you can.")
                        stampToday(context, "batteryfull")
                    }
                }
            }
        } catch (e: Exception) {
            // A failed check stays silent; the next run tries again.
        }

        // Crashes: a real crash report is sitting in the queue unsent. (Auto-Diagnose gate)
        if (diagnoseOn) try {
            val queued = CrashReporter.getQueuedReports(context)
            val hasRealCrash = queued.any { file ->
                try {
                    org.json.JSONObject(file.readText()).optString("type") == "crash"
                } catch (e: Exception) {
                    false
                }
            }
            if (hasRealCrash && !sentToday(context, "crash")) {
                postAlert(
                    context,
                    ID_CRASH,
                    "Sovereign crashed — a report is waiting. Open Sovereign to review and send it."
                )
                stampToday(context, "crash")
            }
        } catch (e: Exception) {
            // Same: silent, retry next run.
        }

        // Storage: internal space nearly gone. (Predictions gate)
        if (predictionsOn) try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = stat.availableBytes / 1_000_000_000.0
            if (freeGb < 2.0 && !sentToday(context, "storage")) {
                val freeText = String.format("%.1f", freeGb)
                postAlert(context, ID_STORAGE, "Storage is low: " + freeText + " GB left on this phone.")
                stampToday(context, "storage")
            }
        } catch (e: Exception) {
            // Same: silent, retry next run.
        }
    }
}

class SageAlertsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        SageAlerts.runChecks(applicationContext)
        return Result.success()
    }
}
