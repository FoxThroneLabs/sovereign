package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement

import androidx.compose.ui.res.stringResource
// Toolbox II (Dec 4, 2026): seven more app-layer tools in one hub, built to
// the same pattern as ToolboxFeatures.kt. Everything here rides pure Android
// APIs - no lane, no executor, no root/daemon code, no new dependencies.
//
//   File Hasher      - pick any file, get its MD5 / SHA-1 / SHA-256
//   Duplicate Finder - exact-duplicate photos/videos by size, then hash
//   Data Usage       - per-app mobile + Wi-Fi usage (usage-access gated)
//   Wi-Fi Analyzer   - SSID, channel, link speed, signal, gateway, DNS,
//                      plus Android's estimated up/down bandwidth
//   Clipboard Studio - view, edit, set and clear the clipboard
//   Text Toolkit     - Base64, case tools, counts, reverse
//   Screen Lab       - brightness + screen timeout (WRITE_SETTINGS gated),
//                      keep-screen-awake for this window
//
// Entry point: the "Toolbox II" button inside Stage3ShizukuCard, next to
// the Toolbox button, opens Toolbox2Screen in a full-screen dialog.

import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val T2_BG = Color(0xFF17171D)
private val T2_PANEL = Color(0xFF2A2A35)
private val T2_GRAY = Color(0xFF9CA3AF)
private val T2_AMBER = Color(0xFFF59E0B)
private val T2_GREEN = Color(0xFF4ADE80)
private val T2_RED = Color(0xFFF87171)

private data class T2Tool(val name: String, val blurb: String)

private val T2_TOOLS get() = listOf(
    T2Tool(tr(R.string.tf2_file_hasher), tr(R.string.tf2_pick_any_file_and_get_its)),
    T2Tool(tr(R.string.tf2_duplicate_finder), tr(R.string.tf2_photos_and_videos_saved_more_than)),
    T2Tool(tr(R.string.tf2_data_usage), tr(R.string.tf2_which_apps_used_your_mobile_data)),
    T2Tool(tr(R.string.tf2_wi_fi_analyzer), tr(R.string.tf2_ssid_channel_link_speed_signal_strength)),
    T2Tool(tr(R.string.tf2_clipboard_studio), tr(R.string.tf2_see_what_is_on_the_clipboard)),
    T2Tool(tr(R.string.tf2_text_toolkit), tr(R.string.tf2_base64_encode_decode_case_tools_word)),
    T2Tool(tr(R.string.tf2_screen_lab), tr(R.string.tf2_brightness_screen_timeout_and_keep_this))
)

@Composable
private fun T2Button(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = T2_PANEL),
        shape = RoundedCornerShape(8.dp)
    ) { Text(text, fontSize = 12.sp, color = Color.White) }
}

@Composable
private fun T2Row(label: String, value: String, valueColor: Color = Color.White) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    ) {
        Text(label, fontSize = 12.sp, color = T2_GRAY, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.sp, color = valueColor, fontWeight = FontWeight.SemiBold)
    }
}

private fun t2FormatBytes(bytes: Long): String {
    if (bytes < 0) return "-"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", v, units[i])
}

private fun t2DigestHex(digest: MessageDigest): String =
    digest.digest().joinToString("") { "%02x".format(it) }

