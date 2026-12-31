package com.sovereign.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SuAccess — "auto-grant by notification" for the bundled Magisk engine (Option A).
 *
 * The engine (v31.1) grants root only from a stored `Allow` policy and has no live
 * prompt, so an un-granted app is silently denied. This module closes that gap
 * without touching the engine:
 *
 *   1. enableWatch() turns on magiskd's notify callback for installed apps.
 *   2. When such an app asks for root, magiskd calls SovereignMagiskProvider,
 *      which routes here (onEngineCallback).
 *   3. We raise a high-priority notification "App X wants root — Grant?",
 *      and, when the phone is unlocked, the same question on screen
 *      (SuPromptOverlay).
 *   4. The Grant button (SuAccessReceiver) writes the Allow policy, so the app
 *      works on its NEXT launch. (It is not a blocking dialog — the engine does
 *      not support one — but most root apps re-check on resume.)
 */
object SuAccess {
    const val CHANNEL = "sovereign_su_request"
    const val ACTION_GRANT = "com.sovereign.app.SU_GRANT"
    /** Grant that expires after [HOUR_SEC]; plain ACTION_GRANT stays forever. */
    const val ACTION_GRANT_HOUR = "com.sovereign.app.SU_GRANT_HOUR"
    const val HOUR_SEC = 3600L
    const val ACTION_DENY = "com.sovereign.app.SU_DENY"
    const val EXTRA_UID = "su_uid"
    const val EXTRA_PKG = "su_pkg"

    @Volatile private var setupDone = false

    /** How long a waiting app is held while the user decides (the engine waits a bit longer). */
    const val REQUEST_WAIT_SEC = 55L

    /** Requests the engine is holding open, by uid: answered by grant()/deny(). */
    private val waiting = java.util.concurrent.ConcurrentHashMap<Int, java.util.concurrent.CountDownLatch>()

    /** Let a waiting app go with whatever is stored now (used when the prompt is closed unanswered). */
    fun release(uid: Int) {
        waiting.remove(uid)?.countDown()
    }

    /** True while the engine is holding [uid]'s su call open for an answer. */
    fun isWaiting(uid: Int): Boolean = waiting.containsKey(uid)

