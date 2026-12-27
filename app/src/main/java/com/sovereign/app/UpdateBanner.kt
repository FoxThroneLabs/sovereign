package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Structured result of the app update check: the channel metadata from
 * update-<channel>.json in the sovereign-releases repo. This is the one
 * fetch behind both the Settings "Check for Updates" button and the
 * update banner below -- there is no second network check.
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
        // Single public app: the in-app updater ALWAYS tracks the public channel
        // in FoxThroneLabs/sovereign-releases, where every release lands — never
        // the build flavor, so a leftover beta build can't stick on the beta line.
        // (BuildConfig.CHANNEL still gates flavor-only features like the egg hunt.)
        val channel = "public"
        val url = java.net.URL("https://raw.githubusercontent.com/FoxThroneLabs/sovereign-releases/main/update-$channel.json")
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

/** Where an Update tap leads; see [UpdateBannerRules.updateTarget]. */
enum class UpdateTarget { Download, Browser, None }

/** Pure decision rules for the update banner, kept Android-free for tests. */
object UpdateBannerRules {
    const val PREF_LAST_SHOWN_DATE = "update_banner_last_shown_date"

    /** The releases repo page; the last-resort browser destination. */
    const val RELEASES_PAGE = "https://github.com/FoxThroneLabs/sovereign-releases"

    /** Cache subdirectory (under cacheDir) holding downloaded update APKs. */
    const val UPDATE_CACHE_DIR = "updates"

    fun todayString(nowMs: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(nowMs))

    /**
     * The banner shows at most once a day: only when a strictly newer
     * build is published and it has not already been shown today.
     * Dismissing needs no separate state -- the shown date is recorded
     * when the banner appears, so a dismissal simply lasts the day.
     */
    fun shouldShowBanner(installedCode: Int, remoteCode: Int, lastShownDate: String?, today: String): Boolean =
        remoteCode > installedCode && lastShownDate != today

    /**
     * Where an Update tap goes. A channel URL means the APK can be
     * downloaded in-app; without one (the beta channel is metadata-only,
     * roster-gated) the tap falls back to the browser, as it always has.
     */
    fun updateTarget(url: String, page: String): UpdateTarget = when {
        url.isNotBlank() -> UpdateTarget.Download
        page.isNotBlank() -> UpdateTarget.Browser
        else -> UpdateTarget.None
    }

    /**
     * Browser destination when the in-app path cannot run: the channel
     * page when the channel names one, else the releases page.
     */
    fun browserTarget(page: String): String = page.ifBlank { RELEASES_PAGE }

    /**
     * Download progress as a whole percent (0..100), or null when the
     * server gave no total length to measure against.
     */
    fun downloadPercent(bytesRead: Long, totalBytes: Long): Int? {
        if (totalBytes <= 0L) return null
        if (bytesRead <= 0L) return 0
        return ((bytesRead * 100L) / totalBytes).coerceIn(0L, 100L).toInt()
    }

    /** Name of the cached APK file for one channel version. */
    fun updateFileName(versionCode: Int): String = "sovereign-update-$versionCode.apk"
}

/** The file a completed download of [info] lands in inside the update cache. */
private fun updateApkFile(context: Context, info: AppUpdateInfo): File =
    File(
        File(context.cacheDir, UpdateBannerRules.UPDATE_CACHE_DIR),
        UpdateBannerRules.updateFileName(info.versionCode)
    )

/**
 * A previously completed download of this exact version, kept so the
 * install-permission round trip (download, allow installs, tap again)
 * does not have to fetch the APK a second time.
 */
fun cachedUpdateApk(context: Context, info: AppUpdateInfo): File? {
    val file = updateApkFile(context, info)
    return if (file.isFile && file.length() > 0L) file else null
}

/**
 * Streams the channel APK into the update cache, reporting progress
 * (a null percent when the server gives no length). The bytes land in
 * a .part file first and are renamed only when the stream completes --
 * and matches the announced length when there is one -- so a file
 * under its final name is always a complete APK. Returns null on any
 * failure; the caller falls back to the browser.
 */
suspend fun downloadUpdateApk(
    context: Context,
    info: AppUpdateInfo,
    onProgress: (Int?) -> Unit
): File? = withContext(Dispatchers.IO) {
    val target = updateApkFile(context, info)
    val partial = File(target.parentFile, target.name + ".part")
    try {
        target.parentFile?.mkdirs()
        val connection = java.net.URL(info.url).openConnection() as java.net.HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "SovereignApp")
        connection.connectTimeout = 30000
        connection.readTimeout = 30000
        if (connection.responseCode != 200) {
            connection.disconnect()
            return@withContext null
        }
        val totalBytes = connection.contentLengthLong
        connection.inputStream.use { input ->
            partial.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var bytesRead = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    bytesRead += count
                    onProgress(UpdateBannerRules.downloadPercent(bytesRead, totalBytes))
                }
            }
        }
        connection.disconnect()
        if (totalBytes > 0L && partial.length() != totalBytes) {
            partial.delete()
            return@withContext null
        }
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            partial.delete()
            return@withContext null
        }
        target
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        partial.delete()
        null
    }
}