@Composable
fun Toolbox2Screen(onBack: () -> Unit) {
    var section by remember { mutableStateOf(-1) }
    Surface(color = T2_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T2Button(if (section >= 0) tr(R.string.nav_tools) else tr(R.string.back_2)) {
                    if (section >= 0) section = -1 else onBack()
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        if (section >= 0) T2_TOOLS[section].name else tr(R.string.toolbox_ii),
                        fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White
                    )
                    Text(
                        if (section >= 0) T2_TOOLS[section].blurb else tr(R.string.tf_seven_more_everyday_tools_no_extra),
                        fontSize = 11.sp, color = T2_GRAY
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            when (section) {
                -1 -> Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    T2_TOOLS.forEachIndexed { i, tool ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(T2_PANEL, RoundedCornerShape(8.dp))
                                .clickable { section = i }
                                .padding(12.dp)
                        ) {
                            Text(tool.name, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(tool.blurb, fontSize = 11.sp, color = T2_GRAY)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                0 -> T2FileHasher()
                1 -> T2DuplicateFinder()
                2 -> T2DataUsage()
                3 -> T2WifiAnalyzer()
                4 -> T2ClipboardStudio()
                5 -> T2TextToolkit()
                else -> T2ScreenLab()
            }
        }
    }
}

// ------------------------------------------------------------- File Hasher

private data class HashResult(
    val name: String,
    val size: Long,
    val md5: String,
    val sha1: String,
    val sha256: String
)

private fun queryDisplayName(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment ?: "file"
    var size = -1L
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) cursor.getString(nameIdx)?.let { name = it }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
    } catch (e: Exception) { }
    return name to size
}

private fun hashUri(context: Context, uri: Uri): HashResult {
    val (name, size) = queryDisplayName(context, uri)
    val md5 = MessageDigest.getInstance("MD5")
    val sha1 = MessageDigest.getInstance("SHA-1")
    val sha256 = MessageDigest.getInstance("SHA-256")
    var counted = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            md5.update(buffer, 0, read)
            sha1.update(buffer, 0, read)
            sha256.update(buffer, 0, read)
            counted += read
        }
    } ?: throw IllegalStateException("Could not open the picked file")
    return HashResult(
        name = name,
        size = if (size >= 0) size else counted,
        md5 = t2DigestHex(md5),
        sha1 = t2DigestHex(sha1),
        sha256 = t2DigestHex(sha256)
    )
}

@Composable
private fun T2FileHasher() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<HashResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            error = null
            copied = null
            scope.launch {
                val hashed = withContext(Dispatchers.IO) {
                    try { hashUri(context, uri) } catch (e: Exception) { null }
                }
                busy = false
                if (hashed != null) result = hashed else error = tr(R.string.sv_could_not_read_that_file)
            }
        }
    }

    fun copy(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        copied = "$label copied"
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            tr(R.string.tfm_pick_any_file_a_download_an),
            fontSize = 12.sp, color = Color.White
        )
        Spacer(modifier = Modifier.height(12.dp))
        T2Button(if (busy) tr(R.string.auto_hashing) else tr(R.string.tf_pick_a_file), enabled = !busy) {
            picker.launch(arrayOf("*/*"))
        }
        error?.let {
            Spacer(modifier = Modifier.height(10.dp))
            Text(it, fontSize = 12.sp, color = T2_RED)
        }
        val r = result
        if (r != null) {
            Spacer(modifier = Modifier.height(14.dp))
            T2Row(tr(R.string.tf_file), r.name)
            T2Row(tr(R.string.tf_size), t2FormatBytes(r.size))
            Spacer(modifier = Modifier.height(8.dp))
            listOf(
                "MD5" to r.md5,
                "SHA-1" to r.sha1,
                "SHA-256" to r.sha256
            ).forEach { (label, value) ->
                Text(label, fontSize = 11.sp, color = T2_GRAY, fontWeight = FontWeight.Bold)
                Text(value, fontSize = 11.sp, color = Color.White, fontFamily = FontFamily.Monospace)
                Spacer(modifier = Modifier.height(2.dp))
                T2Button(tr(R.string.tf_copy, label)) { copy(label, value) }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        copied?.let {
            Spacer(modifier = Modifier.height(4.dp))
            Text(it, fontSize = 11.sp, color = T2_GREEN)
        }
    }
}

// -------------------------------------------------------- Duplicate Finder

private data class MediaItem(val uri: Uri, val name: String, val size: Long)
private data class DupeGroup(val size: Long, val names: List<String>) {
    val wasted: Long get() = size * (names.size - 1)
}

