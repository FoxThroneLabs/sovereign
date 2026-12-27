package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
// Toolbox III (Dec 4, 2026): eight more app-layer tools in one hub, same
// discipline as Toolbox I/II - pure Android APIs, plus the existing
// graduated executor (RootShell) for the one tool that needs the lane
// (Live Logcat). No new exec plumbing, no root/daemon code touched.
//
//   APK Vault       - back up installed APKs (+ splits) to a folder you pick
//   Cache Hunter    - every app ranked by cache size (usage access)
//   New & Changed   - install / update timeline for every app
//   Battery Lab     - battery panel + an on-device snapshot history
//   Profiles        - named brightness / timeout / DND bundles
//   Notification Vault - searchable history kept by the notification catcher
//   Proving Ground  - quick CPU + storage benchmarks
//   Live Logcat     - the device log, auto-refreshing through the lane
//
// Entry point: the "Toolbox III" button inside Stage3ShizukuCard opens
// Toolbox3Screen in a full-screen dialog, next to the App Guardian button.

import android.app.NotificationManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val T3_BG = Color(0xFF17171D)
private val T3_PANEL = Color(0xFF2A2A35)
private val T3_GRAY = Color(0xFF9CA3AF)
private val T3_AMBER = Color(0xFFF59E0B)
private val T3_GREEN = Color(0xFF4ADE80)
private val T3_RED = Color(0xFFF87171)

private data class T3Tool(val name: String, val blurb: String)

private val T3_TOOLS get() = listOf(
    T3Tool(tr(R.string.tf2_apk_vault), tr(R.string.tf2_back_up_installed_apps_apk_files)),
    T3Tool(tr(R.string.tf2_cache_hunter), tr(R.string.tf2_every_app_ranked_by_the_cache)),
    T3Tool(tr(R.string.tf2_new_changed), tr(R.string.tf2_what_was_installed_or_updated_and)),
    T3Tool(tr(R.string.tf2_battery_lab), tr(R.string.tf2_battery_panel_plus_a_snapshot_history)),
    T3Tool(tr(R.string.tf2_profiles), tr(R.string.tf2_named_bundles_of_brightness_screen_timeout)),
    T3Tool(tr(R.string.tf2_notification_vault), tr(R.string.tf2_searchable_history_of_notifications_kept_on)),
    T3Tool(tr(R.string.tf2_proving_ground), tr(R.string.tf2_quick_cpu_and_storage_speed_tests)),
    T3Tool(tr(R.string.tf2_live_logcat), tr(R.string.tf2_the_device_log_through_the_lane))
)

@Composable
private fun T3Button(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = T3_PANEL),
        shape = RoundedCornerShape(8.dp)
    ) { Text(text, fontSize = 12.sp, color = Color.White) }
}

@Composable
private fun T3Row(label: String, value: String, valueColor: Color = Color.White) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    ) {
        Text(label, fontSize = 12.sp, color = T3_GRAY, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.sp, color = valueColor, fontWeight = FontWeight.SemiBold)
    }
}

private fun t3FormatBytes(bytes: Long): String {
    if (bytes < 0) return "-"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", v, units[i])
}

private fun t3LaneText(): String = when {
    FoxlinkLane.isConnected() -> tr(R.string.sv_connected)
    FoxlinkLane.hasEndpoint() -> tr(R.string.fz_endpoint_known_not_connected)
    else -> tr(R.string.fz_not_connected)
}

private data class T3App(
    val label: String,
    val packageName: String,
    val sourceDir: String,
    val splits: List<String>,
    val firstInstall: Long,
    val lastUpdate: Long,
    val icon: ImageBitmap?
)

private fun t3LoadApps(context: Context, withIcons: Boolean = true): List<T3App> {
    val pm = context.packageManager
    val infos = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(0)
        }
    } catch (e: Exception) { emptyList() }
    return infos.map { pi ->
        val ai = pi.applicationInfo
        val iconBmp = if (withIcons && ai != null) {
            try {
                val drawable = pm.getApplicationIcon(pi.packageName)
                val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, 72, 72)
                drawable.draw(canvas)
                bmp.asImageBitmap()
            } catch (e: Exception) { null }
        } else null
        T3App(
            label = if (ai != null) {
                try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pi.packageName }
            } else pi.packageName,
            packageName = pi.packageName,
            sourceDir = ai?.sourceDir ?: "",
            splits = ai?.splitSourceDirs?.toList() ?: emptyList(),
            firstInstall = pi.firstInstallTime,
            lastUpdate = pi.lastUpdateTime,
            icon = iconBmp
        )
    }
}

@Composable
private fun T3AppIcon(icon: ImageBitmap?) {
    if (icon != null) {
        Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(36.dp))
    } else {
        Spacer(modifier = Modifier.size(36.dp))
    }
}

