package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
// Toolbox (Dec 3, 2026, overnight build): seven app-layer tools in one hub.
// Five ride pure Android APIs (no permissions beyond what each API needs);
// two ride the existing graduated executor (RootShell: daemon when rooted,
// Foxlink lane as the adb shell user otherwise) exactly like the Foxlink
// Tools Terminal does. No new exec plumbing, no root/daemon code touched.
//
//   Device Health  - battery / storage / RAM / uptime / thermal dashboard
//   App Explorer   - installed apps: size, version, install date, actions
//   Sensor Explorer- every sensor on the device, with live readings
//   Network Doctor - interfaces, Wi-Fi, transport, DNS + gateway checks
//   Media Stats    - MediaStore counts/bytes + the 10 largest media files
//   Log Viewer     - logcat through the lane, with filter + save
//   Capture        - screenshot / 10s screen record through the lane
//
// Entry point: the "Toolbox" button inside Stage3ShizukuCard opens
// ToolboxScreen in a full-screen dialog, next to the Foxlink Tools button.

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.content.ContextCompat
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val TB_BG = Color(0xFF17171D)
private val TB_PANEL = Color(0xFF2A2A35)
private val TB_GRAY = Color(0xFF9CA3AF)
private val TB_AMBER = Color(0xFFF59E0B)
private val TB_GREEN = Color(0xFF4ADE80)
private val TB_RED = Color(0xFFF87171)

private data class TbTool(val name: String, val blurb: String)

private val TB_TOOLS get() = listOf(
    TbTool(tr(R.string.tf2_device_health), tr(R.string.tf2_battery_storage_memory_uptime_and_thermal)),
    TbTool(tr(R.string.tf2_app_explorer), tr(R.string.tf2_browse_installed_apps_sizes_versions_install)),
    TbTool(tr(R.string.tf2_sensor_explorer), tr(R.string.tf2_every_sensor_on_the_device_with)),
    TbTool(tr(R.string.tf2_network_doctor), tr(R.string.tf2_interfaces_wi_fi_transport_dns_and)),
    TbTool(tr(R.string.tf2_media_stats), tr(R.string.tf2_how_much_media_is_on_this)),
    TbTool(tr(R.string.tf2_log_viewer), tr(R.string.tf2_read_the_device_log_through_the)),
    TbTool(tr(R.string.tf2_capture), tr(R.string.tf2_screenshots_and_screen_recordings_through_the))
)

@Composable
private fun TbButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = TB_PANEL),
        shape = RoundedCornerShape(8.dp)
    ) { Text(text, fontSize = 12.sp, color = Color.White) }
}