private fun t2HasMediaAccess(context: Context): Boolean {
    fun granted(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= 33) {
        granted(android.Manifest.permission.READ_MEDIA_IMAGES) ||
            granted(android.Manifest.permission.READ_MEDIA_VIDEO) ||
            granted(android.Manifest.permission.READ_MEDIA_AUDIO) ||
            (Build.VERSION.SDK_INT >= 34 &&
                granted(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    } else {
        granted(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private fun collectMediaItems(context: Context): List<MediaItem> {
    val items = ArrayList<MediaItem>()
    val collections = listOf(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    )
    val projection = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE
    )
    for (base in collections) {
        try {
            context.contentResolver.query(base, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || sizeIdx < 0 || cursor.isNull(sizeIdx)) continue
                    val size = cursor.getLong(sizeIdx)
                    if (size <= 0) continue
                    items.add(
                        MediaItem(
                            uri = ContentUris.withAppendedId(base, cursor.getLong(idIdx)),
                            name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: tr(R.string.auto_unnamed) else tr(R.string.auto_unnamed),
                            size = size
                        )
                    )
                }
            }
        } catch (e: Exception) { }
    }
    return items
}

private fun hashOne(context: Context, uri: Uri): String? {
    return try {
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        } ?: return null
        t2DigestHex(digest)
    } catch (e: Exception) { null }
}

private data class DupeScan(val groups: List<DupeGroup>, val scanned: Int, val truncated: Boolean)

private fun scanDuplicates(context: Context): DupeScan {
    val items = collectMediaItems(context)
    val bySize = items.filter { it.size > 0 }.groupBy { it.size }
        .filterValues { it.size > 1 }
    val candidates = bySize.values.flatten()
    val cap = 500
    val truncated = candidates.size > cap
    val toHash = if (truncated) candidates.take(cap) else candidates
    val byHash = HashMap<String, MutableList<MediaItem>>()
    for (item in toHash) {
        val hash = hashOne(context, item.uri) ?: continue
        byHash.getOrPut(hash) { ArrayList() }.add(item)
    }
    val groups = byHash.values.filter { it.size > 1 }
        .map { same -> DupeGroup(same.first().size, same.map { it.name }.sorted()) }
        .sortedByDescending { it.wasted }
    return DupeScan(groups, items.size, truncated)
}

@Composable
private fun T2DuplicateFinder() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasAccess by remember { mutableStateOf(t2HasMediaAccess(context)) }
    var scan by remember { mutableStateOf<DupeScan?>(null) }
    var scanning by remember { mutableStateOf(false) }

    val requester = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { hasAccess = t2HasMediaAccess(context) }

    fun startScan() {
        if (scanning) return
        scanning = true
        scope.launch {
            scan = withContext(Dispatchers.IO) { try { scanDuplicates(context) } catch (e: Exception) { null } }
            scanning = false
        }
    }

    LaunchedEffect(hasAccess) {
        if (hasAccess && scan == null && !scanning) startScan()
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (!hasAccess) {
            Text(
                tr(R.string.tfm_duplicate_finder_needs_permission_to_read),
                fontSize = 12.sp, color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))
            T2Button(tr(R.string.tf_grant_media_permission)) {
                val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_AUDIO
                ) else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                requester.launch(perms)
            }
        } else {
            val s = scan
            when {
                scanning -> Text(stringResource(R.string.scanning_the_media_library), fontSize = 12.sp, color = T2_GRAY)
                s == null -> {
                    Text(stringResource(R.string.scan_did_not_finish_try_again), fontSize = 12.sp, color = T2_RED)
                    Spacer(modifier = Modifier.height(10.dp))
                    T2Button(tr(R.string.retry)) { startScan() }
                }
                else -> {
                    val totalWasted = s.groups.sumOf { it.wasted }
                    T2Row(tr(R.string.tf_media_files_scanned), s.scanned.toString())
                    T2Row(tr(R.string.tf_duplicate_groups), s.groups.size.toString())
                    T2Row(tr(R.string.tf_space_tied_up_in_copies), t2FormatBytes(totalWasted),
                        if (totalWasted > 0) T2_AMBER else T2_GREEN)
                    if (s.truncated) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.library_is_large_only_the_first_500_same_size_ca),
                            fontSize = 11.sp, color = T2_AMBER
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.report_only_nothing_here_deletes_files_to_free_s),
                        fontSize = 11.sp, color = T2_GRAY
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (s.groups.isEmpty()) {
                        Text(stringResource(R.string.no_exact_duplicates_found_clean_library), fontSize = 12.sp, color = T2_GREEN)
                    }
                    s.groups.take(30).forEach { group ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(T2_PANEL, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                stringResource(R.string.fmt_copies_each_extra, group.names.size, t2FormatBytes(group.size), t2FormatBytes(group.wasted)),
                                fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold
                            )
                            group.names.forEach { name ->
                                Text(name, fontSize = 11.sp, color = T2_GRAY, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    if (s.groups.size > 30) {
                        Text(stringResource(R.string.fmt_and_n_more_groups, s.groups.size - 30), fontSize = 11.sp, color = T2_GRAY)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    T2Button(tr(R.string.sv_scan_again), enabled = !scanning) {
                        scan = null
                        startScan()
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------- Data Usage

private fun hasUsageAccess(context: Context): Boolean {
    return try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }
}

private data class AppUsage(val label: String, val bytes: Long)
private data class UsageData(
    val mobileTotal: Long,
    val wifiTotal: Long,
    val apps: List<AppUsage>,
    val mobileError: String?
)

private fun queryUsage(context: Context, startMs: Long, endMs: Long): UsageData {
    val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    val pm = context.packageManager

    fun deviceTotal(type: Int): Long {
        val bucket = nsm.querySummaryForDevice(type, null, startMs, endMs)
        return bucket.rxBytes + bucket.txBytes
    }

    fun perUid(type: Int, into: MutableMap<Int, Long>) {
        val stats = nsm.queryDetails(type, null, startMs, endMs)
        val bucket = NetworkStats.Bucket()
        while (stats.hasNextBucket()) {
            stats.getNextBucket(bucket)
            val uid = bucket.uid
            if (uid < 0) continue
            into[uid] = (into[uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
        }
        stats.close()
    }

    var mobileTotal = -1L
    var wifiTotal = -1L
    var mobileError: String? = null
    val byUid = HashMap<Int, Long>()
    try {
        @Suppress("DEPRECATION")
        wifiTotal = deviceTotal(ConnectivityManager.TYPE_WIFI)
        @Suppress("DEPRECATION")
        perUid(ConnectivityManager.TYPE_WIFI, byUid)
    } catch (e: Exception) { }
    try {
        @Suppress("DEPRECATION")
        mobileTotal = deviceTotal(ConnectivityManager.TYPE_MOBILE)
        @Suppress("DEPRECATION")
        perUid(ConnectivityManager.TYPE_MOBILE, byUid)
    } catch (e: Exception) {
        mobileError = tr(R.string.tf_mobile_per_app_detail_unavailable_on)
    }

    val apps = byUid.entries.map { (uid, bytes) ->
        val label = when {
            uid == 0 -> tr(R.string.auto_system_root)
            uid == android.os.Process.SYSTEM_UID -> tr(R.string.auto_android_system)
            else -> {
                val packages = try { pm.getPackagesForUid(uid) } catch (e: Exception) { null }
                val first = packages?.firstOrNull()
                if (first == null) "UID $uid" else try {
                    pm.getApplicationLabel(pm.getApplicationInfo(first, 0)).toString()
                } catch (e: Exception) { first }
            }
        }
        AppUsage(label, bytes)
    }.filter { it.bytes > 0 }.sortedByDescending { it.bytes }
    return UsageData(mobileTotal, wifiTotal, apps, mobileError)
}

@Composable
private fun T2DataUsage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(hasUsageAccess(context)) }
    var data by remember { mutableStateOf<UsageData?>(null) }
    var loading by remember { mutableStateOf(false) }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { access = hasUsageAccess(context) }

    fun startLoad() {
        if (loading) return
        loading = true
        scope.launch {
            data = withContext(Dispatchers.IO) {
                try {
                    val end = System.currentTimeMillis()
                    queryUsage(context, end - 30L * 24 * 60 * 60 * 1000, end)
                } catch (e: Exception) { null }
            }
            loading = false
        }
    }

    LaunchedEffect(access) {
        if (access && data == null && !loading) startLoad()
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (!access) {
            Text(
                tr(R.string.tfm_android_keeps_per_app_data_usage),
                fontSize = 12.sp, color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))
            T2Button(tr(R.string.tf_open_usage_access_settings)) {
                settingsLauncher.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        } else {
            val d = data
            if (loading) {
                Text(stringResource(R.string.reading_usage_stats), fontSize = 12.sp, color = T2_GRAY)
            } else if (d == null) {
                Text(stringResource(R.string.could_not_read_usage_stats_try_again), fontSize = 12.sp, color = T2_RED)
                Spacer(modifier = Modifier.height(10.dp))
                T2Button(tr(R.string.retry)) { startLoad() }
            } else {
                Text(stringResource(R.string.last_30_days), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                Spacer(modifier = Modifier.height(4.dp))
                T2Row(tr(R.string.tf_wi_fi_total), if (d.wifiTotal >= 0) t2FormatBytes(d.wifiTotal) else tr(R.string.rc_unavailable))
                T2Row(tr(R.string.tf_mobile_total), if (d.mobileTotal >= 0) t2FormatBytes(d.mobileTotal) else tr(R.string.rc_unavailable))
                d.mobileError?.let {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(it, fontSize = 11.sp, color = T2_AMBER)
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(stringResource(R.string.top_apps_mobile_wi_fi), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                Spacer(modifier = Modifier.height(4.dp))
                if (d.apps.isEmpty()) {
                    Text(stringResource(R.string.no_per_app_usage_recorded_in_this_window), fontSize = 12.sp, color = T2_GRAY)
                }
                d.apps.take(20).forEach { app ->
                    T2Row(app.label, t2FormatBytes(app.bytes))
                }
                Spacer(modifier = Modifier.height(12.dp))
                T2Button(tr(R.string.refresh), enabled = !loading) {
                    data = null
                    startLoad()
                }
            }
        }
    }
}

// ----------------------------------------------------------- Wi-Fi Analyzer

private fun wifiChannel(freqMhz: Int): String {
    return when {
        freqMhz == 2484 -> "14"
        freqMhz in 2412..2472 -> ((freqMhz - 2407) / 5).toString()
        freqMhz in 5035..5895 -> ((freqMhz - 5000) / 5).toString()
        freqMhz in 5955..7115 -> ((freqMhz - 5950) / 5).toString()
        else -> "?"
    }
}

private fun wifiBand(freqMhz: Int): String = when {
    freqMhz in 2400..2499 -> "2.4 GHz"
    freqMhz in 5000..5895 -> "5 GHz"
    freqMhz in 5925..7125 -> "6 GHz"
    else -> tr(R.string.tf_unknown_band)
}

private fun rssiLabel(rssi: Int): String = when {
    rssi >= -50 -> tr(R.string.tf2_excellent)
    rssi >= -60 -> tr(R.string.sv_good)
    rssi >= -70 -> tr(R.string.tf2_fair)
    rssi > -127 -> tr(R.string.tf2_weak)
    else -> tr(R.string.sv_unknown)
}

private fun t2FormatBandwidth(kbps: Int): String = when {
    kbps <= 0 -> tr(R.string.rc_unavailable)
    kbps >= 1000 -> "%.1f Mbps".format(kbps / 1000.0)
    else -> tr(R.string.tf2_kbps, kbps)
}

private fun t2IntToIpv4(value: Int): String =
    "${value and 0xFF}.${(value shr 8) and 0xFF}.${(value shr 16) and 0xFF}.${(value shr 24) and 0xFF}"

@Composable
private fun T2WifiAnalyzer() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }

    val cm = remember { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    val wm = remember { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager }

    val rows = remember(tick) {
        val out = ArrayList<Pair<String, String>>()
        try {
            @Suppress("DEPRECATION")
            val info = wm.connectionInfo
            if (info == null || (info.networkId == -1 && info.bssid == null)) {
                out.add(tr(R.string.tf2_l_status) to tr(R.string.tf2_wifi_not_connected))
            } else {
                val rawSsid = info.ssid?.trim('"') ?: ""
                out.add("SSID" to when {
                    rawSsid.isBlank() || rawSsid == "<unknown ssid>" ->
                        tr(R.string.tf_hidden_by_android_needs_location_permission)
                    else -> rawSsid
                })
                val bssid = info.bssid ?: ""
                out.add("BSSID" to when {
                    bssid.isBlank() || bssid == "02:00:00:00:00:00" ->
                        tr(R.string.tf_hidden_by_android_needs_location_permission)
                    else -> bssid
                })
                if (Build.VERSION.SDK_INT >= 21 && info.frequency > 0) {
                    out.add(tr(R.string.tf2_l_frequency) to "${info.frequency} MHz (${wifiBand(info.frequency)})")
                    out.add(tr(R.string.tf2_l_channel) to wifiChannel(info.frequency))
                }
                out.add(tr(R.string.tf2_l_link_speed) to if (info.linkSpeed > 0) "${info.linkSpeed} Mbps" else tr(R.string.sv_unknown))
                out.add(tr(R.string.tf2_l_signal) to "${info.rssi} dBm (${rssiLabel(info.rssi)})")
                out.add(tr(R.string.tf2_l_ip_address) to if (info.ipAddress != 0) t2IntToIpv4(info.ipAddress) else tr(R.string.sv_unknown))
            }
        } catch (e: Exception) {
            out.add(tr(R.string.tf2_l_status) to tr(R.string.tf2_unavailable_reason, e.message ?: ""))
        }
        // Gateway + DNS from link properties of the active network.
        try {
            val network = cm.activeNetwork
            val lp = if (network != null) cm.getLinkProperties(network) else null
            val gateway = try {
                @Suppress("DEPRECATION")
                val dhcp = wm.dhcpInfo
                if (dhcp != null && dhcp.gateway != 0) t2IntToIpv4(dhcp.gateway) else null
            } catch (e: Exception) { null }
            out.add(tr(R.string.tf2_l_gateway) to (gateway ?: tr(R.string.sv_unknown)))
            val dns = lp?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
            out.add(tr(R.string.tf2_l_dns_servers) to if (dns.isEmpty()) tr(R.string.tf2_none_reported) else dns.joinToString(", "))
        } catch (e: Exception) { }
        // Estimated up/down bandwidth from NetworkCapabilities (Wi-Fi only).
        // These are Android's own estimates of what the connection can carry,
        // not a measured speed test.
        try {
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            if (caps == null) {
                out.add(tr(R.string.tf2_l_est_download) to tr(R.string.rc_unavailable))
                out.add(tr(R.string.tf2_l_est_upload) to tr(R.string.rc_unavailable))
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                out.add(tr(R.string.tf2_l_est_download) to t2FormatBandwidth(caps.linkDownstreamBandwidthKbps))
                out.add(tr(R.string.tf2_l_est_upload) to t2FormatBandwidth(caps.linkUpstreamBandwidthKbps))
            }
        } catch (e: Exception) {
            out.add(tr(R.string.tf2_l_est_download) to tr(R.string.rc_unavailable))
            out.add(tr(R.string.tf2_l_est_upload) to tr(R.string.rc_unavailable))
        }
        out
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        rows.forEach { (label, value) -> T2Row(label, value) }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            tr(R.string.tfm_android_hides_the_ssid_and_bssid),
            fontSize = 11.sp, color = T2_GRAY
        )
        Spacer(modifier = Modifier.height(12.dp))
        T2Button(tr(R.string.refresh)) { tick++ }
    }
}

// --------------------------------------------------------- Clipboard Studio

@Composable
private fun T2ClipboardStudio() {
    val context = LocalContext.current
    val clipboard = remember {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    var editor by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

    fun readClipboard(): String {
        return try {
            val clip = clipboard.primaryClip
            if (clip == null || clip.itemCount == 0) ""
            else clip.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
        } catch (e: Exception) { "" }
    }

    LaunchedEffect(Unit) {
        editor = readClipboard()
        status = if (editor.isEmpty()) tr(R.string.tf_clipboard_is_empty_or_holds_no) else tr(R.string.tf_loaded_what_was_on_the_clipboard)
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.whatever_text_is_on_the_clipboard_right_now_is_i),
            fontSize = 12.sp, color = Color.White
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = editor,
            onValueChange = { editor = it },
            modifier = Modifier.fillMaxWidth().height(160.dp),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color.White),
            placeholder = { Text(stringResource(R.string.clipboard_text), color = T2_GRAY, fontSize = 13.sp) }
        )
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T2Button(tr(R.string.tf_reload)) {
                editor = readClipboard()
                status = if (editor.isEmpty()) tr(R.string.tf_clipboard_is_empty_or_holds_no) else tr(R.string.tf_reloaded_from_the_clipboard)
            }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.tf_set_clipboard)) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Sovereign", editor))
                status = tr(R.string.tf_editor_text_is_now_on_the)
            }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.clear)) {
                if (Build.VERSION.SDK_INT >= 28) {
                    clipboard.clearPrimaryClip()
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
                editor = ""
                status = tr(R.string.sv_clipboard_cleared)
            }
        }
        status?.let {
            Spacer(modifier = Modifier.height(10.dp))
            Text(it, fontSize = 11.sp, color = T2_GREEN)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            stringResource(R.string.android_only_lets_an_app_read_the_clipboard_whil),
            fontSize = 11.sp, color = T2_GRAY
        )
    }
}