@Composable
fun Toolbox3Screen(onBack: () -> Unit) {
    var section by remember { mutableStateOf(-1) }
    Surface(color = T3_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T3Button(if (section >= 0) tr(R.string.nav_tools) else tr(R.string.back_2)) {
                    if (section >= 0) section = -1 else onBack()
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        if (section >= 0) T3_TOOLS[section].name else tr(R.string.toolbox_iii),
                        fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White
                    )
                    Text(
                        if (section >= 0) T3_TOOLS[section].blurb else tr(R.string.tf_eight_more_tools_worthy_of_the),
                        fontSize = 11.sp, color = T3_GRAY
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            when (section) {
                -1 -> Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    T3_TOOLS.forEachIndexed { i, tool ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(T3_PANEL, RoundedCornerShape(8.dp))
                                .clickable { section = i }
                                .padding(12.dp)
                        ) {
                            Text(tool.name, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(tool.blurb, fontSize = 11.sp, color = T3_GRAY)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                0 -> T3ApkVault()
                1 -> T3CacheHunter()
                2 -> T3NewChanged()
                3 -> T3BatteryLab()
                4 -> T3Profiles()
                5 -> T3NotificationVault()
                6 -> T3ProvingGround()
                else -> T3LiveLogcat()
            }
        }
    }
}

// ----------------------------------------------------------------- APK Vault

private const val T3_VAULT_PREFS = "toolbox3_vault"
private const val T3_VAULT_KEY_URI = "tree_uri"

@Composable
private fun T3ApkVault() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<T3App>?>(null) }
    var query by remember { mutableStateOf("") }
    var treeUri by remember {
        mutableStateOf(
            context.getSharedPreferences(T3_VAULT_PREFS, Context.MODE_PRIVATE)
                .getString(T3_VAULT_KEY_URI, null)?.let { Uri.parse(it) }
        )
    }
    var status by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busyPkg by remember { mutableStateOf<String?>(null) }
    var sessionBytes by remember { mutableStateOf(0L) }
    var note by remember { mutableStateOf<String?>(null) }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { }
            context.getSharedPreferences(T3_VAULT_PREFS, Context.MODE_PRIVATE)
                .edit().putString(T3_VAULT_KEY_URI, uri.toString()).apply()
            treeUri = uri
            note = tr(R.string.tf_backup_folder_saved_it_stays_picked)
        }
    }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            t3LoadApps(context).sortedBy { it.label.lowercase() }
        }
    }

    fun backUp(app: T3App) {
        val tree = treeUri ?: run { note = tr(R.string.tf_pick_a_backup_folder_first); return }
        if (busyPkg != null) return
        busyPkg = app.packageName
        status = status + (app.packageName to tr(R.string.bg2_working))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val resolver = context.contentResolver
                    val parentDoc = DocumentsContract.buildDocumentUriUsingTree(
                        tree, DocumentsContract.getTreeDocumentId(tree)
                    )
                    var copied = 0L
                    val sources = ArrayList<Pair<String, String>>()
                    if (app.sourceDir.isNotBlank()) sources.add(app.packageName + ".apk" to app.sourceDir)
                    for (split in app.splits) {
                        sources.add(app.packageName + "-" + File(split).name to split)
                    }
                    for ((name, path) in sources) {
                        val dest = DocumentsContract.createDocument(
                            resolver, parentDoc, "application/vnd.android.package-archive", name
                        ) ?: throw IllegalStateException("Could not create $name")
                        val out = resolver.openOutputStream(dest) ?: throw IllegalStateException("Could not open $name")
                        FileInputStream(File(path)).use { input ->
                            out.use { output ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    output.write(buf, 0, n)
                                    copied += n
                                }
                            }
                        }
                    }
                    "Done - " + t3FormatBytes(copied) to copied
                } catch (e: Exception) {
                    "Failed: ${e.message ?: e.javaClass.simpleName}" to 0L
                }
            }
            status = status + (app.packageName to result.first)
            sessionBytes += result.second
            busyPkg = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            if (treeUri != null) tr(R.string.auto_backup_folder_picked_and_remembered)
            else tr(R.string.tf_no_backup_folder_picked_yet_apks),
            fontSize = 12.sp, color = if (treeUri != null) T3_GREEN else T3_AMBER
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T3Button(if (treeUri != null) tr(R.string.auto_change_folder) else tr(R.string.auto_pick_backup_folder)) {
                treeLauncher.launch(treeUri)
            }
            if (sessionBytes > 0) {
                Text(
                    stringResource(R.string.backed_up_this_session) + t3FormatBytes(sessionBytes),
                    fontSize = 11.sp, color = T3_GRAY, modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 11.sp, color = T3_GRAY)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_apps)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        val list = apps
        if (list == null) {
            Text(stringResource(R.string.loading_apps), fontSize = 12.sp, color = T3_GRAY)
        } else {
            val filtered = list.filter {
                query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
            Text(stringResource(R.string.fmt_n_apps, filtered.size), fontSize = 11.sp, color = T3_GRAY)
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.packageName }) { app ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    ) {
                        T3AppIcon(app.icon)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, fontSize = 13.sp, color = Color.White)
                            Text(
                                app.packageName + " - APK " +
                                    t3FormatBytes(if (app.sourceDir.isBlank()) 0L else File(app.sourceDir).length()) +
                                    if (app.splits.isNotEmpty()) " + ${app.splits.size} splits" else "",
                                fontSize = 10.sp, color = T3_GRAY
                            )
                            status[app.packageName]?.let {
                                Text(
                                    it, fontSize = 10.sp,
                                    color = if (it.startsWith("Failed")) T3_RED else T3_GREEN
                                )
                            }
                        }
                        T3Button(
                            if (busyPkg == app.packageName) tr(R.string.auto_copying) else tr(R.string.auto_back_up),
                            enabled = treeUri != null && busyPkg == null && app.sourceDir.isNotBlank()
                        ) { backUp(app) }
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------- Cache Hunter

