package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Remembers where you left off: the open tab and how far each tab was scrolled,
 * across tab switches, screen restarts (e.g. a new display size) and app restarts.
 */
object TabMemory {
    private const val PREFS = "sovereign_tab_memory"
    private val states = HashMap<String, ScrollState>()

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [layout] keeps each tab bar's own place: the standard style has fewer tabs. */
    fun lastTab(c: Context, layout: String, count: Int): Int =
        prefs(c).getInt("tab_$layout", 0).takeIf { it in 0 until count } ?: 0
    fun saveTab(c: Context, layout: String, tab: Int) = prefs(c).edit().putInt("tab_$layout", tab).apply()

    internal fun savedScroll(c: Context, key: String) = prefs(c).getInt("scroll_$key", 0)
    internal fun saveScroll(c: Context, key: String, v: Int) = prefs(c).edit().putInt("scroll_$key", v).apply()

    /** Next look at this tab starts at the top (a notification points at a card there). Main thread. */
    fun toTop(c: Context, key: String) {
        saveScroll(c, key, 0)
        states[key]?.let { it.dispatchRawDelta(-it.value.toFloat()) }
    }

    /** One ScrollState per tab for the life of the app, so switching tabs keeps the place. */
    internal fun state(key: String): Pair<ScrollState, Boolean> {
        states[key]?.let { return it to false }
        return ScrollState(0).also { states[key] = it } to true
    }
}

/**
 * A tab's main scroll, remembered under [key]. Coming back to a tab (or the screen being
 * rebuilt) starts with short content while cards load, which pulls the scroll up; so the
 * place to return to is taken first and scrolled back to once the content is tall enough.
 */
@OptIn(FlowPreview::class)
@Composable
fun rememberTabScroll(key: String): ScrollState {
    val c = LocalContext.current.applicationContext
    val (state, fresh) = remember(key) { TabMemory.state(key) }
    val target = remember(state) { if (fresh) TabMemory.savedScroll(c, key) else state.value }
    LaunchedEffect(state) {
        if (target > 0) {
            withTimeoutOrNull(5_000) { snapshotFlow { state.maxValue }.first { it >= target } }
            if (!state.isScrollInProgress && state.value < target) state.scrollTo(target.coerceAtMost(state.maxValue))
        }
        snapshotFlow { state.value }.debounce(500).collect { TabMemory.saveScroll(c, key, it) }
    }
    return state
}