// ------------------------------------------------------------ Text Toolkit

private fun titleCase(input: String): String =
    input.lowercase().split(' ').joinToString(" ") { word ->
        word.replaceFirstChar { c -> c.uppercaseChar() }
    }

@Composable
private fun T2TextToolkit() {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }

    val words = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
    val lines = if (input.isEmpty()) 0 else input.count { it == '\n' } + 1

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; note = null },
            modifier = Modifier.fillMaxWidth().height(130.dp),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color.White),
            placeholder = { Text(stringResource(R.string.type_or_paste_text_here), color = T2_GRAY, fontSize = 13.sp) }
        )
        Spacer(modifier = Modifier.height(6.dp))
        T2Row(tr(R.string.tf_characters), input.length.toString())
        T2Row(tr(R.string.tf_words), words.toString())
        T2Row(tr(R.string.tf_lines), lines.toString())
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T2Button(tr(R.string.tf_base64_encode)) {
                output = try {
                    Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                } catch (e: Exception) { "" }
                note = null
            }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.tf_base64_decode)) {
                val decoded = try {
                    String(Base64.decode(input.trim(), Base64.DEFAULT), Charsets.UTF_8)
                } catch (e: Exception) { null }
                if (decoded == null) {
                    note = tr(R.string.tf_that_is_not_valid_base64)
                } else {
                    output = decoded
                    note = null
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.tf_reverse)) { output = input.reversed(); note = null }
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T2Button("UPPER") { output = input.uppercase(); note = null }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button("lower") { output = input.lowercase(); note = null }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.tf_title_case)) { output = titleCase(input); note = null }
        }
        note?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(it, fontSize = 11.sp, color = T2_RED)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.output), fontSize = 11.sp, color = T2_GRAY, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            if (output.isEmpty()) tr(R.string.tf_nothing_yet) else output,
            fontSize = 12.sp, color = Color.White, fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth()
                .background(T2_PANEL, RoundedCornerShape(8.dp))
                .padding(10.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T2Button(tr(R.string.tf_copy_output), enabled = output.isNotEmpty()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Sovereign text", output))
                note = tr(R.string.tf_output_copied)
            }
            Spacer(modifier = Modifier.width(8.dp))
            T2Button(tr(R.string.tf_use_as_input), enabled = output.isNotEmpty()) {
                input = output
                note = null
            }
        }
    }
}