private data class T3CacheEntry(
    val label: String,
    val packageName: String,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val icon: ImageBitmap?
)

@Composable
private fun T3CacheHunter() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(usageAccessGranted(context)) }
    var entries by remember { mutableStateOf<List<T3CacheEntry>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableStateOf(0) }

    fun scan() {
        granted = usageAccessGranted(context)
        if (!granted || scanning) return
        scanning = true
        scannedCount = 0
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                val apps = t3LoadApps(context)
                val out = ArrayList<T3CacheEntry>()
                for (app in apps) {
                    scannedCount++
                    try {
                        val stats = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.packageName, Process.myUserHandle())
                        out.add(T3CacheEntry(app.label, app.packageName, stats.appBytes, stats.dataBytes, stats.cacheBytes, app.icon))
                    } catch (e: Exception) { }
                }
                out.sortedByDescending { it.cacheBytes }
            }
            entries = result
            scanning = false
        }
    }

    LaunchedEffect(Unit) { scan() }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!granted) {
            Text(
                stringResource(R.string.cache_sizes_live_behind_android_s_usage_access_g),
                fontSize = 12.sp, color = T3_GRAY
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                T3Button(tr(R.string.grant_usage_access_3)) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }
                T3Button(tr(R.string.recheck)) { scan() }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                T3Button(if (scanning) tr(R.string.scanning) else tr(R.string.gd_rescan), enabled = !scanning) { scan() }
                if (scanning) {
                    Text(stringResource(R.string.fmt_checking_app, scannedCount), fontSize = 11.sp, color = T3_GRAY, modifier = Modifier.padding(top = 8.dp))
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            val list = entries
            if (list == null) {
                Text(if (scanning) tr(R.string.scanning) else tr(R.string.tf_no_results_yet), fontSize = 12.sp, color = T3_GRAY)
            } else {
                val totalCache = list.fold(0L) { acc, e -> acc + e.cacheBytes }
                Text(
                    stringResource(R.string.fmt_n_apps_cache, list.size, t3FormatBytes(totalCache)),
                    fontSize = 11.sp, color = T3_GRAY
                )
                Spacer(modifier = Modifier.height(6.dp))
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(list, key = { it.packageName }) { entry ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    try {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:" + entry.packageName)
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    } catch (e: Exception) { }
                                }
                                .padding(vertical = 6.dp)
                        ) {
                            T3AppIcon(entry.icon)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.label, fontSize = 13.sp, color = Color.White)
                                Text(entry.packageName, fontSize = 10.sp, color = T3_GRAY)
                                Text(
                                    stringResource(R.string.app) + t3FormatBytes(entry.appBytes) + " - Data " + t3FormatBytes(entry.dataBytes),
                                    fontSize = 10.sp, color = T3_GRAY
                                )
                            }
                            Text(
                                t3FormatBytes(entry.cacheBytes),
                                fontSize = 13.sp,
                                color = if (entry.cacheBytes > 100 * 1024 * 1024) T3_AMBER else Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------- New & Changed

@Composable
private fun T3NewChanged() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<T3App>?>(null) }
    val dateFmt = remember { localDateFormat("yMMMdjmm") }
    val weekMs = 7L * 24 * 60 * 60 * 1000

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            t3LoadApps(context).sortedByDescending { it.lastUpdate }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val list = apps
        if (list == null) {
            Text(stringResource(R.string.loading_apps), fontSize = 12.sp, color = T3_GRAY)
        } else {
            val now = System.currentTimeMillis()
            Text(stringResource(R.string.fmt_n_apps_newest, list.size), fontSize = 11.sp, color = T3_GRAY)
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(list, key = { it.packageName }) { app ->
                    val isNew = now - app.firstInstall in 0..weekMs
                    val isUpdated = !isNew && now - app.lastUpdate in 0..weekMs &&
                        app.lastUpdate > app.firstInstall + 60_000
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    ) {
                        T3AppIcon(app.icon)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(app.label, fontSize = 13.sp, color = Color.White, modifier = Modifier.weight(1f, fill = false))
                                if (isNew || isUpdated) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (isNew) tr(R.string.auto_new) else tr(R.string.auto_updated).uppercase(),
                                        fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                        color = if (isNew) T3_GREEN else T3_AMBER,
                                        modifier = Modifier
                                            .background(T3_PANEL, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(app.packageName, fontSize = 10.sp, color = T3_GRAY)
                            Text(
                                stringResource(R.string.installed) + dateFmt.format(Date(app.firstInstall)) +
                                    if (app.lastUpdate > app.firstInstall + 60_000) "\nUpdated " + dateFmt.format(Date(app.lastUpdate)) else "",
                                fontSize = 10.sp, color = T3_GRAY
                            )
                        }
                    }
                }
            }
        }
    }
}

