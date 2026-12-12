package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Structured result of the app update check: the channel metadata from
 * update-<channel>.json in that channel's update repo (BuildConfig.UPDATE_REPO
 * — the beta channel has its own repo, sovereign-beta, which also hosts the
 * APK; the public channel uses sovereign-releases). This is the one fetch
 * behind both the Settings "Check for Updates" button (via checkAppUpdates in
 * Sovereign.kt) and the update banner below — there is no second network check.
 */
data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val page: String,
    val notes: String
)

/** Fetches the channel metadata; null when the check cannot complete. */
suspend fun fetchAppUpdateInfo(): AppUpdateInfo? = withContext(Dispatchers.IO) {
    try {
        // Each channel reads its own repo: beta -> sovereign-beta (manifest +
        // APK together), public -> sovereign-releases (metadata only).
        val channel = BuildConfig.CHANNEL
        val repo = BuildConfig.UPDATE_REPO
        val url = java.net.URL("https://raw.githubusercontent.com/biohazard12/$repo/main/update-$channel.json")
        val connection = url.openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "SovereignApp")
        connection.connectTimeout = 10000
        connection.readTimeout = 10000

        if (connection.responseCode != 200) {
            return@withContext null
        }

        val response = connection.inputStream.bufferedReader().readText()
        connection.disconnect()

        val json = org.json.JSONObject(response)
        val latestCode = json.optInt("versionCode", -1)
        val latestName = json.optString("versionName")

        if (latestCode < 0 || latestName.isNullOrBlank()) {
            return@withContext null
        }

        AppUpdateInfo(
            versionCode = latestCode,
            versionName = latestName,
            url = json.optString("url"),
            page = json.optString("page"),
            notes = json.optString("notes")
        )
    } catch (e: Exception) {
        null
    }
}

/** Pure decision rules for the update banner, kept Android-free for tests. */
object UpdateBannerRules {
    const val PREF_LAST_SHOWN_DATE = "update_banner_last_shown_date"

    fun todayString(nowMs: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(nowMs))

    /**
     * The banner shows at most once a day: only when a strictly newer
     * build is published and it has not already been shown today.
     * Dismissing needs no separate state — the shown date is recorded
     * when the banner appears, so a dismissal simply lasts the day.
     */
    fun shouldShowBanner(installedCode: Int, remoteCode: Int, lastShownDate: String?, today: String): Boolean =
        remoteCode > installedCode && lastShownDate != today

    /** "1.0.6-beta" -> "1.0.7": bump the last numeric segment of the base version. */
    fun nextVersionName(installedVersionName: String): String {
        val base = installedVersionName.substringBefore('-').trim()
        val parts = base.split('.').toMutableList()
        val last = parts.lastOrNull()?.toIntOrNull() ?: return base
        parts[parts.lastIndex] = (last + 1).toString()
        return parts.joinToString(".")
    }
}

/**
 * Shell-level update banner: composed once at the top of SovereignApp,
 * visible from every tab. Runs the shared update check on app start and
 * shows the banner on the first open of a calendar day while an update
 * is pending; it then stays away until the next day (or the update).
 */
@Composable
fun UpdateBannerHost(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var bannerInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val today = UpdateBannerRules.todayString()
        val lastShown = prefs.getString(UpdateBannerRules.PREF_LAST_SHOWN_DATE, null)
        val installedCode = BuildConfig.VERSION_CODE
        val info = fetchAppUpdateInfo()
        when {
            info != null && UpdateBannerRules.shouldShowBanner(installedCode, info.versionCode, lastShown, today) -> {
                prefs.edit().putString(UpdateBannerRules.PREF_LAST_SHOWN_DATE, today).apply()
                bannerInfo = info
            }
            // Beta-only test display (BuildConfig.UPDATE_BANNER_SAMPLE is
            // true only in the beta flavor): with no real update pending,
            // show a sample banner for the next version once a day so it
            // can be judged in place. The public flavor never shows one.
            (info == null || info.versionCode <= installedCode) &&
                BuildConfig.UPDATE_BANNER_SAMPLE &&
                UpdateBannerRules.shouldShowBanner(installedCode, installedCode + 1, lastShown, today) -> {
                prefs.edit().putString(UpdateBannerRules.PREF_LAST_SHOWN_DATE, today).apply()
                bannerInfo = AppUpdateInfo(
                    versionCode = installedCode + 1,
                    versionName = UpdateBannerRules.nextVersionName(BuildConfig.VERSION_NAME),
                    url = "",
                    page = "https://github.com/biohazard12/sovereign-beta",
                    notes = ""
                )
            }
        }
    }

    val info = bannerInfo
    if (info != null && !dismissed) {
        UpdateBannerCard(
            info = info,
            onDismiss = { dismissed = true },
            modifier = modifier
        )
    }
}

/** [Color] scaled toward black by [factor]; the result is fully opaque. */
private fun Color.darkened(factor: Float): Color =
    Color(red = red * factor, green = green * factor, blue = blue * factor)

@Composable
private fun UpdateBannerCard(info: AppUpdateInfo, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val theme = currentTheme()
    val uriHandler = LocalUriHandler.current
    // Fully opaque and a step darker than the card surface: several
    // themes give cardFill a near-transparent alpha, which let the Home
    // header artwork bleed through the banner and wreck the text.
    val bannerFill = theme.opaqueCardFill().darkened(0.82f)
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bannerFill),
        shape = RoundedCornerShape(theme.cardRadius),
        border = BorderStroke(1.dp, theme.accent)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, theme.accent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "↑", color = theme.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Sovereign ${info.versionName} is available",
                    color = theme.bodyText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = info.notes.ifBlank { "Tap Update to get the latest version" },
                    color = theme.mutedText,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    val target = info.url.ifBlank { info.page }
                    if (target.isNotBlank()) {
                        try { uriHandler.openUri(target) } catch (e: Exception) { }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.buttonText
                ),
                shape = RoundedCornerShape(50)
            ) {
                Text(text = "Update", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = "✕",
                color = theme.mutedText,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onDismiss() }
                    .padding(6.dp)
            )
        }
    }
}