/**
 * Hands a downloaded update APK to Android's package installer.
 * Returns false when the installer could not be opened at all.
 */
fun launchUpdateInstaller(context: Context, apkFile: File): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }
}

/**
 * Opens Android's per-app "Install unknown apps" switch for Sovereign --
 * the permission the update installer needs. The downloaded APK stays
 * in the cache, so after the user allows it and taps Update again, the
 * second tap goes straight to the installer.
 */
fun openUnknownSourcesSettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        // The state text still tells the user what to do when the
        // settings screen could not be opened.
    }
}

/** UI state of one update action (the banner button or the Settings button). */
sealed interface UpdateDownloadState {
    object Idle : UpdateDownloadState
    data class Downloading(val percent: Int?) : UpdateDownloadState
    object Failed : UpdateDownloadState
    object NeedsInstallPermission : UpdateDownloadState
}

/** A live update action: the state to render plus the tap handler. */
class UpdateAction internal constructor(
    val state: UpdateDownloadState,
    val onUpdateClick: () -> Unit
)

/**
 * The one Update-tap behavior, shared by the banner and the Settings
 * card: download in-app when the channel carries an APK URL, hand the
 * finished file to the system installer, and fall back to the browser
 * (channel page, then the releases page) when there is no URL or the
 * download cannot complete.
 */
@Composable
fun rememberUpdateAction(info: AppUpdateInfo): UpdateAction {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var state by remember(info.versionCode, info.url) {
        mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle)
    }

    // After the user grants "install unknown apps" in Settings and returns to
    // Sovereign, finish the install automatically — the APK is already cached —
    // instead of silently waiting for them to tap Update a second time. This was
    // the "it did nothing" case: the first tap opened the permission screen and
    // then stalled, so people sideloaded from the repo instead.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, info.versionCode, info.url) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                state is UpdateDownloadState.NeedsInstallPermission &&
                context.packageManager.canRequestPackageInstalls()
            ) {
                val apk = cachedUpdateApk(context, info)
                if (apk != null) {
                    state = if (launchUpdateInstaller(context, apk)) {
                        UpdateDownloadState.Idle
                    } else {
                        UpdateDownloadState.Failed
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openBrowser(): Boolean {
        return try {
            uriHandler.openUri(UpdateBannerRules.browserTarget(info.page))
            true
        } catch (e: Exception) {
            false
        }
    }

    fun onUpdateClick() {
        if (state is UpdateDownloadState.Downloading) return
        when (UpdateBannerRules.updateTarget(info.url, info.page)) {
            UpdateTarget.None -> Unit
            UpdateTarget.Browser -> openBrowser()
            UpdateTarget.Download -> scope.launch {
                state = UpdateDownloadState.Downloading(null)
                val apk = cachedUpdateApk(context, info)
                    ?: downloadUpdateApk(context, info) { percent ->
                        state = UpdateDownloadState.Downloading(percent)
                    }
                state = when {
                    apk == null -> if (openBrowser()) {
                        UpdateDownloadState.Idle
                    } else {
                        UpdateDownloadState.Failed
                    }
                    !context.packageManager.canRequestPackageInstalls() -> {
                        openUnknownSourcesSettings(context)
                        UpdateDownloadState.NeedsInstallPermission
                    }
                    launchUpdateInstaller(context, apk) -> UpdateDownloadState.Idle
                    else -> UpdateDownloadState.Failed
                }
            }
        }
    }

    return UpdateAction(state, ::onUpdateClick)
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
    val action = rememberUpdateAction(info)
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
                Text(text = stringResource(R.string.str_17), color = theme.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.fmt_sovereign_version_available, info.versionName),
                    color = theme.bodyText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (info.notes.isBlank()) tr(R.string.ub2_tap_update_to_get_the_latest) else autoTranslated(info.notes),
                    color = theme.mutedText,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                when (val s = action.state) {
                    is UpdateDownloadState.Downloading -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        if (s.percent != null) {
                            LinearProgressIndicator(
                                progress = { s.percent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = theme.accent,
                                trackColor = theme.mutedText.copy(alpha = 0.35f)
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = theme.accent,
                                trackColor = theme.mutedText.copy(alpha = 0.35f)
                            )
                        }
                    }
                    UpdateDownloadState.Failed -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.download_failed_tap_retry),
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                    UpdateDownloadState.NeedsInstallPermission -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.allow_installs_for_sovereign_then_tap_update_aga),
                            color = theme.mutedText,
                            fontSize = 12.sp,
                            maxLines = 3
                        )
                    }
                    UpdateDownloadState.Idle -> Unit
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = action.onUpdateClick,
                enabled = action.state !is UpdateDownloadState.Downloading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.buttonText
                ),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = when (val s = action.state) {
                        is UpdateDownloadState.Downloading -> s.percent?.let { "$it%" } ?: "…"
                        UpdateDownloadState.Failed -> tr(R.string.retry)
                        else -> tr(R.string.rasu2_update)
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = stringResource(R.string.str),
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