    /** magiskd may encode an int extra as Int, Long, or (pre-SDK-30) String. */
    private fun Bundle.intOf(key: String, def: Int): Int = when (val v = get(key)) {
        is Int -> v
        is Long -> v.toInt()
        is String -> v.toIntOrNull() ?: def
        else -> def
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.su_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = context.getString(R.string.su_channel_desc) }
            )
        }
    }

    /**
     * Arm the watcher: create the channel and, on the Magisk backend, seed the
     * notify-watch over installed apps so the engine calls us when any of them
     * asks for root. Called at app launch (MainActivity) and at boot
     * (SuAccessReceiver) — the user never has to open a particular screen.
     * Guarded to once per process; the root work runs off the main thread.
     */
    fun ensureSetup(context: Context) {
        if (setupDone) return
        setupDone = true
        val app = context.applicationContext
        ensureChannel(app)
        CoroutineScope(Dispatchers.IO).launch {
            seedWatch(app)
            AppFirewall.refreshIfStale()
            AppParts.reapply(app)
            BootDefaults.refresh(app)
            Buttons.refresh(app)
        }
    }

    /**
     * Enable the notify-watch over every installed user app, but only when the
     * Magisk engine is the active backend (no-op otherwise). Suspends until done
     * so a boot receiver can keep its process alive via goAsync.
     */
    suspend fun seedWatch(context: Context): Boolean {
        val app = context.applicationContext
        // Lets the kernel lane (KernelRoot, used by ForeignRoot) find the app.
        KernelRoot.register(app)
        val backend = GrantSource.backend()
        // Kernel-patch method: KernelPatch forgets its su path and allowlist at every
        // reboot, so put them back (there is no notify-watch on that engine).
        if (backend == GrantSource.Backend.KERNEL) return KernelRoot.reapply(app)
        return if (backend == GrantSource.Backend.MAGISK) {
            // First make sure the engine's /data/adb/magisk environment exists:
            // without it magiskd aborts post-fs-data and never puts `su` on PATH,
            // so no other app could find root no matter what we grant.
            MagiskEnv.ensure(app)
            // Lets the root prompt appear on screen, not only as a notification.
            SuPromptOverlay.ensureAllowed(app)
            MagiskGrants.enableWatch(userAppUids(app))
        } else {
            false
        }
    }

    private fun userAppUids(context: Context): List<Int> {
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
                .asSequence()
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                .filter { it.packageName != "com.sovereign.app" }
                .map { it.uid }
                .distinct()
                .toList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Entry point from SovereignMagiskProvider for a magiskd notify/log callback. */
    fun onEngineCallback(context: Context, data: Bundle) {
        val fromUid = data.intOf("from.uid", -1)
        if (fromUid < 0) return
        // We never prompt for ourselves (the engine auto-allows the manager).
        if (fromUid == Process.myUid()) return
        // Only act on a denied / undecided request. An already-granted app
        // (policy >= ALLOW) needs nothing from us.
        val policy = data.intOf("policy", MagiskGrants.ALLOW)
        if (policy >= MagiskGrants.ALLOW) return
        val app = context.applicationContext
        postPrompt(app, fromUid)
        // And on screen when the phone is in use (the notification stays as backup).
        SuPromptOverlay.show(app, fromUid, labelAndPkg(app, fromUid).first, data.getString("command") ?: "")
    }

    /**
     * The engine is holding [data]'s app until we answer (method "request").
     * Show the prompt, wait for the user, and return the policy now stored
     * (ALLOW, or DENY when they said no, ignored it, or the phone was locked
     * and nobody answered in time). Runs on a binder thread, never the main one.
     */
    fun onEngineRequest(context: Context, data: Bundle): Int {
        val uid = data.intOf("from.uid", -1)
        if (uid < 0 || uid == Process.myUid()) return MagiskGrants.DENY
        val app = context.applicationContext
        // Just closed unanswered: say no now rather than hold the app for a minute.
        if (SuPromptOverlay.isSnoozed(uid)) return MagiskGrants.DENY
        // Several su calls from one app share one prompt and one answer.
        val latch = waiting.computeIfAbsent(uid) { java.util.concurrent.CountDownLatch(1) }
        postPrompt(app, uid)
        SuPromptOverlay.show(app, uid, labelAndPkg(app, uid).first, data.getString("command") ?: "", waiting = true)
        latch.await(REQUEST_WAIT_SEC, java.util.concurrent.TimeUnit.SECONDS)
        waiting.remove(uid, latch)
        return runCatching {
            kotlinx.coroutines.runBlocking { MagiskGrants.allPolicies()[uid] }
        }.getOrNull() ?: MagiskGrants.DENY
    }

    private fun labelAndPkg(context: Context, uid: Int): Pair<String, String> {
        val pm = context.packageManager
        val pkg = try { pm.getPackagesForUid(uid)?.firstOrNull() } catch (e: Exception) { null }
            ?: return context.getString(R.string.su_uid_fallback, uid) to ""
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        return label to pkg
    }

    private fun postPrompt(context: Context, uid: Int) {
        ensureChannel(context)
        val nmc = NotificationManagerCompat.from(context)
        if (!nmc.areNotificationsEnabled()) return
        val (label, pkg) = labelAndPkg(context, uid)

        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun pending(act: String): PendingIntent {
            val i = Intent(context, SuAccessReceiver::class.java).apply {
                action = act
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_PKG, pkg)
            }
            return PendingIntent.getBroadcast(context, act.hashCode() * 31 + uid, i, piFlags)
        }

        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(context.getString(R.string.su_prompt_title))
            .setContentText(context.getString(R.string.su_prompt_text, label))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.su_grant), pending(ACTION_GRANT))
            .addAction(0, context.getString(R.string.su_grant_hour), pending(ACTION_GRANT_HOUR))
            .addAction(0, context.getString(R.string.su_deny), pending(ACTION_DENY))
            .build()
        try {
            nmc.notify(uid, n)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted; nothing more we can do here.
        }
    }

    /** [untilSec]: expiry in epoch seconds, 0 = forever (the default). */
    suspend fun grant(context: Context, uid: Int, untilSec: Long = 0L): Boolean = withContext(Dispatchers.IO) {
        val ok = MagiskGrants.setPolicy(uid, MagiskGrants.ALLOW, untilSec)
        NotificationManagerCompat.from(context).cancel(uid)
        // A waiting app carries on by itself, so no "reopen it" toast then.
        val wasWaiting = isWaiting(uid)
        release(uid)
        if (ok && !wasWaiting) {
            val (label, _) = labelAndPkg(context, uid)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(R.string.su_granted_toast, label),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        ok
    }

    suspend fun deny(context: Context, uid: Int): Boolean = withContext(Dispatchers.IO) {
        // Deny and stop the engine nagging us about this app (flags off).
        val ok = MagiskGrants.setPolicyFull(uid, MagiskGrants.DENY, logging = false, notification = false)
        NotificationManagerCompat.from(context).cancel(uid)
        release(uid)
        ok
    }

    /** Seed watch for a single newly-installed app (from SuAccessReceiver). */
    suspend fun watchUid(uid: Int): Boolean = MagiskGrants.enableWatch(listOf(uid))
}
