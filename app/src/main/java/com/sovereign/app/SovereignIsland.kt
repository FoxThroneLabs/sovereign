package com.sovereign.app

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app side of the Sovereign Island, the pill around the front camera.
 *
 * It is drawn inside System UI (FoxIsland.java in Sovereign's System UI module) while the
 * phone's global setting KEY holds its three texts, in the app's language. Its charging
 * card opens only while the phone is in use; locked or asleep, the charge animation has
 * the screen (ChargeAnim.maybeShow), so the two never play together.
 */
object SovereignIsland {
    const val KEY = "sovereign_island"
    /** First module version that has the island. */
    const val MODULE_VERSION = 7
    /** What is switched off of the song, the downloads and the timers; missing: nothing. */
    const val KEY_WITHOUT = "sovereign_island_without"
    const val EXTRAS_VERSION = 8
    const val MUSIC = "music"
    /** Downloads and timers: both come from notifications. */
    const val PROGRESS = "progress"

    fun current(context: Context): String? = try {
        Settings.Global.getString(context.contentResolver, KEY)?.takeIf { it.isNotEmpty() && it != "null" }
    } catch (e: SecurityException) { null }

    fun without(context: Context): Set<String> = try {
        parts(Settings.Global.getString(context.contentResolver, KEY_WITHOUT))
    } catch (e: SecurityException) { emptySet() }

    fun parts(value: String?): Set<String> = value.orEmpty().split(',').filter { it == MUSIC || it == PROGRESS }.toSet()

    /** Shows or leaves out [part]. Uses root. True when it took. */
    suspend fun setPart(context: Context, part: String, show: Boolean): Boolean = withContext(Dispatchers.IO) {
        val want = if (show) without(context) - part else without(context) + part
        if (RootShell.isRooted()) RootShell.execute(
            if (want.isEmpty()) "settings delete global $KEY_WITHOUT" else "settings put global $KEY_WITHOUT '${want.sorted().joinToString(",")}'")
        without(context) == want
    }

    /** URL-encoded texts: no quote or semicolon of any language can break the setting. */
    fun value(words: List<String>): String = words.joinToString(";") { URLEncoder.encode(it, "UTF-8") }

    /** Turns the island on with [value], or off with null. Uses root. True when it took. */
    suspend fun set(context: Context, value: String?): Boolean = withContext(Dispatchers.IO) {
        if (RootShell.isRooted()) {
            RootShell.execute(if (value == null) "settings delete global $KEY" else "settings put global $KEY '$value'")
        }
        current(context) == value
    }
}

@Composable
fun islandWords(): List<String> = listOf(
    stringResource(R.string.auto_island_charging),
    stringResource(R.string.auto_island_charged),
    stringResource(R.string.auto_island_full_in)
)

/** Keeps the island, when it is on, in the app's language. */
@Composable
fun SovereignIslandSync() {
    val context = LocalContext.current
    val words = islandWords()
    LaunchedEffect(words) {
        val now = SovereignIsland.current(context) ?: return@LaunchedEffect
        val want = SovereignIsland.value(words)
        if (now != want) SovereignIsland.set(context, want)
    }
}
