package com.sovereign.app

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The on-screen root prompt for the Magisk engine: Allow / 1 hour / Deny,
 * shown over whatever app asked.
 *
 * The engine itself refuses an app that has no stored Allow and then tells us
 * (SovereignMagiskProvider → SuAccess). A notification alone is easy to miss,
 * so when the phone is unlocked and in use we also put this dialog on screen.
 * It is an overlay window rather than an activity: Android 15+ stops apps from
 * opening their own screens from the background, but an app allowed to
 * "display over other apps" may still show an overlay. On a rooted phone
 * Sovereign switches that allowance on for itself (see [ensureAllowed]).
 *
 * The notification stays as the fallback (locked phone, screen off, or the
 * allowance missing) and is cleared once the dialog is answered.
 */
object SuPromptOverlay {
    /** Ask again for the same app no sooner than this after "Not now". */
    private const val SNOOZE_MS = 30_000L
    /** Close an unanswered dialog after this; the notification remains. */
    private const val TIMEOUT_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val showing = HashSet<Int>()
    private val snoozedUntil = HashMap<Int, Long>()

    /** True for a short while after the user closed the prompt for [uid] unanswered. */
    fun isSnoozed(uid: Int): Boolean = synchronized(snoozedUntil) {
        (snoozedUntil[uid] ?: 0L) > System.currentTimeMillis()
    }

    /** True when the overlay can appear (allowance on, screen on, phone unlocked). */
    fun canShow(context: Context): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return false
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return !km.isKeyguardLocked
    }

    /**
     * Turn on "display over other apps" for Sovereign with root (an app-op the
     * user can still turn off in Settings). Called when the watcher is armed.
     */
    suspend fun ensureAllowed(context: Context) {
        if (Settings.canDrawOverlays(context)) return
        ForeignRoot.execute("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
    }

    /** Show the prompt for [uid] unless one is up already or it was just dismissed. */
    fun show(context: Context, uid: Int, label: String, command: String, waiting: Boolean = false) {
        val app = context.applicationContext
        main.post {
            if (uid in showing) return@post
            if (isSnoozed(uid)) return@post
            if (!canShow(app)) return@post
            try {
                build(app, uid, label, command, waiting)
            } catch (e: Exception) {
                // WindowManager refused the overlay: the notification still stands.
                showing.remove(uid)
            }
        }
    }

    private fun build(app: Context, uid: Int, label: String, command: String, waiting: Boolean) {
        val themed = ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        val scope = CoroutineScope(Dispatchers.Main)
        var answered = false
        val message = buildString {
            append(app.getString(R.string.su_prompt_text, label))
            if (command.isNotBlank()) {
                append("\n\n")
                append(app.getString(R.string.su_popup_command, command.take(160)))
            }
            // When the engine holds the app until we answer, it simply carries on.
            if (!waiting) {
                append("\n\n")
                append(app.getString(R.string.su_popup_retry))
            }
        }
        val icon = try {
            app.packageManager.getPackagesForUid(uid)?.firstOrNull()
                ?.let { app.packageManager.getApplicationIcon(it) }
        } catch (e: Exception) { null }

        val dialog = AlertDialog.Builder(themed)
            .setTitle(app.getString(R.string.su_prompt_title))
            .setMessage(message)
            .setPositiveButton(app.getString(R.string.su_grant)) { _, _ ->
                answered = true
                scope.launch { SuAccess.grant(app, uid) }
            }
            .setNeutralButton(app.getString(R.string.su_grant_hour)) { _, _ ->
                answered = true
                val until = System.currentTimeMillis() / 1000L + SuAccess.HOUR_SEC
                scope.launch { SuAccess.grant(app, uid, until) }
            }
            .setNegativeButton(app.getString(R.string.su_deny)) { _, _ ->
                answered = true
                scope.launch { SuAccess.deny(app, uid) }
            }
            .create()
        if (icon != null) dialog.setIcon(icon)
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            showing.remove(uid)
            // Closed without an answer (Back, or timed out): don't pop up again
            // straight away for the same app. The notification is still there.
            if (!answered) {
                synchronized(snoozedUntil) { snoozedUntil[uid] = System.currentTimeMillis() + SNOOZE_MS }
                SuAccess.release(uid)
            }
        }
        showing.add(uid)
        dialog.show()
        main.postDelayed({ if (dialog.isShowing) dialog.dismiss() }, TIMEOUT_MS)
    }
}