// -------------------------------------------------------------- Screen Lab

private tailrec fun findActivity(context: Context): Activity? = when (context) {
    is Activity -> context
    is android.content.ContextWrapper -> findActivity(context.baseContext)
    else -> null
}

@Composable
private fun T2ScreenLab() {
    val context = LocalContext.current
    var canWrite by remember { mutableStateOf(Settings.System.canWrite(context)) }
    var tick by remember { mutableStateOf(0) }
    var keepAwake by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        canWrite = Settings.System.canWrite(context)
        tick++
    }

    val brightness = remember(tick, canWrite) {
        try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        } catch (e: Exception) { 128 }
    }
    val timeoutMs = remember(tick, canWrite) {
        try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 30000)
        } catch (e: Exception) { 30000 }
    }
    var sliderValue by remember(brightness) { mutableStateOf(brightness.toFloat()) }

    fun writeBrightness(value: Int) {
        try {
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)
            note = tr(R.string.tf_brightness_set_to_of_255, value)
        } catch (e: Exception) {
            note = tr(R.string.tf_could_not_write_brightness, e.message)
        }
        tick++
    }

    fun writeTimeout(ms: Int) {
        try {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
            note = tr(R.string.tf_screen_timeout_set)
        } catch (e: Exception) {
            note = tr(R.string.tf_could_not_write_timeout, e.message)
        }
        tick++
    }

    fun timeoutLabel(ms: Int): String = when {
        ms >= 60_000 -> "${ms / 60_000} min"
        else -> "${ms / 1000} sec"
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.keep_screen_awake), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.stops_the_screen_sleeping_while_sovereign_is_ope),
            fontSize = 12.sp, color = Color.White
        )
        Spacer(modifier = Modifier.height(8.dp))
        T2Button(if (keepAwake) tr(R.string.tf_keep_awake_on) else tr(R.string.tf_keep_awake_off_2)) {
            val activity = findActivity(context)
            if (activity == null) {
                note = tr(R.string.tf_could_not_reach_the_window)
            } else if (keepAwake) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                keepAwake = false
                note = tr(R.string.tf_keep_awake_off)
            } else {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                keepAwake = true
                note = tr(R.string.tf_screen_will_stay_on_while_sovereign)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(stringResource(R.string.brightness_timeout), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        if (!canWrite) {
            Text(
                tr(R.string.tfm_changing_system_brightness_and_the_screen),
                fontSize = 12.sp, color = Color.White
            )
            Spacer(modifier = Modifier.height(10.dp))
            T2Button(tr(R.string.tf_grant_modify_settings_access)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + context.packageName)
                )
                settingsLauncher.launch(intent)
            }
        } else {
            T2Row(tr(R.string.brightness), "$brightness / 255")
            Slider(
                value = sliderValue,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = { writeBrightness(sliderValue.toInt()) },
                valueRange = 0f..255f,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            T2Row(tr(R.string.tw_screen_timeout), timeoutLabel(timeoutMs))
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                T2Button(tr(R.string.auto_30_sec)) { writeTimeout(30_000) }
                Spacer(modifier = Modifier.width(8.dp))
                T2Button(tr(R.string.s_1_min)) { writeTimeout(60_000) }
                Spacer(modifier = Modifier.width(8.dp))
                T2Button(tr(R.string.auto_5_min)) { writeTimeout(300_000) }
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                T2Button(tr(R.string.auto_10_min)) { writeTimeout(600_000) }
                Spacer(modifier = Modifier.width(8.dp))
                T2Button(tr(R.string.auto_30_min)) { writeTimeout(1_800_000) }
            }
        }
        note?.let {
            Spacer(modifier = Modifier.height(10.dp))
            Text(it, fontSize = 11.sp, color = T2_GREEN)
        }
    }
}