// --------------------------------------------------------------- Battery Lab

private data class T3Batt(
    val level: Int,
    val health: String,
    val status: String,
    val plugged: String,
    val tempC: Float,
    val voltageMv: Int,
    val technology: String,
    val chargeCounterMah: Long,
    val currentMa: Long,
    val cycleCount: Int
)

private data class T3BattSnap(val time: Long, val level: Int, val tempTenths: Int, val status: String)

private fun t3ReadBattery(context: Context): T3Batt {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val intent = try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (e: Exception) { null }
    val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
        BatteryManager.BATTERY_HEALTH_GOOD -> tr(R.string.sv_good)
        BatteryManager.BATTERY_HEALTH_COLD -> tr(R.string.sv_cold)
        BatteryManager.BATTERY_HEALTH_DEAD -> tr(R.string.sv_dead)
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> tr(R.string.sv_overheat)
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> tr(R.string.sv_over_voltage_2)
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> tr(R.string.tf_unspecified_failure)
        else -> tr(R.string.sv_unknown)
    }
    val status = when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)) {
        BatteryManager.BATTERY_STATUS_CHARGING -> tr(R.string.sai2_charging)
        BatteryManager.BATTERY_STATUS_DISCHARGING -> tr(R.string.sai2_discharging)
        BatteryManager.BATTERY_STATUS_FULL -> tr(R.string.sai2_full)
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> tr(R.string.tf_not_charging)
        else -> tr(R.string.sv_unknown)
    }
    val plugged = when (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
        BatteryManager.BATTERY_PLUGGED_AC -> "AC"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> tr(R.string.tf2_wireless)
        BatteryManager.BATTERY_PLUGGED_DOCK -> tr(R.string.tf2_dock)
        0 -> tr(R.string.tf_on_battery)
        else -> tr(R.string.sov2_other)
    }
    val chargeCounterUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
    val currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val cycles = if (Build.VERSION.SDK_INT >= 34) {
        intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
    } else -1
    return T3Batt(
        level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
        health = health,
        status = status,
        plugged = plugged,
        tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10f,
        voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1,
        technology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "-",
        chargeCounterMah = if (chargeCounterUa > 0) chargeCounterUa / 1000 else -1,
        currentMa = if (currentUa != Long.MIN_VALUE) currentUa / 1000 else Long.MIN_VALUE,
        cycleCount = cycles
    )
}

private fun t3BatteryHistoryFile(context: Context) = File(context.filesDir, "battery_lab_history.json")

private fun t3LoadBatteryHistory(context: Context): List<T3BattSnap> {
    return try {
        val file = t3BatteryHistoryFile(context)
        if (!file.exists()) return emptyList()
        val arr = org.json.JSONArray(file.readText())
        val out = ArrayList<T3BattSnap>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(T3BattSnap(o.optLong("t"), o.optInt("lvl"), o.optInt("temp"), o.optString("st")))
        }
        out
    } catch (e: Exception) { emptyList() }
}

private fun t3AppendBatterySnapshot(context: Context, batt: T3Batt): List<T3BattSnap> {
    val existing = t3LoadBatteryHistory(context).toMutableList()
    val tempTenths = (batt.tempC * 10).toInt()
    existing.add(T3BattSnap(System.currentTimeMillis(), batt.level, tempTenths, batt.status))
    val capped = if (existing.size > 500) existing.drop(existing.size - 500) else existing
    try {
        val arr = org.json.JSONArray()
        for (s in capped) {
            val o = org.json.JSONObject()
            o.put("t", s.time)
            o.put("lvl", s.level)
            o.put("temp", s.tempTenths)
            o.put("st", s.status)
            arr.put(o)
        }
        t3BatteryHistoryFile(context).writeText(arr.toString())
    } catch (e: Exception) { }
    return capped
}