@Composable
private fun TbRow(label: String, value: String, valueColor: Color = Color.White) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    ) {
        Text(label, fontSize = 12.sp, color = TB_GRAY, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.sp, color = valueColor, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "-"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", v, units[i])
}

private fun laneStatusText(): String = when {
    FoxlinkLane.isConnected() -> tr(R.string.sv_connected)
    FoxlinkLane.hasEndpoint() -> tr(R.string.fz_endpoint_known_not_connected)
    else -> tr(R.string.fz_not_connected)
}

@Composable
fun ToolboxScreen(onBack: () -> Unit) {
    var section by remember { mutableStateOf(-1) }
    Surface(color = TB_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TbButton(if (section >= 0) tr(R.string.nav_tools) else tr(R.string.back_2)) {
                    if (section >= 0) section = -1 else onBack()
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        if (section >= 0) TB_TOOLS[section].name else tr(R.string.toolbox),
                        fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White
                    )
                    Text(
                        if (section >= 0) TB_TOOLS[section].blurb else tr(R.string.tf_seven_everyday_tools_no_extra_apps),
                        fontSize = 11.sp, color = TB_GRAY
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            when (section) {
                -1 -> Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    TB_TOOLS.forEachIndexed { i, tool ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(TB_PANEL, RoundedCornerShape(8.dp))
                                .clickable { section = i }
                                .padding(12.dp)
                        ) {
                            Text(tool.name, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(tool.blurb, fontSize = 11.sp, color = TB_GRAY)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                0 -> TbHealth()
                1 -> TbAppExplorer()
                2 -> TbSensors()
                3 -> TbNetworkDoctor()
                4 -> TbMediaStats()
                5 -> TbLogViewer()
                else -> TbCapture()
            }
        }
    }
}

// ------------------------------------------------------------ Device Health

private data class HealthData(
    val batteryLevel: Int,
    val batteryTempC: Float,
    val batteryVoltageMv: Int,
    val batteryHealth: String,
    val batteryStatus: String,
    val batteryPlugged: String,
    val storageTotal: Long,
    val storageFree: Long,
    val ramTotal: Long,
    val ramAvail: Long,
    val lowMemory: Boolean,
    val uptimeText: String,
    val thermalText: String
)

private fun readHealth(context: Context): HealthData {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val intent = try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (e: Exception) { null }
    val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10f
    val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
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
    val stat = StatFs(Environment.getDataDirectory().absolutePath)
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mi = ActivityManager.MemoryInfo()
    am.getMemoryInfo(mi)
    val upMs = SystemClock.elapsedRealtime()
    val days = upMs / 86_400_000
    val hours = (upMs % 86_400_000) / 3_600_000
    val mins = (upMs % 3_600_000) / 60_000
    val uptime = buildString {
        if (days > 0) append("${days}d ")
        append("${hours}h ${mins}m")
    }
    val thermal = if (Build.VERSION.SDK_INT >= 29) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> tr(R.string.none)
            PowerManager.THERMAL_STATUS_LIGHT -> tr(R.string.tf2_light)
            PowerManager.THERMAL_STATUS_MODERATE -> tr(R.string.tf2_moderate)
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
            else -> tr(R.string.sv_unknown)
        }
    } else tr(R.string.tf_unavailable_needs_android_10)
    return HealthData(
        batteryLevel = level,
        batteryTempC = tempC,
        batteryVoltageMv = voltage,
        batteryHealth = health,
        batteryStatus = status,
        batteryPlugged = plugged,
        storageTotal = stat.totalBytes,
        storageFree = stat.availableBytes,
        ramTotal = mi.totalMem,
        ramAvail = mi.availMem,
        lowMemory = mi.lowMemory,
        uptimeText = uptime,
        thermalText = thermal
    )
}

@Composable
private fun TbHealth() {
    val context = LocalContext.current
    var data by remember { mutableStateOf<HealthData?>(null) }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        data = withContext(Dispatchers.IO) { try { readHealth(context) } catch (e: Exception) { null } }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val d = data
        if (d == null) {
            Text(stringResource(R.string.reading_device_health), fontSize = 12.sp, color = TB_GRAY)
        } else {
            Text(stringResource(R.string.battery), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            TbRow(tr(R.string.lbl_level), if (d.batteryLevel >= 0) "${d.batteryLevel}%" else "-")
            TbRow(tr(R.string.lbl_status), d.batteryStatus)
            TbRow(tr(R.string.tf_power_source), d.batteryPlugged)
            TbRow(tr(R.string.lbl_health), d.batteryHealth)
            TbRow(tr(R.string.lbl_temperature), if (d.batteryTempC >= 0) String.format(Locale.US, "%.1f C", d.batteryTempC) else "-")
            TbRow(tr(R.string.lbl_voltage), if (d.batteryVoltageMv > 0) String.format(Locale.US, "%.2f V", d.batteryVoltageMv / 1000f) else "-")
            Spacer(modifier = Modifier.height(12.dp))
            Text(stringResource(R.string.storage_internal), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            TbRow(tr(R.string.tf_total), formatBytes(d.storageTotal))
            TbRow(tr(R.string.sov2_free), formatBytes(d.storageFree))
            TbRow(tr(R.string.tf_used), formatBytes(d.storageTotal - d.storageFree))
            Spacer(modifier = Modifier.height(12.dp))
            Text(stringResource(R.string.memory_ram), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            TbRow(tr(R.string.tf_total), formatBytes(d.ramTotal))
            TbRow(tr(R.string.tf_available), formatBytes(d.ramAvail))
            TbRow(tr(R.string.tf_low_memory), if (d.lowMemory) tr(R.string.yes) else tr(R.string.st_no), if (d.lowMemory) TB_RED else Color.White)
            Spacer(modifier = Modifier.height(12.dp))
            Text(stringResource(R.string.system), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            TbRow(tr(R.string.lbl_uptime), d.uptimeText)
            TbRow(
                tr(R.string.lbl_thermal_status), d.thermalText,
                if (d.thermalText == "Severe" || d.thermalText == "Critical" ||
                    d.thermalText == "Emergency" || d.thermalText == "Shutdown") TB_RED else Color.White
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        TbButton(tr(R.string.refresh)) { tick++ }
    }
}

// ------------------------------------------------------------- App Explorer

private data class AppEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val apkSize: Long,
    val firstInstall: Long,
    val icon: ImageBitmap?
)

private enum class AppSort { NAME, SIZE, NEWEST }

private fun loadAppEntries(context: Context): List<AppEntry> {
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
        val iconBmp = try {
            val drawable = pm.getApplicationIcon(pi.packageName)
            val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, 72, 72)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        } catch (e: Exception) { null }
        AppEntry(
            label = if (ai != null) {
                try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pi.packageName }
            } else pi.packageName,
            packageName = pi.packageName,
            versionName = pi.versionName ?: "-",
            versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                else @Suppress("DEPRECATION") pi.versionCode.toLong(),
            apkSize = if (ai != null) try { File(ai.sourceDir).length() } catch (e: Exception) { 0L } else 0L,
            firstInstall = pi.firstInstallTime,
            icon = iconBmp
        )
    }
}

@Composable
private fun TbAppExplorer() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(AppSort.NAME) }
    var selected by remember { mutableStateOf<String?>(null) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadAppEntries(context) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_apps)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(AppSort.NAME to tr(R.string.tf2_name), AppSort.SIZE to tr(R.string.tf_size), AppSort.NEWEST to tr(R.string.tf2_newest)).forEach { (mode, label) ->
                Button(
                    onClick = { sort = mode },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (sort == mode) Color(0xFF3D3D4D) else TB_PANEL
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(label, fontSize = 11.sp, color = if (sort == mode) Color.White else TB_GRAY) }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        val list = apps
        if (list == null) {
            Text(stringResource(R.string.loading_apps), fontSize = 12.sp, color = TB_GRAY)
        } else {
            val filtered = list.filter {
                query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
            val sorted = when (sort) {
                AppSort.NAME -> filtered.sortedBy { it.label.lowercase() }
                AppSort.SIZE -> filtered.sortedByDescending { it.apkSize }
                AppSort.NEWEST -> filtered.sortedByDescending { it.firstInstall }
            }
            Text(stringResource(R.string.fmt_n_apps, sorted.size), fontSize = 11.sp, color = TB_GRAY)
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(sorted, key = { it.packageName }) { app ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { selected = if (selected == app.packageName) null else app.packageName }
                            .padding(vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.size(36.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, fontSize = 13.sp, color = Color.White)
                                Text(app.packageName, fontSize = 10.sp, color = TB_GRAY)
                                Text(
                                    "v${app.versionName} (${app.versionCode}) - ${formatBytes(app.apkSize)} - installed ${dateFmt.format(Date(app.firstInstall))}",
                                    fontSize = 10.sp, color = TB_GRAY
                                )
                            }
                        }
                        if (selected == app.packageName) {
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TbButton(tr(R.string.gd_app_settings)) {
                                    try {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${app.packageName}")
                                            )
                                        )
                                    } catch (e: Exception) { }
                                }
                                TbButton(tr(R.string.gd_uninstall)) {
                                    try {
                                        context.startActivity(
                                            Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
                                        )
                                    } catch (e: Exception) { }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------- Sensor Explorer

@Composable
private fun TbSensors() {
    val context = LocalContext.current
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val sensors = remember { sensorManager.getSensorList(Sensor.TYPE_ALL).sortedBy { it.name } }
    var selected by remember { mutableStateOf<Sensor?>(null) }
    val sel = selected

    if (sel == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(stringResource(R.string.fmt_n_sensors, sensors.size),
                fontSize = 11.sp, color = TB_GRAY)
            Spacer(modifier = Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(sensors) { sensor ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { selected = sensor }
                            .padding(vertical = 7.dp)
                    ) {
                        Text(sensor.name, fontSize = 13.sp, color = Color.White)
                        Text("${sensor.vendor} - ${sensor.stringType}", fontSize = 10.sp, color = TB_GRAY)
                    }
                }
            }
        }
    } else {
        var values by remember(sel) { mutableStateOf<List<Float>>(emptyList()) }
        var accuracy by remember(sel) { mutableStateOf(-1) }
        DisposableEffect(sel) {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    values = event.values.toList()
                }
                override fun onAccuracyChanged(sensor: Sensor?, acc: Int) {
                    accuracy = acc
                }
            }
            sensorManager.registerListener(listener, sel, SensorManager.SENSOR_DELAY_UI)
            onDispose { sensorManager.unregisterListener(listener) }
        }
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            TbButton(tr(R.string.tf_all_sensors)) { selected = null }
            Spacer(modifier = Modifier.height(10.dp))
            Text(sel.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
            Text(sel.stringType, fontSize = 11.sp, color = TB_GRAY)
            Spacer(modifier = Modifier.height(10.dp))
            TbRow(tr(R.string.tf_vendor), sel.vendor)
            TbRow(tr(R.string.type), sel.type.toString())
            TbRow(tr(R.string.tf_power), String.format(Locale.US, "%.3f mA", sel.power))
            TbRow(tr(R.string.tf_resolution), sel.resolution.toString())
            TbRow(tr(R.string.tf_max_range), sel.maximumRange.toString())
            TbRow(tr(R.string.tf_accuracy_live), if (accuracy < 0) tr(R.string.tf_no_report_yet) else accuracy.toString())
            Spacer(modifier = Modifier.height(12.dp))
            Text(stringResource(R.string.live_values), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            Spacer(modifier = Modifier.height(4.dp))
            if (values.isEmpty()) {
                Text(stringResource(R.string.waiting_for_the_first_reading), fontSize = 12.sp, color = TB_GRAY)
            } else {
                values.forEachIndexed { i, v ->
                    Text(
                        "[$i] " + String.format(Locale.US, "%.4f", v),
                        fontSize = 13.sp, color = TB_GREEN, fontFamily = FontFamily.Monospace
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.the_listener_is_registered_only_while_this_view),
                fontSize = 11.sp, color = TB_GRAY)
        }
    }
}

// ------------------------------------------------------------ Network Doctor

private data class IfaceInfo(val name: String, val up: Boolean, val addresses: List<String>)

private fun readInterfaces(): List<IfaceInfo> {
    return try {
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
        ifaces.map { ni ->
            val addrs = try {
                ni.inetAddresses.toList().map { addr ->
                    val host = addr.hostAddress ?: "?"
                    if (host.contains(":")) "IPv6 $host" else "IPv4 $host"
                }
            } catch (e: Exception) { emptyList() }
            IfaceInfo(
                name = ni.displayName ?: ni.name,
                up = try { ni.isUp } catch (e: Exception) { false },
                addresses = addrs
            )
        }.filter { it.addresses.isNotEmpty() || it.up }
    } catch (e: Exception) { emptyList() }
}

private fun intToIpv4(ip: Int): String =
    listOf(ip and 0xFF, (ip shr 8) and 0xFF, (ip shr 16) and 0xFF, (ip shr 24) and 0xFF)
        .joinToString(".")

@Composable
private fun TbNetworkDoctor() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var dnsResults by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var gatewayResult by remember { mutableStateOf(tr(R.string.st_not_checked_yet)) }
    var checking by remember { mutableStateOf(false) }

    val interfaces = remember(tick) { readInterfaces() }
    val cm = remember { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    val wm = remember { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager }

    val capsInfo = remember(tick) {
        try {
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            if (caps == null) {
                tr(R.string.tf_no_active_network)
            } else {
                val transports = listOf(
                    NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi",
                    NetworkCapabilities.TRANSPORT_CELLULAR to tr(R.string.tf2_cellular),
                    NetworkCapabilities.TRANSPORT_ETHERNET to tr(R.string.tf2_ethernet),
                    NetworkCapabilities.TRANSPORT_VPN to "VPN",
                    NetworkCapabilities.TRANSPORT_BLUETOOTH to tr(R.string.tw_bluetooth)
                ).filter { caps.hasTransport(it.first) }.map { it.second }
                buildString {
                    append("Transport: ").append(if (transports.isEmpty()) tr(R.string.sv_unknown) else transports.joinToString(", "))
                    append("\n" + tr(R.string.auto_internet_capability) + " ").append(if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) tr(R.string.yes) else tr(R.string.st_no))
                    append("\n" + tr(R.string.auto_validated_internet) + " ").append(if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) tr(R.string.yes) else tr(R.string.st_no))
                    append("\n" + tr(R.string.auto_bandwidth_down_kbps_up_kbps, caps.linkDownstreamBandwidthKbps, caps.linkUpstreamBandwidthKbps))
                }
            }
        } catch (e: Exception) { "Unavailable: ${e.message}" }
    }

    val wifiInfo = remember(tick) {
        try {
            @Suppress("DEPRECATION")
            val info = wm.connectionInfo
            if (info == null || info.networkId == -1 && info.bssid == null) {
                tr(R.string.tf_wi_fi_not_connected)
            } else {
                val rawSsid = info.ssid?.trim('"') ?: ""
                val ssid = when {
                    rawSsid.isBlank() || rawSsid == "<unknown ssid>" ->
                        tr(R.string.tf_unavailable_android_hides_the_ssid_without)
                    else -> rawSsid
                }
                buildString {
                    append("SSID: ").append(ssid)
                    append("\n" + tr(R.string.auto_link_speed) + " ").append(if (info.linkSpeed > 0) "${info.linkSpeed} Mbps" else tr(R.string.sv_unknown))
                    if (Build.VERSION.SDK_INT >= 21) {
                        append("\nFrequency: ").append(if (info.frequency > 0) "${info.frequency} MHz" else tr(R.string.sv_unknown))
                    }
                    append("\n" + tr(R.string.auto_ip_address) + " ").append(if (info.ipAddress != 0) intToIpv4(info.ipAddress) else "Unknown")
                }
            }
        } catch (e: Exception) { "Unavailable: ${e.message}" }
    }

    val gatewayIp = remember(tick) {
        try {
            val network = cm.activeNetwork
            val lp = if (network != null) cm.getLinkProperties(network) else null
            val fromRoutes = if (Build.VERSION.SDK_INT >= 31) {
                try {
                    lp?.routes?.firstOrNull { route ->
                        route.gateway != null &&
                            route.destination.prefixLength == 0 &&
                            route.destination.address.isAnyLocalAddress
                    }?.gateway?.hostAddress
                } catch (t: Throwable) { null }
            } else null
            fromRoutes ?: try {
                @Suppress("DEPRECATION")
                val dhcp = wm.dhcpInfo
                if (dhcp != null && dhcp.gateway != 0) intToIpv4(dhcp.gateway) else null
            } catch (e: Exception) { null }
        } catch (e: Exception) { null }
    }

    val dnsServers = remember(tick) {
        try {
            val network = cm.activeNetwork
            val lp = if (network != null) cm.getLinkProperties(network) else null
            lp?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    fun runChecks() {
        if (checking) return
        checking = true
        dnsResults = emptyList()
        gatewayResult = tr(R.string.checking)
    }

    LaunchedEffect(tick) {
        if (tick > 0) runChecks()
    }

    LaunchedEffect(checking) {
        if (!checking) return@LaunchedEffect
        val hosts = listOf("dns.google", "one.one.one.one")
        val results = withContext(Dispatchers.IO) {
            hosts.map { host ->
                val resolved = withTimeoutOrNull(4000) {
                    try { InetAddress.getByName(host).hostAddress } catch (e: Exception) { null }
                }
                host to (resolved ?: tr(R.string.tb_failed_to_resolve))
            }
        }
        dnsResults = results
        val gw = gatewayIp
        gatewayResult = withContext(Dispatchers.IO) {
            if (gw == null) tr(R.string.auto_no_gateway_found) else {
                val ok = withTimeoutOrNull(4000) {
                    try { InetAddress.getByName(gw).isReachable(2000) } catch (e: Exception) { false }
                } ?: false
                "$gw - " + if (ok) tr(R.string.st_reachable) else tr(R.string.tf_no_reply)
            }
        }
        checking = false
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.active_network), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(capsInfo, fontSize = 12.sp, color = Color.White)
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.wi_fi), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(wifiInfo, fontSize = 12.sp, color = Color.White)
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.dns_servers), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(if (dnsServers.isEmpty()) tr(R.string.tf_none_reported) else dnsServers.joinToString(", "),
            fontSize = 12.sp, color = Color.White)
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.interfaces), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        if (interfaces.isEmpty()) {
            Text(stringResource(R.string.no_interfaces_found), fontSize = 12.sp, color = TB_GRAY)
        }
        interfaces.forEach { iface ->
            Text(
                "${iface.name} - ${if (iface.up) "up" else "down"}",
                fontSize = 12.sp, color = Color.White, fontFamily = FontFamily.Monospace
            )
            iface.addresses.forEach { addr ->
                Text("   $addr", fontSize = 11.sp, color = TB_GRAY, fontFamily = FontFamily.Monospace)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.live_checks), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        if (dnsResults.isEmpty()) {
            Text(if (checking) tr(R.string.auto_resolving) else tr(R.string.tf_not_run_yet_tap_refresh_checks),
                fontSize = 12.sp, color = TB_GRAY)
        } else {
            dnsResults.forEach { (host, result) ->
                Text(
                    "$host -> $result", fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = if (result.startsWith("Failed")) TB_RED else TB_GREEN
                )
            }
        }
        Text(stringResource(R.string.fmt_gateway, gatewayResult), fontSize = 12.sp, color = Color.White)
        Spacer(modifier = Modifier.height(12.dp))
        TbButton(if (checking) tr(R.string.checking) else tr(R.string.tf_refresh_checks), enabled = !checking) { tick++ }
    }
}

