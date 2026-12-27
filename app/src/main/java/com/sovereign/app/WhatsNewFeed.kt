package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "What's new" on Home: the features of the version you have, read from that version's
 * release page (the same notes the update check shows), so every release fills it with no
 * list to keep in the app. Read once per version and kept on the phone.
 */
object WhatsNewCore {
    private val VERSION_PREFIX = Regex("""^\s*\d+(\.\d+)+\s*:\s*""")
    private val SENTENCE_END = Regex("""(?<=[.!?])\s+(?=[A-Z])""")

    /** The release notes as separate points: one per line when written as a list, else one per sentence. */
    fun points(notes: String): List<String> {
        val text = notes.replace("\r", "").trim().replace(VERSION_PREFIX, "")
        if (text.isEmpty()) return emptyList()
        val lines = text.lines().map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("• ").trim() }.filter { it.isNotEmpty() }
        val parts = if (lines.size > 1) lines else text.split(SENTENCE_END)
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Release tag for an installed version name ("1.1.43-debug" -> "v1.1.43"). */
    fun tagFor(versionName: String) = "v" + versionName.substringBefore('-').trim()
}

object WhatsNewFeed {
    private const val PREFS = "sovereign_whats_new"
    private const val API = "https://api.github.com/repos/FoxThroneLabs/sovereign-releases/releases/tags/"

    private const val HIDDEN = "hidden_tag"

    /** "Got it" hides the card for this version only; the next update shows it again. */
    fun isHidden(c: Context, tag: String) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HIDDEN, null) == tag

    fun hide(c: Context, tag: String) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(HIDDEN, tag).apply()

    fun cached(c: Context, tag: String): String? =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("notes_$tag", null)

    /** This version's notes: kept copy first, else one read of its release page. */
    suspend fun notes(c: Context, tag: String): String? {
        cached(c, tag)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val conn = java.net.URL(API + tag).openConnection() as java.net.HttpURLConnection
                conn.setRequestProperty("User-Agent", "SovereignApp")
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                if (conn.responseCode != 200) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val notes = org.json.JSONObject(body).optString("body").trim()
                if (notes.isEmpty()) return@withContext null
                val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val e = p.edit()
                p.all.keys.filter { it.startsWith("notes_") }.forEach { e.remove(it) } // only the current version's notes are kept
                e.putString("notes_$tag", notes).apply()
                notes
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** Home: what's new in the version you have, with the update button when a newer one is out. */
@Composable
fun WhatsNewFeedCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    val version = BuildConfig.VERSION_NAME.substringBefore('-')
    val tag = remember { WhatsNewCore.tagFor(BuildConfig.VERSION_NAME) }
    var notes by remember { mutableStateOf(WhatsNewFeed.cached(context, tag)) }
    var update by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var hidden by remember { mutableStateOf(WhatsNewFeed.isHidden(context, tag)) }
    if (hidden) return

    LaunchedEffect(tag) {
        if (notes == null) notes = WhatsNewFeed.notes(context, tag)
        update = fetchAppUpdateInfo()?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
    }

    val points = notes?.let { WhatsNewCore.points(it) }.orEmpty()
    if (points.isEmpty()) return

    InfoCard(tr(R.string.he_what_s_new_in, version)) {
        points.forEach { p ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text("•", color = theme.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(8.dp))
                Text(autoTranslated(p), color = theme.bodyText, fontSize = 14.sp)
            }
        }
        update?.let { info ->
            val action = rememberUpdateAction(info)
            Spacer(modifier = Modifier.height(10.dp))
            Text(tr(R.string.wn_newer_out, info.versionName), color = theme.mutedText, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = action.onUpdateClick,
                enabled = action.state !is UpdateDownloadState.Downloading,
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when (val s = action.state) {
                        is UpdateDownloadState.Downloading -> s.percent?.let { "$it%" } ?: "…"
                        UpdateDownloadState.Failed -> tr(R.string.retry)
                        else -> tr(R.string.rasu2_update)
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(onClick = { WhatsNewFeed.hide(context, tag); hidden = true }) {
            Text(tr(R.string.got_it), color = theme.accent, fontWeight = FontWeight.Bold)
        }
    }
}