@Composable
private fun T3BatteryLab() {
    val context = LocalContext.current
    var batt by remember { mutableStateOf<T3Batt?>(null) }
    var history by remember { mutableStateOf<List<T3BattSnap>>(emptyList()) }
    val fmt = remember { localDateFormat("MMMdjmm") }

    LaunchedEffect(Unit) {
        val b = withContext(Dispatchers.IO) { t3ReadBattery(context) }
        batt = b
        history = withContext(Dispatchers.IO) { t3AppendBatterySnapshot(context, b) }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val b = batt
        if (b == null) {
            Text(stringResource(R.string.reading_battery), fontSize = 12.sp, color = T3_GRAY)
        } else {
            T3Row(tr(R.string.lbl_level), b.level.toString() + "%")
            T3Row(tr(R.string.lbl_status), b.status + " - " + b.plugged)
            T3Row(tr(R.string.lbl_health), b.health)
            T3Row(tr(R.string.lbl_temperature), String.format(Locale.US, "%.1f C", b.tempC))
            T3Row(tr(R.string.lbl_voltage), if (b.voltageMv > 0) "${b.voltageMv} mV" else "-")
            T3Row(tr(R.string.tf_technology), b.technology)
            T3Row(tr(R.string.tf_charge_counter), if (b.chargeCounterMah > 0) tr(R.string.tf_mah_remaining, b.chargeCounterMah) else tr(R.string.sv_not_exposed))
            T3Row(
                tr(R.string.tf_current_now),
                if (b.currentMa != Long.MIN_VALUE) "${b.currentMa} mA" else tr(R.string.sv_not_exposed)
            )
            T3Row(tr(R.string.tf_cycle_count), if (b.cycleCount >= 0) b.cycleCount.toString() else tr(R.string.tf_not_exposed_needs_android_14))
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(stringResource(R.string.snapshot_history), fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(
            tr(R.string.tfm_one_snapshot_is_added_each_time),
            fontSize = 11.sp, color = T3_GRAY
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (history.isEmpty()) {
            Text(stringResource(R.string.no_snapshots_yet), fontSize = 12.sp, color = T3_GRAY)
        } else {
            val temps = history.filter { it.tempTenths > 0 }.map { it.tempTenths }
            if (temps.isNotEmpty()) {
                Text(
                    stringResource(R.string.fmt_snapshots_temps, history.size,
                        String.format(Locale.US, "%.1f", temps.min() / 10f),
                        String.format(Locale.US, "%.1f", temps.max() / 10f),
                        String.format(Locale.US, "%.1f", temps.average() / 10f)),
                    fontSize = 11.sp, color = T3_GRAY
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            history.takeLast(30).reversed().forEach { snap ->
                Text(
                    fmt.format(Date(snap.time)) + " - " + snap.level + "% - " +
                        String.format(Locale.US, "%.1f", snap.tempTenths / 10f) + " C - " + snap.status,
                    fontSize = 11.sp, color = Color.White, fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Profiles

private data class T3Profile(
    val name: String,
    val brightness: Int,
    val timeoutMs: Int,
    val dnd: String
)

private const val T3_PROFILES_PREFS = "toolbox3_profiles"
private const val T3_PROFILES_KEY = "list"

private val T3_DND_LABELS get() = listOf(
    "all" to tr(R.string.tf4_off_everything_rings),
    "priority" to tr(R.string.tf4_priority_only),
    "alarms" to tr(R.string.tf4_alarms_only),
    "none" to tr(R.string.tf4_total_silence)
)

private fun t3DndToFilter(dnd: String): Int = when (dnd) {
    "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
    "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
    "none" -> NotificationManager.INTERRUPTION_FILTER_NONE
    else -> NotificationManager.INTERRUPTION_FILTER_ALL
}

private fun t3FilterToDnd(filter: Int): String = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
    NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
    NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
    else -> "all"
}

private fun t3LoadProfiles(context: Context): List<T3Profile> {
    return try {
        val raw = context.getSharedPreferences(T3_PROFILES_PREFS, Context.MODE_PRIVATE)
            .getString(T3_PROFILES_KEY, null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        val out = ArrayList<T3Profile>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(T3Profile(o.optString("name"), o.optInt("bri"), o.optInt("timeout"), o.optString("dnd", "all")))
        }
        out
    } catch (e: Exception) { emptyList() }
}

private fun t3SaveProfiles(context: Context, profiles: List<T3Profile>) {
    try {
        val arr = org.json.JSONArray()
        for (p in profiles) {
            val o = org.json.JSONObject()
            o.put("name", p.name)
            o.put("bri", p.brightness)
            o.put("timeout", p.timeoutMs)
            o.put("dnd", p.dnd)
            arr.put(o)
        }
        context.getSharedPreferences(T3_PROFILES_PREFS, Context.MODE_PRIVATE)
            .edit().putString(T3_PROFILES_KEY, arr.toString()).apply()
    } catch (e: Exception) { }
}

@Composable
private fun T3Profiles() {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(t3LoadProfiles(context)) }
    var newName by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val nm = remember { context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }
    var canWrite by remember { mutableStateOf(Settings.System.canWrite(context)) }
    var dndGranted by remember { mutableStateOf(nm.isNotificationPolicyAccessGranted) }

    fun currentProfile(name: String): T3Profile {
        val bri = try { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) } catch (e: Exception) { -1 }
        val timeout = try { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) } catch (e: Exception) { -1 }
        return T3Profile(name, bri, timeout, t3FilterToDnd(nm.currentInterruptionFilter))
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            tr(R.string.tfm_a_profile_stores_brightness_screen_timeout),
            fontSize = 11.sp, color = T3_GRAY
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!canWrite) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                T3Button(tr(R.string.tf_allow_settings_writes)) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.packageName))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }
                T3Button(tr(R.string.recheck)) {
                    canWrite = Settings.System.canWrite(context)
                    dndGranted = nm.isNotificationPolicyAccessGranted
                }
            }
            Text(stringResource(R.string.brightness_and_timeout_need_the_settings_write_a), fontSize = 11.sp, color = T3_AMBER)
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (!dndGranted) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                T3Button(tr(R.string.tf_allow_dnd_control)) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }
                T3Button(tr(R.string.recheck)) {
                    canWrite = Settings.System.canWrite(context)
                    dndGranted = nm.isNotificationPolicyAccessGranted
                }
            }
            Text(stringResource(R.string.do_not_disturb_needs_its_own_policy_access), fontSize = 11.sp, color = T3_AMBER)
            Spacer(modifier = Modifier.height(6.dp))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T3Button(tr(R.string.tf_wi_fi_panel)) {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        context.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                } catch (e: Exception) { }
            }
            T3Button(tr(R.string.tf_internet_panel)) {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        context.startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                } catch (e: Exception) { }
            }
            T3Button(tr(R.string.tf_bluetooth_settings)) {
                try {
                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.save_current_settings_as_a_profile), fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text(stringResource(R.string.profile_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        T3Button(tr(R.string.tf_save_current_settings), enabled = newName.isNotBlank()) {
            val p = currentProfile(newName.trim())
            profiles = profiles + p
            t3SaveProfiles(context, profiles)
            note = "Saved '${p.name}' - brightness ${p.brightness}, timeout ${p.timeoutMs / 1000}s, DND " +
                (T3_DND_LABELS.firstOrNull { it.first == p.dnd }?.second ?: p.dnd) + "."
            newName = ""
        }
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 11.sp, color = T3_GREEN)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (profiles.isEmpty()) {
            Text(stringResource(R.string.no_profiles_yet), fontSize = 12.sp, color = T3_GRAY)
        } else {
            profiles.forEach { profile ->
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(T3_PANEL, RoundedCornerShape(8.dp))
                        .padding(10.dp)
                ) {
                    Text(profile.name, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.brightness_2) + (if (profile.brightness >= 0) profile.brightness.toString() else "?") +
                            " - Timeout " + (if (profile.timeoutMs > 0) (profile.timeoutMs / 1000).toString() + "s" else "?") +
                            " - DND " + (T3_DND_LABELS.firstOrNull { it.first == profile.dnd }?.second ?: profile.dnd),
                        fontSize = 11.sp, color = T3_GRAY
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        T3Button(tr(R.string.apply)) {
                            val results = ArrayList<String>()
                            if (canWrite) {
                                try {
                                    if (profile.brightness in 0..255) {
                                        Settings.System.putInt(
                                            context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                                        )
                                        Settings.System.putInt(
                                            context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, profile.brightness
                                        )
                                        results.add(tr(R.string.tb3_brightness_set))
                                    }
                                    if (profile.timeoutMs > 0) {
                                        Settings.System.putInt(
                                            context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, profile.timeoutMs
                                        )
                                        results.add("timeout set")
                                    }
                                } catch (e: Exception) {
                                    results.add("settings write failed: ${e.message}")
                                }
                            } else {
                                results.add(tr(R.string.tb3_brightness_timeout_skipped_no_settings_write))
                            }
                            if (dndGranted) {
                                try {
                                    nm.setInterruptionFilter(t3DndToFilter(profile.dnd))
                                    results.add(tr(R.string.tb3_dnd_set))
                                } catch (e: Exception) {
                                    results.add(tr(R.string.tb3_dnd_failed, e.message))
                                }
                            } else {
                                results.add(tr(R.string.tb3_dnd_skipped_no_policy_access))
                            }
                            note = "Applied '${profile.name}': " + results.joinToString("; ") + "."
                        }
                        T3Button(tr(R.string.delete)) {
                            profiles = profiles - profile
                            t3SaveProfiles(context, profiles)
                            note = tr(R.string.tf_deleted, profile.name)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

// --------------------------------------------------------- Notification Vault

@Composable
private fun T3NotificationVault() {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<CaughtNotification>>(emptyList()) }
    var granted by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val fmt = remember { localDateFormat("MMMdjmm") }

    fun refresh() {
        items = NotificationCatcherStore.list(context)
        granted = try {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
            flat.contains(context.packageName)
        } catch (e: Exception) { false }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            tr(R.string.tfm_kept_on_this_phone_by_sovereign),
            fontSize = 11.sp, color = T3_GRAY
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (!granted) {
            Text(
                stringResource(R.string.notification_access_is_not_granted_yet_so_the_ca),
                fontSize = 12.sp, color = T3_AMBER
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                T3Button(tr(R.string.grant_notification_access)) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }
                T3Button(tr(R.string.recheck)) { refresh() }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_the_vault)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T3Button(tr(R.string.refresh)) { refresh() }
            if (items.isNotEmpty()) {
                T3Button(tr(R.string.tf_clear_all)) {
                    NotificationCatcherStore.clear(context)
                    refresh()
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        val shown = if (query.isBlank()) items else items.filter { item ->
            val q = query.trim().lowercase()
            item.appLabel.lowercase().contains(q) || item.title.lowercase().contains(q) ||
                item.text.lowercase().contains(q) || item.packageName.lowercase().contains(q)
        }
        Text(stringResource(R.string.fmt_n_of_m_kept, shown.size, items.size), fontSize = 11.sp, color = T3_GRAY)
        Spacer(modifier = Modifier.height(6.dp))
        if (shown.isEmpty()) {
            Text(
                if (items.isEmpty()) tr(R.string.tf_nothing_in_the_vault_yet) else tr(R.string.tf_nothing_kept_matches_that_search),
                fontSize = 12.sp, color = T3_GRAY
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(shown) { item ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.appLabel, color = T3_GREEN, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(fmt.format(Date(item.time)), color = T3_GRAY, fontSize = 11.sp)
                        }
                        if (item.title.isNotEmpty()) {
                            Text(item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        if (item.text.isNotEmpty()) {
                            Text(item.text, color = Color(0xFFD1D5DB), fontSize = 12.sp, maxLines = 3)
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------ Proving Ground

private const val T3_BENCH_PREFS = "toolbox3_bench"

@Composable
private fun T3ProvingGround() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var cpuResult by remember {
        mutableStateOf(context.getSharedPreferences(T3_BENCH_PREFS, Context.MODE_PRIVATE).getString("cpu", null))
    }
    var storageResult by remember {
        mutableStateOf(context.getSharedPreferences(T3_BENCH_PREFS, Context.MODE_PRIVATE).getString("storage", null))
    }
    var lastWhen by remember {
        mutableStateOf(context.getSharedPreferences(T3_BENCH_PREFS, Context.MODE_PRIVATE).getString("when", null))
    }
    val fmt = remember { localDateFormat("MMMdjmm") }

    fun persist() {
        context.getSharedPreferences(T3_BENCH_PREFS, Context.MODE_PRIVATE).edit()
            .putString("cpu", cpuResult)
            .putString("storage", storageResult)
            .putString("when", lastWhen)
            .apply()
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            tr(R.string.tfm_quick_numbers_for_comparing_roms_and),
            fontSize = 11.sp, color = T3_GRAY
        )
        Spacer(modifier = Modifier.height(10.dp))
        T3Button(if (running) tr(R.string.fp_running_ellipsis) else tr(R.string.tf_run_cpu_test), enabled = !running) {
            running = true
            scope.launch {
                val text = withContext(Dispatchers.Default) {
                    try {
                        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                        val perCore = 25_000
                        val block = ByteArray(4096) { (it % 251).toByte() }
                        val start = System.nanoTime()
                        val jobs = (0 until cores).map {
                            async {
                                val md = MessageDigest.getInstance("SHA-256")
                                var data = block
                                var n = 0
                                while (n < perCore) {
                                    data = md.digest(data)
                                    n++
                                }
                                data.size
                            }
                        }
                        jobs.awaitAll()
                        val ms = (System.nanoTime() - start) / 1_000_000
                        val ops = cores.toLong() * perCore
                        val opsPerSec = if (ms > 0) ops * 1000 / ms else 0
                        val mbPerSec = if (ms > 0) (ops * 4096.0 / 1_048_576.0) / (ms / 1000.0) else 0.0
                        "CPU: $ops SHA-256 rounds on $cores cores in $ms ms - " +
                            String.format(Locale.US, "%,d", opsPerSec) + " hashes/s (" +
                            String.format(Locale.US, "%.0f", mbPerSec) + " MB/s hashed)"
                    } catch (e: Exception) {
                        tr(R.string.tf_cpu_test_failed, e.message)
                    }
                }
                cpuResult = text
                lastWhen = fmt.format(Date())
                persist()
                running = false
            }
        }
        cpuResult?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 12.sp, color = Color.White)
        }
        Spacer(modifier = Modifier.height(12.dp))
        T3Button(if (running) tr(R.string.fp_running_ellipsis) else tr(R.string.tf_run_storage_test), enabled = !running) {
            running = true
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    val file = File(context.cacheDir, "proving_ground_test.bin")
                    try {
                        val totalBytes = 64L * 1024 * 1024
                        val chunk = ByteArray(1024 * 1024) { (it % 253).toByte() }
                        var start = System.nanoTime()
                        FileOutputStream(file).use { out ->
                            var written = 0L
                            while (written < totalBytes) {
                                out.write(chunk)
                                written += chunk.size
                            }
                            out.flush()
                            out.fd.sync()
                        }
                        val writeMs = (System.nanoTime() - start) / 1_000_000
                        start = System.nanoTime()
                        var read = 0L
                        FileInputStream(file).use { input ->
                            val buf = ByteArray(1024 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                read += n
                            }
                        }
                        val readMs = (System.nanoTime() - start) / 1_000_000
                        val writeMbps = if (writeMs > 0) (totalBytes / 1_048_576.0) / (writeMs / 1000.0) else 0.0
                        val readMbps = if (readMs > 0) (read / 1_048_576.0) / (readMs / 1000.0) else 0.0
                        "Storage: wrote 64 MB in $writeMs ms (" + String.format(Locale.US, "%.1f", writeMbps) +
                            " MB/s), read back in $readMs ms (" + String.format(Locale.US, "%.1f", readMbps) +
                            " MB/s). Test file deleted."
                    } catch (e: Exception) {
                        tr(R.string.tf_storage_test_failed, e.message)
                    } finally {
                        try { file.delete() } catch (e: Exception) { }
                    }
                }
                storageResult = text
                lastWhen = fmt.format(Date())
                persist()
                running = false
            }
        }
        storageResult?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 12.sp, color = Color.White)
        }
        lastWhen?.let {
            Spacer(modifier = Modifier.height(10.dp))
            Text(stringResource(R.string.fmt_last_run_kept, it), fontSize = 11.sp, color = T3_GRAY)
        }
    }
}

// -------------------------------------------------------------- Live Logcat

private fun t3MergeLogLines(prevAll: List<String>, fresh: List<String>): List<String> {
    if (prevAll.isEmpty()) return fresh
    if (fresh.isEmpty()) return prevAll
    val maxK = minOf(60, minOf(prevAll.size, fresh.size))
    var k = 0
    for (cand in maxK downTo 1) {
        if (prevAll.takeLast(cand) == fresh.take(cand)) { k = cand; break }
    }
    val merged = prevAll + fresh.drop(k)
    return if (merged.size > 800) merged.drop(merged.size - 800) else merged
}

@Composable
private fun T3LiveLogcat() {
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var filter by remember { mutableStateOf("") }
    var auto by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableStateOf(0) }

    LaunchedEffect(auto, generation) {
        if (!auto) return@LaunchedEffect
        while (true) {
            val out = try { RootShell.executeWithErr("logcat -d -t 200") }
                catch (e: Exception) { "Error: ${e.message}" }
            if (out.startsWith("Error")) {
                note = out
            } else {
                note = null
                val fresh = if (out.isBlank()) emptyList() else out.lines()
                lines = t3MergeLogLines(lines, fresh)
            }
            delay(2000)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.foxlink_lane) + t3LaneText(),
            fontSize = 12.sp,
            color = if (FoxlinkLane.isConnected()) T3_GREEN else T3_AMBER
        )
        Text(
            tr(R.string.tfm_auto_refreshing_this_polls_logcat_every),
            fontSize = 11.sp, color = T3_GRAY
        )
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 11.sp, color = T3_RED)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            label = { Text(stringResource(R.string.filter_lines)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T3Button(if (auto) tr(R.string.tf_pause) else tr(R.string.resume)) { auto = !auto }
            T3Button(tr(R.string.tf_clear_view)) {
                lines = emptyList()
                generation++
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        val shown = remember(lines, filter) {
            if (filter.isBlank()) lines else lines.filter { it.contains(filter, ignoreCase = true) }
        }
        if (shown.isEmpty()) {
            Text(
                if (lines.isEmpty()) tr(R.string.tf_waiting_for_log_lines) else tr(R.string.tf_no_lines_match_the_filter),
                fontSize = 12.sp, color = T3_GRAY
            )
        } else {
            Text(
                stringResource(R.string.fmt_n_lines, shown.size) + (if (auto) stringResource(R.string.fmt_refreshing) else stringResource(R.string.fmt_paused)),
                fontSize = 11.sp, color = T3_GRAY
            )
            Spacer(modifier = Modifier.height(4.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(shown) { line ->
                    Text(line, fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