// --------------------------------------------------------------- Media Stats

private data class MediaTypeStat(val count: Int, val bytes: Long)
private data class MediaFileEntry(val name: String, val bytes: Long, val mime: String)
private data class MediaStatsData(
    val images: MediaTypeStat,
    val videos: MediaTypeStat,
    val audio: MediaTypeStat,
    val largest: List<MediaFileEntry>
)

private fun mediaPermissionsForSdk(): List<String> =
    if (Build.VERSION.SDK_INT >= 33) listOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO
    ) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)

private fun hasMediaAccess(context: Context): Boolean {
    fun granted(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= 33) {
        granted(Manifest.permission.READ_MEDIA_IMAGES) ||
            granted(Manifest.permission.READ_MEDIA_VIDEO) ||
            granted(Manifest.permission.READ_MEDIA_AUDIO) ||
            (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    } else {
        granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private fun queryMediaType(context: Context, uri: Uri): MediaTypeStat {
    var count = 0
    var bytes = 0L
    try {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            while (cursor.moveToNext()) {
                count++
                if (idx >= 0 && !cursor.isNull(idx)) bytes += cursor.getLong(idx)
            }
        }
    } catch (e: Exception) { }
    return MediaTypeStat(count, bytes)
}

private fun queryMediaStats(context: Context): MediaStatsData {
    val images = queryMediaType(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    val videos = queryMediaType(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
    val audio = queryMediaType(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
    val largest = ArrayList<MediaFileEntry>()
    try {
        val filesUri = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            filesUri,
            arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.MIME_TYPE
            ),
            null, null, MediaStore.MediaColumns.SIZE + " DESC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
            while (cursor.moveToNext() && largest.size < 10) {
                largest.add(
                    MediaFileEntry(
                        name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: tr(R.string.auto_unnamed) else tr(R.string.auto_unnamed),
                        bytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L,
                        mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    )
                )
            }
        }
    } catch (e: Exception) { }
    return MediaStatsData(images, videos, audio, largest)
}

@Composable
private fun TbMediaStats() {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(hasMediaAccess(context)) }
    var stats by remember { mutableStateOf<MediaStatsData?>(null) }
    var loading by remember { mutableStateOf(false) }

    val requester = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { hasAccess = hasMediaAccess(context) }

    LaunchedEffect(hasAccess) {
        if (hasAccess) {
            loading = true
            stats = withContext(Dispatchers.IO) { try { queryMediaStats(context) } catch (e: Exception) { null } }
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (!hasAccess) {
            Text(
                stringResource(R.string.media_stats_needs_permission_to_read_the_media_l),
                fontSize = 12.sp, color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))
            TbButton(tr(R.string.tf_grant_media_permission)) {
                requester.launch(mediaPermissionsForSdk().toTypedArray())
            }
        } else {
            val s = stats
            if (loading || s == null) {
                Text(stringResource(R.string.counting_media), fontSize = 12.sp, color = TB_GRAY)
            } else {
                Text(stringResource(R.string.library_totals), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                Spacer(modifier = Modifier.height(4.dp))
                TbRow(tr(R.string.tf_images), tr(R.string.auto_files, s.images.count, formatBytes(s.images.bytes)))
                TbRow(tr(R.string.tf_videos), tr(R.string.auto_files, s.videos.count, formatBytes(s.videos.bytes)))
                TbRow(tr(R.string.tf_audio), tr(R.string.auto_files, s.audio.count, formatBytes(s.audio.bytes)))
                TbRow(
                    tr(R.string.tf_all_media),
                    (tr(R.string.auto_files_2, s.images.count + s.videos.count + s.audio.count) + " ") +
                        formatBytes(s.images.bytes + s.videos.bytes + s.audio.bytes)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(stringResource(R.string.s_10_largest_media_files), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                Spacer(modifier = Modifier.height(4.dp))
                if (s.largest.isEmpty()) {
                    Text(stringResource(R.string.no_media_files_found), fontSize = 12.sp, color = TB_GRAY)
                }
                s.largest.forEach { entry ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.name, fontSize = 12.sp, color = Color.White)
                            Text(entry.mime.ifBlank { tr(R.string.tf_unknown_type) }, fontSize = 10.sp, color = TB_GRAY)
                        }
                        Text(formatBytes(entry.bytes), fontSize = 12.sp, color = Color.White)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                TbButton(tr(R.string.refresh), enabled = !loading) {
                    stats = null
                    hasAccess = hasMediaAccess(context)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Log Viewer

@Composable
private fun TbLogViewer() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var log by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            val out = try { RootShell.executeWithErr("logcat -d -t 300") }
                catch (e: Exception) { "Error: ${e.message}" }
            if (out.startsWith("Error")) {
                note = out
                log = ""
            } else {
                log = out
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.foxlink_lane) + laneStatusText(),
            fontSize = 12.sp,
            color = if (FoxlinkLane.isConnected()) TB_GREEN else TB_AMBER
        )
        Text(
            stringResource(R.string.commands_run_through_the_graduated_executor_daem_2),
            fontSize = 11.sp, color = TB_GRAY
        )
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, fontSize = 11.sp, color = TB_RED)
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
            TbButton(if (busy) tr(R.string.fp_reading) else tr(R.string.refresh), enabled = !busy) { refresh() }
            TbButton(tr(R.string.save), enabled = log.isNotBlank() && !busy) {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        try {
                            val dir = context.getExternalFilesDir(null) ?: context.filesDir
                            val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                            val file = File(dir, "sovereign-log-$ts.txt")
                            file.writeText(log)
                            file.absolutePath
                        } catch (e: Exception) { null }
                    }
                    note = if (saved != null) tr(R.string.auto_saved_to, saved) else tr(R.string.auto_save_failed)
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        val lines = remember(log, filter) {
            val all = if (log.isBlank()) emptyList() else log.lines()
            if (filter.isBlank()) all else all.filter { it.contains(filter, ignoreCase = true) }
        }
        if (lines.isEmpty()) {
            Text(
                if (log.isBlank()) tr(R.string.tf_no_log_loaded) else tr(R.string.tf_no_lines_match_the_filter),
                fontSize = 12.sp, color = TB_GRAY
            )
        } else {
            Text(stringResource(R.string.fmt_n_lines, lines.size), fontSize = 11.sp, color = TB_GRAY)
            Spacer(modifier = Modifier.height(4.dp))
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(lines) { line ->
                    Text(line, fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

// ------------------------------------------------------------------- Capture

@Composable
private fun TbCapture() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    val dirPath = "/sdcard/Pictures/Sovereign"

    fun runCapture(command: String, workingText: String, savedPath: String) {
        if (busy) return
        busy = true
        status = workingText
        isError = false
        scope.launch {
            val out = try {
                RootShell.executeWithErr("mkdir -p $dirPath")
                RootShell.executeWithErr(command)
            } catch (e: Exception) { "Error: ${e.message}" }
            if (out.startsWith("Error")) {
                status = out
                isError = true
            } else {
                status = tr(R.string.auto_saved, savedPath) + if (out.isNotBlank()) "\n$out" else ""
                isError = false
            }
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.foxlink_lane) + laneStatusText(),
            fontSize = 12.sp,
            color = if (FoxlinkLane.isConnected()) TB_GREEN else TB_AMBER
        )
        Text(
            stringResource(R.string.captures_are_taken_by_the_shell_through_the_grad),
            fontSize = 11.sp, color = TB_GRAY
        )
        Spacer(modifier = Modifier.height(12.dp))
        TbButton(if (busy) tr(R.string.bg2_working) else tr(R.string.tf_take_screenshot), enabled = !busy) {
            val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val path = "$dirPath/shot-$ts.png"
            runCapture("screencap -p '$path'", tr(R.string.tb_capturing_screenshot), path)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TbButton(if (busy) tr(R.string.bg2_working) else tr(R.string.tf_record_screen_10s), enabled = !busy) {
            val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val path = "$dirPath/rec-$ts.mp4"
            runCapture("screenrecord --time-limit 10 '$path'", tr(R.string.tb_recording_for_10_seconds), path)
        }
        status?.let {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(TB_PANEL, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(it, fontSize = 11.sp, color = if (isError) TB_RED else TB_GREEN,
                    fontFamily = FontFamily.Monospace)
            }
        }
    }
}
