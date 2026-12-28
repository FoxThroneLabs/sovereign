package com.sovereign.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import java.util.Locale

/**
 * L10n — the app's localized-string source for code that has no Context or
 * Composable scope at hand (helpers, coroutines, results, toasts built off-screen).
 *
 * MainActivity hands over its LocaleHelper-wrapped context on every creation, so
 * text follows the in-app language choice; a language change recreates the
 * activity, which refreshes it. Process start (SovereignMagiskProvider.onCreate,
 * before any other component) installs the application context as a fallback so
 * receivers and background work can resolve strings too.
 */
object L10n {
    @Volatile private var ctx: Context? = null

    /** A locale-wrapped context (MainActivity.attachBaseContext). */
    fun set(context: Context) { ctx = context }

    /** Fallback at process start; never replaces an activity-provided context. */
    fun init(context: Context) {
        if (ctx != null) return
        val app = context.applicationContext ?: context
        ctx = try { AutoTranslate.wrap(LocaleHelper.wrap(app)) } catch (e: Exception) { app }
    }

    fun context(): Context? = ctx

    /** Only for unit tests, which run without Android: gives the raw text of an id. Always null in the app. */
    @VisibleForTesting
    @Volatile internal var testTexts: ((Int) -> String)? = null
}

/** Localized string from anywhere. Same contract as Context.getString. */
fun tr(@StringRes id: Int, vararg args: Any?): String {
    val c = L10n.context()
    if (c == null) {
        val text = L10n.testTexts?.invoke(id) ?: return ""
        return if (args.isEmpty()) text else String.format(Locale.US, text, *args)
    }
    return if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
}

/**
 * Display form of an engine result. Several helpers return "Error: …" and callers
 * branch on that English prefix, so it stays as a machine token in the value; only
 * the words shown to the user are localized here.
 */
fun uiResult(s: String): String =
    if (s.startsWith("Error: ")) tr(R.string.ui_error_prefixed, s.removePrefix("Error: ")) else s

/**
 * A date formatter in the current app language, in that language's own field order.
 * [skeleton] lists the fields wanted (e.g. "yMMMd", "MMMdjmm", "jmm"); Android picks
 * the right order, separators and 12/24-hour style for the locale.
 */
fun localDateFormat(skeleton: String): java.text.SimpleDateFormat {
    val loc = java.util.Locale.getDefault()
    return java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, skeleton), loc)
}
