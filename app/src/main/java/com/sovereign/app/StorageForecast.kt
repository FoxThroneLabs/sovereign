package com.sovereign.app

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Storage Forecast: turns the Storage Breakdown from a photo into a
 * warning. Sovereign records one free-space snapshot per day (a daily
 * worker, plus a snapshot whenever the app starts and one on demand
 * from the card) and projects the recent trend forward.
 *
 * Honesty rules: a projection needs at least two samples spanning at
 * least 20 hours, and it is always labelled as a pace, never a promise.
 * With less history the card says so and shows what it has.
 */
object StorageForecast {

    private const val PREFS = "sovereign_prefs"
    private const val KEY = "storage_forecast_history"
    private const val WORK_NAME = "storage_forecast_daily"
    private const val MAX_SAMPLES = 45

    data class Projection(val text: String, val good: Boolean)

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<StorageForecastWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun freeBytesNow(): Long {
        return try {
            StatFs(Environment.getDataDirectory().path).availableBytes
        } catch (e: Exception) {
            -1L
        }
    }

    /** History as (epochMs, freeBytes), oldest first. */
    fun readHistory(context: Context): List<Pair<Long, Long>> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { part ->
            val bits = part.split(":")
            if (bits.size != 2) null
            else {
                val ms = bits[0].toLongOrNull()
                val free = bits[1].toLongOrNull()
                if (ms != null && free != null) ms to free else null
            }
        }.sortedBy { it.first }
    }

    /** Records today's free space, replacing any earlier sample from today. */
    fun recordSnapshot(context: Context) {
        val free = freeBytesNow()
        if (free < 0) return
        val now = System.currentTimeMillis()
        val today = LocalDate.now().toString()
        val kept = readHistory(context).filter { (ms, _) ->
            LocalDate.ofEpochDay(ms / 86_400_000L).toString() != today
        }
        val next = (kept + (now to free)).takeLast(MAX_SAMPLES)
        val encoded = next.joinToString(";") { (ms, f) -> "$ms:$f" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, encoded)
            .apply()
    }

    fun projection(history: List<Pair<Long, Long>>): Projection {
        if (history.isEmpty()) {
            return Projection(
                "No snapshots yet. Sovereign records your free space once a day; the first projection needs two days of samples.",
                true
            )
        }
        if (history.size < 2) {
            return Projection(
                "One snapshot recorded. The first projection lands after tomorrow's sample.",
                true
            )
        }
        val first = history.first()
        val last = history.last()
        val spanMs = last.first - first.first
        if (spanMs < 20L * 60 * 60 * 1000) {
            return Projection(
                "Samples are less than a day apart so far. Check back tomorrow for the first real pace.",
                true
            )
        }
        val days = spanMs / 86_400_000.0
        val usedPerDay = (first.second - last.second) / days // bytes of free space lost per day
        if (usedPerDay <= 0) {
            return Projection(
                "Free space is holding steady or growing over the last " +
                    String.format("%.0f", days) + " days. No fill-up in sight.",
                true
            )
        }
        val gbPerDay = usedPerDay / 1_000_000_000.0
        val daysLeft = last.second / usedPerDay
        val dateMs = last.first + (daysLeft * 86_400_000.0).toLong()
        val dateText = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)
            .format(java.util.Date(dateMs))
        val pace = if (gbPerDay >= 0.1) {
            String.format(java.util.Locale.US, "%.1f", gbPerDay)
        } else {
            String.format(java.util.Locale.US, "%.2f", gbPerDay)
        }
        return Projection(
            "At the recent pace (about " + pace + " GB a day), free space runs out in about " +
                String.format("%.0f", daysLeft) + " days, around " + dateText +
                ". A pace is not a promise - one big download changes it.",
            daysLeft > 30
        )
    }
}

class StorageForecastWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        StorageForecast.recordSnapshot(applicationContext)
        return Result.success()
    }
}
