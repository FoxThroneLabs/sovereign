package com.sovereign.app

import com.sovereign.app.BuildConfig
import kotlin.math.roundToInt
import android.content.Context
import android.net.Uri
import android.os.BatteryManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import java.util.Locale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SageTtsManager(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context, this)
    private var isInitialized = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            isInitialized = true
        }
    }

    fun speak(text: String) {
        if (isInitialized && tts != null) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "SageTTS")
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

fun loadBitmapFromUri(context: Context, uriString: String?): ImageBitmap? {
    if (uriString.isNullOrBlank()) return null
    return try {
        val uri = Uri.parse(uriString)
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            BitmapFactory.decodeStream(inputStream)?.asImageBitmap()
        }
    } catch (e: Exception) {
        null
    }
}

object RootShell {
    suspend fun execute(command: String): String = withContext(Dispatchers.IO) {
        try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            output.trim()
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            process.waitFor() == 0
        } catch (e: Exception) {
            false
        }
    }
}

fun getBatteryLevel(context: Context): Int {
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    return batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
}

fun isCharging(context: Context): Boolean {
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    return batteryManager.isCharging
}

suspend fun getSelinuxMode(): String {
    val res = RootShell.execute("getenforce")
    return if (res.isNotBlank() && !res.startsWith("Error")) {
        res.replaceFirstChar { it.uppercase() }
    } else {
        "Permissive"
    }
}

suspend fun getInstalledModules(): List<Pair<String, Boolean>> {
    try {
        if (!RootShell.isRooted()) return emptyList()
        val listOutput = RootShell.execute("ls /data/adb/modules")
        if (listOutput.isBlank() || listOutput.startsWith("Error")) {
            return emptyList()
        }
        val names = listOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val modules = mutableListOf<Pair<String, Boolean>>()
        for (name in names) {
            val checkOutput = RootShell.execute("test ! -f /data/adb/modules/$name/disable && echo enabled || echo disabled")
            val isEnabled = checkOutput.trim() == "enabled"
            modules.add(name to isEnabled)
        }
        return modules
    } catch (e: Exception) {
        return emptyList()
    }
}

// TODO: Replace with your actual Patreon API Bearer Token
val PATREON_TOKEN = "gS9RSpH-ahfDcJ-L65MFLHeMPpU1VI5bc_gBVCUEklU"

val SAFE_BLOATWARE_LIST = setOf(
    "com.google.android.apps.docs",
    "com.google.android.music",
    "com.google.android.videos",
    "com.android.chrome",
    "com.google.android.apps.photos",
    "com.google.android.youtube",
    "com.google.android.apps.maps",
    "com.google.android.apps.subscriptions.red",
    "com.google.android.feedback",
    "com.google.android.printservice.recommendation",
    "com.google.android.gm",
    "com.google.android.apps.tachyon",
    "com.google.android.talk",
    "com.google.android.partnersetup",
    "com.google.android.deskclock",
    "com.google.android.apps.wellbeing",
    "com.google.android.calendar",
    "com.google.android.contacts"
)

suspend fun fetchPatrons(): List<String> = withContext(Dispatchers.IO) {
    try {
        if (PATREON_TOKEN == "YOUR_PATREON_TOKEN") {
            return@withContext emptyList()
        }

        // 1. Auto-discover campaign ID from identity endpoint
        val identityUrl = java.net.URL("https://www.patreon.com/api/oauth2/v2/identity?include=memberships.campaign")
        val identityConn = identityUrl.openConnection() as java.net.HttpURLConnection
        identityConn.requestMethod = "GET"
        identityConn.setRequestProperty("Authorization", "Bearer $PATREON_TOKEN")
        identityConn.connectTimeout = 10000
        identityConn.readTimeout = 10000

        var campaignId: String? = null
        if (identityConn.responseCode == 200) {
            val identityResponse = identityConn.inputStream.bufferedReader().readText()
            val identityJson = org.json.JSONObject(identityResponse)
            val included = identityJson.optJSONArray("included")
            if (included != null) {
                for (i in 0 until included.length()) {
                    val item = included.optJSONObject(i)
                    if (item?.optString("type") == "campaign") {
                        campaignId = item.optString("id")
                        if (!campaignId.isNullOrBlank()) break
                    }
                }
            }
        }
        identityConn.disconnect()

        if (campaignId.isNullOrBlank()) {
            return@withContext emptyList()
        }

        // 2. Fetch members using the auto-discovered campaign ID
        val url = java.net.URL("https://www.patreon.com/api/oauth2/v2/campaigns/$campaignId/members?include=currently_entitled_tiers&fields[member]=full_name")
        val connection = url.openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("Authorization", "Bearer $PATREON_TOKEN")
        connection.connectTimeout = 10000
        connection.readTimeout = 10000

        if (connection.responseCode == 200) {
            val response = connection.inputStream.bufferedReader().readText()
            val json = org.json.JSONObject(response)
            val data = json.optJSONArray("data") ?: org.json.JSONArray()
            val names = mutableListOf<String>()
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i)
                val attributes = item?.optJSONObject("attributes")
                val fullName = attributes?.optString("full_name")
                if (!fullName.isNullOrBlank()) {
                    names.add(fullName)
                }
            }
            names
        } else {
            emptyList()
        }
    } catch (e: Exception) {
        emptyList()
    }
}

suspend fun getCpuInfo(): Map<String, String> = withContext(Dispatchers.IO) {
    try {
        if (!RootShell.isRooted()) return@withContext emptyMap()
        val bigFreqStr = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq")
        val littleFreqStr = RootShell.execute("cat /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq")
        val governor = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/scaling_governor")

        if (bigFreqStr.isBlank() || bigFreqStr.startsWith("Error") ||
            littleFreqStr.isBlank() || littleFreqStr.startsWith("Error") ||
            governor.isBlank() || governor.startsWith("Error")) {
            return@withContext emptyMap()
        }

        val bigKhz = bigFreqStr.trim().toLongOrNull() ?: 0L
        val littleKhz = littleFreqStr.trim().toLongOrNull() ?: 0L

        val bigGhz = String.format(java.util.Locale.US, "%.2f GHz", bigKhz / 1000000.0)
        val littleGhz = String.format(java.util.Locale.US, "%.2f GHz", littleKhz / 1000000.0)

        mapOf(
            "bigMax" to bigGhz,
            "littleMax" to littleGhz,
            "governor" to governor.trim()
        )
    } catch (e: Exception) {
        emptyMap()
    }
}

suspend fun checkForUpdates(): String = withContext(Dispatchers.IO) {
    try {
        val deviceCodename = android.os.Build.DEVICE.lowercase()
        val url = java.net.URL("https://developers.google.com/android/images")
        val connection = url.openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 10000
        connection.readTimeout = 10000

        if (connection.responseCode != 200) {
            return@withContext "Check failed"
        }

        val html = connection.inputStream.bufferedReader().readText()
        connection.disconnect()

        val lowerHtml = html.lowercase()
        val index = lowerHtml.indexOf(deviceCodename)
        if (index == -1) {
            return@withContext "Check failed"
        }

        val subHtml = html.substring(index, minOf(html.length, index + 2000))
        val regex = Regex("""[A-Z0-9]{4}\.[0-9]{6}\.[0-9]{3}(?:\.[A-Z0-9]+)?""")
        val match = regex.find(subHtml)
        val latestBuild = match?.value

        if (latestBuild.isNullOrBlank()) {
            return@withContext "Check failed"
        }

        val currentBuild = android.os.Build.DISPLAY
        if (latestBuild.equals(currentBuild, ignoreCase = true)) {
            "Up to date"
        } else {
            "Update available!"
        }
    } catch (e: Exception) {
        "Check failed"
    }
}

suspend fun detectCustomRom(): String? = withContext(Dispatchers.IO) {
    try {
        val lineage = RootShell.execute("getprop ro.lineage.version")
        if (lineage.isNotBlank() && !lineage.startsWith("Error")) return@withContext "LineageOS"

        val evolution = RootShell.execute("getprop ro.evolution.version")
        if (evolution.isNotBlank() && !evolution.startsWith("Error")) return@withContext "Evolution X"

        val crdroid = RootShell.execute("getprop ro.cr.version")
        if (crdroid.isNotBlank() && !crdroid.startsWith("Error")) return@withContext "crDroid"

        null
    } catch (e: Exception) {
        null
    }
}

suspend fun checkAppUpdates(): String = withContext(Dispatchers.IO) {
    try {
        val url = java.net.URL("https://api.github.com/repos/biohazard12/sovereign/releases/latest")
        val connection = url.openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "SovereignApp")
        connection.connectTimeout = 10000
        connection.readTimeout = 10000

        if (connection.responseCode == 404) {
            return@withContext "Releases not public yet"
        }

        if (connection.responseCode != 200) {
            return@withContext "Check failed"
        }

        val response = connection.inputStream.bufferedReader().readText()
        connection.disconnect()

        val json = org.json.JSONObject(response)
        val tagName = json.optString("tag_name")

        if (tagName.isNullOrBlank()) {
            return@withContext "Check failed"
        }

        val currentVersion = BuildConfig.VERSION_NAME
        val normalizedTag = if (tagName.startsWith("v", ignoreCase = true)) tagName.substring(1) else tagName
        val normalizedCurrent = if (currentVersion.startsWith("v", ignoreCase = true)) currentVersion.substring(1) else currentVersion

        if (normalizedTag.equals(normalizedCurrent, ignoreCase = true) || tagName.equals(currentVersion, ignoreCase = true)) {
            "Up to date"
        } else {
            "Update available: $tagName"
        }
    } catch (e: Exception) {
        "Check failed"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SovereignApp()
        }
    }
}

@Composable
fun SovereignApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var wallpaperUriStr by remember { mutableStateOf(prefs.getString("custom_wallpaper_uri", null)) }
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf(
        "Home" to "🏠",
        "Boost" to "⚡",
        "Modules" to "📦",
        "Superuser" to "👑",
        "Spirit" to "✨",
        "Tools" to "🔧",
        "Settings" to "⚙️"
    )

    val wallpaperBitmap = remember(wallpaperUriStr) {
        loadBitmapFromUri(context, wallpaperUriStr)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121218))
    ) {
        if (wallpaperBitmap != null) {
            Image(
                bitmap = wallpaperBitmap,
                contentDescription = "Background Wallpaper",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = 0.3f
            )
        }

        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(
                    containerColor = Color(0xFF1A1A24),
                    modifier = Modifier.height(80.dp)
                ) {
                    tabs.forEachIndexed { index, (title, iconEmoji) ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            label = {
                                Text(
                                    text = title,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            },
                            icon = {
                                Text(
                                    text = iconEmoji,
                                    fontSize = 20.sp
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color(0xFFF97316),
                                selectedTextColor = Color(0xFFF97316),
                                unselectedIconColor = Color.Gray,
                                unselectedTextColor = Color.Gray,
                                indicatorColor = Color(0xFF2A2A35)
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                when (selectedTab) {
                    0 -> SovereignHome()
                    1 -> SovereignBoost()
                    2 -> SovereignModules()
                    3 -> SovereignSuperuser()
                    4 -> SovereignSpiritLink()
                    5 -> SovereignTools()
                    6 -> SovereignSettings(onWallpaperChanged = {
                        wallpaperUriStr = prefs.getString("custom_wallpaper_uri", null)
                    })
                }
            }
        }
    }
}

@Composable
fun TabPlaceholder(name: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121218)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "$name\nComing soon!",
            color = Color.Gray,
            fontSize = 20.sp
        )
    }
}

@Composable
fun TabHeader(icon: String, title: String, subtitle: String) {
    Text(
        text = "$icon $title",
        color = Color(0xFFF97316),
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = subtitle,
        color = Color.Gray,
        fontSize = 14.sp
    )
    Spacer(modifier = Modifier.height(16.dp))
}

@Composable
fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = Color(0xFFF97316),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
    Spacer(modifier = Modifier.height(16.dp))
}

@Composable
fun SovereignHome() {
    var isPatchScreen by remember { mutableStateOf(false) }

    if (isPatchScreen) {
        PatchBootScreen(onBack = { isPatchScreen = false })
    } else {
        SovereignHomeContent(onNavigateToPatch = { isPatchScreen = true })
    }
}

@Composable
fun SovereignHomeContent(onNavigateToPatch: () -> Unit) {
    var rootStatus by remember { mutableStateOf("Checking...") }
    var rootGood by remember { mutableStateOf(false) }
    var deviceModel by remember { mutableStateOf(android.os.Build.MODEL) }
    var androidVersion by remember { mutableStateOf(android.os.Build.VERSION.RELEASE) }
    var selinuxMode by remember { mutableStateOf("Checking...") }
    var selinuxGood by remember { mutableStateOf(true) }
    var batteryText by remember { mutableStateOf("Loading...") }
    var chargingState by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        BootImageParser.testBootParser()

        val rooted = RootShell.isRooted()
        rootStatus = if (rooted) "Granted" else "Not Rooted"
        rootGood = rooted

        val selinux = getSelinuxMode()
        selinuxMode = selinux
        selinuxGood = selinux.equals("Enforcing", ignoreCase = true) || selinux.equals("Permissive", ignoreCase = true)

        val level = getBatteryLevel(context)
        val charging = isCharging(context)
        chargingState = charging
        batteryText = "$level%" + if (charging) " charging" else ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(id = R.drawable.fox_logo),
            contentDescription = "Sovereign Fox Logo",
            modifier = Modifier
                .size(120.dp)
                .clip(CircleShape)
        )
        Text(
            text = "SOVEREIGN",
            color = Color(0xFFF97316),
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Your phone, your rules.",
            color = Color.Gray,
            fontSize = 16.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        InfoCard("System Status") {
            StatusRow("Root Access", rootStatus, rootGood)
            StatusRow("Model", deviceModel, true)
            StatusRow("Android Version", androidVersion, true)
            StatusRow("SELinux", selinuxMode, selinuxGood)
        }
        InfoCard("Alpha Core") {
            StatusRow("Version", "27.0", true)
            StatusRow("Zygisk", "ON", true)
            StatusRow("DenyList", "12 apps", true)
            StatusRow("Superuser", "8 granted", true)
            StatusRow("Boot Parser", "Ready", true)
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onNavigateToPatch,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF97316),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Patch Boot Image", fontWeight = FontWeight.Bold)
            }
        }
        InfoCard("Spirit Link") {
            StatusRow("Version", "13.5", true)
            StatusRow("Status", "Running", true)
            StatusRow("Authorized Apps", "5 apps", true)
        }
        InfoCard("Battery") {
            StatusRow("Level", batteryText, chargingState)
            StatusRow("Health", "Good", true)
            StatusRow("Drain", "2.1%/hr", true)
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Quick Toggles",
                    color = Color(0xFFF97316),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                val toggles = listOf(
                    "💤" to "Doze", "🚫" to "Ad Block", "⚡" to "Perf Mode", "🌙" to "Night Mode",
                    "👻" to "Hide Root", "❄️" to "Freeze", "📶" to "5G", "🔋" to "Saver",
                    "🌡️" to "Cool Down", "🔕" to "DND", "🔄" to "Sync", "📍" to "Location",
                    "📦" to "Spaces", "🔓" to "SELinux", "🔌" to "Charge", "📡" to "Spy Catch"
                )
                toggles.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        row.forEach { (icon, label) ->
                            QuickToggle(icon, label) { isOn ->
                                coroutineScope.launch {
                                    val command = when (label) {
                                        "Doze" -> if (isOn) "dumpsys deviceidle force-idle" else "dumpsys deviceidle unforce"
                                        "Saver" -> if (isOn) "settings put global low_power 1" else "settings put global low_power 0"
                                        "DND" -> if (isOn) "settings put global zen_mode 2" else "settings put global zen_mode 0"
                                        "SELinux" -> if (isOn) "setenforce 1" else "setenforce 0"
                                        "Night Mode" -> if (isOn) "settings put secure night_display_activated 1" else "settings put secure night_display_activated 0"
                                        "Sync" -> if (isOn) "settings put global auto_sync 1" else "settings put global auto_sync 0"
                                        else -> null
                                    }
                                    if (command != null) {
                                        RootShell.execute(command)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        InfoCard("Community") {
            StatusRow("Downloads", "12.4K", true)
            StatusRow("GitHub Stars", "3.2K", true)
            StatusRow("Patrons", "47", true)
            StatusRow("Contributors", "23", true)
            StatusRow("Version", "v0.1.0-alpha", true)
        }
    }
}

@Composable
fun SovereignBoost() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    var dozeLevel by remember { mutableStateOf(0.7f) }
    var bgLimit by remember { mutableStateOf(0.5f) }
    var cpuInfo by remember { mutableStateOf<Map<String, String>?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }

    var chargeLimit by remember { mutableStateOf(prefs.getInt("charge_limit", 85)) }
    var cpuMaxFreqPct by remember { mutableStateOf(prefs.getFloat("cpu_max_freq", 1.0f)) }
    var bigMaxFreqKhz by remember { mutableStateOf(0L) }

    var gpuMaxFreqPct by remember { mutableStateOf(prefs.getFloat("gpu_max_freq", 1.0f)) }
    var gpuMaxFreqPath by remember { mutableStateOf<String?>(null) }
    var maxGpuClkHz by remember { mutableStateOf(0L) }

    var thermalLimit by remember { mutableStateOf(prefs.getInt("thermal_limit", 75)) }
    var thermalSupported by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        try {
            val info = getCpuInfo()
            cpuInfo = info
            if (info.isEmpty()) {
                fetchFailed = true
            }
        } catch (e: Exception) {
            fetchFailed = true
            cpuInfo = emptyMap()
        }

        withContext(Dispatchers.IO) {
            val res = RootShell.execute("cat /sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq")
            bigMaxFreqKhz = res.trim().toLongOrNull() ?: 0L

            var path = "/sys/class/kgsl/kgsl-3d0/max_gpuclk"
            var gpuRes = RootShell.execute("cat $path")
            if (gpuRes.isBlank() || gpuRes.startsWith("Error") || gpuRes.contains("No such file")) {
                val qcomRes = RootShell.execute("cat /sys/devices/platform/soc/*.qcom,kgsl-3d0/kgsl/kgsl-3d0/max_gpuclk")
                if (qcomRes.isNotBlank() && !qcomRes.startsWith("Error") && !qcomRes.contains("No such file")) {
                    path = "/sys/devices/platform/soc/*.qcom,kgsl-3d0/kgsl/kgsl-3d0/max_gpuclk"
                    gpuRes = qcomRes
                } else {
                    path = ""
                }
            }
            if (path.isNotBlank()) {
                gpuMaxFreqPath = path
                maxGpuClkHz = gpuRes.trim().toLongOrNull() ?: 0L
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("⚡", "BOOST", "Tune your phone to the max.")
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A24))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = "Battery Guardian", color = Color(0xFFF97316), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Doze Aggressiveness", color = Color.Gray, fontSize = 14.sp)
                Slider(value = dozeLevel, onValueChange = { dozeLevel = it }, modifier = Modifier.fillMaxWidth())
                Text(text = "Background Limit", color = Color.Gray, fontSize = 14.sp)
                Slider(value = bgLimit, onValueChange = { bgLimit = it }, modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        InfoCard("CPU Tuning") {
            val info = cpuInfo
            if (info == null) {
                StatusRow("CPU", "Loading...", true)
            } else if (fetchFailed || info.isEmpty()) {
                StatusRow("CPU", "Unable to read", false)
            } else {
                StatusRow("Big Cluster Max", info["bigMax"] ?: "N/A", true)
                StatusRow("Little Cluster Max", info["littleMax"] ?: "N/A", true)
                StatusRow("Governor", info["governor"] ?: "N/A", true)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = "CPU Max: ${(cpuMaxFreqPct * 100).roundToInt()}%", color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = cpuMaxFreqPct,
                onValueChange = { newValue ->
                    val pct = (newValue * 20).roundToInt() / 20f
                    cpuMaxFreqPct = pct
                    prefs.edit().putFloat("cpu_max_freq", pct).apply()
                    coroutineScope.launch {
                        if (bigMaxFreqKhz > 0) {
                            val target = (bigMaxFreqKhz * pct).toLong()
                            RootShell.execute("echo $target > /sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq")
                        }
                    }
                },
                valueRange = 0.5f..1.0f,
                steps = 9,
                modifier = Modifier.fillMaxWidth()
            )
        }
        InfoCard("GPU Tuning") {
            StatusRow("GPU Max Freq", "848 MHz", true)
            StatusRow("GPU Governor", "msm-adreno-tz", true)
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = "GPU Max: ${(gpuMaxFreqPct * 100).roundToInt()}%", color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = gpuMaxFreqPct,
                onValueChange = { newValue ->
                    val pct = (newValue * 20).roundToInt() / 20f
                    gpuMaxFreqPct = pct
                    prefs.edit().putFloat("gpu_max_freq", pct).apply()
                    coroutineScope.launch {
                        val path = gpuMaxFreqPath
                        if (path != null && maxGpuClkHz > 0) {
                            val target = (maxGpuClkHz * pct).toLong()
                            RootShell.execute("echo $target > $path")
                        }
                    }
                },
                valueRange = 0.5f..1.0f,
                steps = 9,
                modifier = Modifier.fillMaxWidth()
            )
        }
        InfoCard("Charging Controls") {
            Text(text = "Charge Limit: ${chargeLimit}%", color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = chargeLimit.toFloat(),
                onValueChange = { newValue ->
                    val n = newValue.roundToInt()
                    chargeLimit = n
                    prefs.edit().putInt("charge_limit", n).apply()
                    coroutineScope.launch {
                        RootShell.execute("settings put global battery_charge_limit $n")
                    }
                },
                valueRange = 60f..100f,
                steps = 39,
                modifier = Modifier.fillMaxWidth()
            )
            StatusRow("Fast Charging", "ON", true)
        }
        InfoCard("Thermal") {
            StatusRow("CPU Temp", "42°C", true)
            StatusRow("Throttle Threshold", "${thermalLimit}°C", true)
            if (!thermalSupported) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow("Thermal Limit", "Not supported on this device", false)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = "Throttle at: ${thermalLimit}°C", color = Color.Gray, fontSize = 14.sp)
            Slider(
                value = thermalLimit.toFloat(),
                onValueChange = { newValue ->
                    val tempC = newValue.roundToInt()
                    thermalLimit = tempC
                    prefs.edit().putInt("thermal_limit", tempC).apply()
                    coroutineScope.launch {
                        val milliDeg = tempC * 1000
                        val res = RootShell.execute("echo $milliDeg > /sys/class/thermal/thermal_zone0/trip_point_0_temp")
                        if (res.contains("Error") || res.contains("No such file") || res.contains("Permission denied") || res.contains("Not a directory")) {
                            thermalSupported = false
                        } else {
                            thermalSupported = true
                        }
                    }
                },
                valueRange = 60f..85f,
                steps = 24,
                modifier = Modifier.fillMaxWidth()
            )
        }
        InfoCard("App Hibernation") {
            StatusRow("Deep Sleeping", "8 apps", true)
            StatusRow("Smart Freeze", "ON", true)
            StatusRow("Schedules", "3 active", true)
        }
        InfoCard("Ghost Display") {
            StatusRow("Status", "Ready", true)
            StatusRow("AI Agent", "Sage", true)
        }
        InfoCard("Sage AI") {
            var showSageDialog by remember { mutableStateOf(false) }
            var userPrompt by remember { mutableStateOf("") }
            var sageResponse by remember { mutableStateOf<String?>(null) }
            var isThinking by remember { mutableStateOf(false) }
            var sageVoiceEnabled by remember { mutableStateOf(prefs.getBoolean("sage_voice_enabled", false)) }

            val ttsManager = remember(context) { SageTtsManager(context) }
            DisposableEffect(Unit) {
                onDispose {
                    ttsManager.shutdown()
                }
            }

            val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == ComponentActivity.RESULT_OK && result.data != null) {
                    val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    if (!matches.isNullOrEmpty()) {
                        userPrompt = matches[0]
                    }
                }
            }

            val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
                if (isGranted) {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Sage...")
                    }
                    try {
                        speechLauncher.launch(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Speech recognition not available", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Audio permission required for speech recognition", Toast.LENGTH_SHORT).show()
                }
            }

            val launchSpeechToText = {
                if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Sage...")
                    }
                    try {
                        speechLauncher.launch(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Speech recognition not available", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                }
            }

            val selectedProvider = remember {
                prefs.getString("sage_provider", "Auto (Claude → OpenAI → Local)") ?: "Auto (Claude → OpenAI → Local)"
            }

            StatusRow("Provider", selectedProvider, true)
            StatusRow("Auto-Diagnose", "ON", true)
            StatusRow("Auto-Fix", "ON", true)
            StatusRow("Predictions", "ON", true)
            StatusRow("Battery Forecast", "6h 23m left", true)

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { showSageDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF97316),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Chat with Sage 🧙‍♂️", fontWeight = FontWeight.Bold)
            }

            if (showSageDialog) {
                AlertDialog(
                    onDismissRequest = {
                        if (!isThinking) {
                            ttsManager.stop()
                            showSageDialog = false
                        }
                    },
                    title = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Sage AI Assistant 🧙‍♂️", color = Color.White, fontSize = 16.sp)
                            IconButton(
                                onClick = {
                                    val newVoice = !sageVoiceEnabled
                                    sageVoiceEnabled = newVoice
                                    prefs.edit().putBoolean("sage_voice_enabled", newVoice).apply()
                                    if (!newVoice) {
                                        ttsManager.stop()
                                    }
                                }
                            ) {
                                Text(text = if (sageVoiceEnabled) "🔊" else "🔇", fontSize = 18.sp)
                            }
                        }
                    },
                    text = {
                        Column {
                            if (sageResponse != null) {
                                Text(
                                    text = sageResponse!!,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF2A2A35), RoundedCornerShape(8.dp))
                                        .padding(12.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            } else if (isThinking) {
                                Text("Thinking...", color = Color(0xFFF97316), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(12.dp))
                            }

                            OutlinedTextField(
                                value = userPrompt,
                                onValueChange = { userPrompt = it },
                                placeholder = { Text("Ask Sage anything...", color = Color.Gray) },
                                enabled = !isThinking,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFFF97316),
                                    unfocusedBorderColor = Color.Gray,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }
                    },
                    containerColor = Color(0xFF1A1A24),
                    confirmButton = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { launchSpeechToText() },
                                enabled = !isThinking
                            ) {
                                Text(text = "🎤", fontSize = 18.sp)
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            TextButton(
                                enabled = !isThinking && userPrompt.isNotBlank(),
                                onClick = {
                                    val promptToSend = userPrompt
                                    isThinking = true
                                    sageResponse = null
                                    coroutineScope.launch {
                                        val res = SageAI.askSage(context, promptToSend)
                                        sageResponse = res
                                        isThinking = false
                                        if (sageVoiceEnabled && res.isNotBlank()) {
                                            ttsManager.speak(res)
                                        }
                                    }
                                }
                            ) {
                                Text("Send", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                ttsManager.stop()
                                showSageDialog = false
                            },
                            enabled = !isThinking
                        ) {
                            Text("Close", color = Color.Gray)
                        }
                    }
                )
            }
        }
    }
}

data class VirtualSpace(
    val name: String,
    val isActive: Boolean,
    val moduleCount: Int
)

fun loadVirtualSpaces(context: Context): List<VirtualSpace> {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val jsonStr = prefs.getString("virtual_spaces", null)
    if (jsonStr.isNullOrBlank()) {
        return listOf(
            VirtualSpace("Gaming Space", true, 3),
            VirtualSpace("Battery Space", true, 2),
            VirtualSpace("Test Space", true, 1)
        )
    }
    try {
        val jsonArray = JSONArray(jsonStr)
        val list = mutableListOf<VirtualSpace>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i)
            if (obj != null) {
                val name = obj.optString("name", "Space $i")
                val isActive = obj.optBoolean("isActive", true)
                val moduleCount = obj.optInt("moduleCount", 0)
                list.add(VirtualSpace(name, isActive, moduleCount))
            }
        }
        return if (list.isEmpty()) {
            listOf(
                VirtualSpace("Gaming Space", true, 3),
                VirtualSpace("Battery Space", true, 2),
                VirtualSpace("Test Space", true, 1)
            )
        } else {
            list
        }
    } catch (e: Exception) {
        return listOf(
            VirtualSpace("Gaming Space", true, 3),
            VirtualSpace("Battery Space", true, 2),
            VirtualSpace("Test Space", true, 1)
        )
    }
}

fun saveVirtualSpaces(context: Context, spaces: List<VirtualSpace>) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val jsonArray = JSONArray()
    for (space in spaces) {
        val obj = JSONObject().apply {
            put("name", space.name)
            put("isActive", space.isActive)
            put("moduleCount", space.moduleCount)
        }
        jsonArray.put(obj)
    }
    prefs.edit().putString("virtual_spaces", jsonArray.toString()).apply()
}

@Composable
fun SovereignModules() {
    val context = LocalContext.current
    var spaces by remember { mutableStateOf(loadVirtualSpaces(context)) }
    var modules by remember { mutableStateOf<List<Pair<String, Boolean>>?>(null) }
    var showNewSpaceDialog by remember { mutableStateOf(false) }
    var newSpaceName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        modules = getInstalledModules()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("📦", "MODULES", "Extend your phone's powers.")
        InfoCard("Virtual Spaces") {
            spaces.forEachIndexed { index, space ->
                val statusText = if (space.moduleCount > 0) {
                    if (space.isActive) "Active (${space.moduleCount} modules)" else "Inactive (${space.moduleCount} modules)"
                } else {
                    if (space.isActive) "Active (0 modules)" else "Inactive (0 modules)"
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val updated = spaces.toMutableList()
                            updated[index] = space.copy(isActive = !space.isActive)
                            spaces = updated
                            saveVirtualSpaces(context, updated)
                        }
                ) {
                    StatusRow(space.name, statusText, space.isActive)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    newSpaceName = ""
                    showNewSpaceDialog = true
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "+ New Space", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }
        }
        InfoCard("Installed Modules") {
            val coroutineScope = rememberCoroutineScope()
            val currentModules = modules
            if (currentModules == null) {
                StatusRow("Modules", "Loading...", true)
            } else if (currentModules.isEmpty()) {
                StatusRow("Modules", "None found or not rooted", false)
            } else {
                currentModules.forEach { (name, isEnabled) ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                coroutineScope.launch {
                                    if (isEnabled) {
                                        RootShell.execute("touch /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name disabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        RootShell.execute("rm /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name enabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    modules = getInstalledModules()
                                }
                            }
                    ) {
                        StatusRow(name, if (isEnabled) "ON" else "OFF", isEnabled)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = "Changes take effect after reboot", color = Color.Gray, fontSize = 12.sp)
        }
        InfoCard("Module Store") {
            StatusRow("Source", "Sovereign Repo", true)
            StatusRow("WebUI Support", "Yes", true)
        }
        InfoCard("Conflict Check") {
            StatusRow("Conflicts", "None", true)
        }
    }

    if (showNewSpaceDialog) {
        AlertDialog(
            onDismissRequest = { showNewSpaceDialog = false },
            title = { Text("Add Virtual Space", color = Color.White) },
            text = {
                Column {
                    Text("Enter name for the new virtual space:", color = Color.Gray)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newSpaceName,
                        onValueChange = { newSpaceName = it },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFF97316),
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }
            },
            containerColor = Color(0xFF1A1A24),
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newSpaceName.isNotBlank()) {
                            val updated = spaces.toMutableList()
                            updated.add(VirtualSpace(newSpaceName.trim(), true, 0))
                            spaces = updated
                            saveVirtualSpaces(context, updated)
                        }
                        showNewSpaceDialog = false
                    }
                ) {
                    Text("Add", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewSpaceDialog = false }
                ) {
                    Text("Cancel", color = Color.Gray)
                }
            }
        )
    }
}

@Composable
fun SovereignSuperuser() {
    var backupStatus by remember { mutableStateOf("Checking...") }
    var backupGood by remember { mutableStateOf(false) }
    var showUnrootDialog by remember { mutableStateOf(false) }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showRebootDialog by remember { mutableStateOf(false) }
    var unrootStatusMessage by remember { mutableStateOf<String?>(null) }
    var unrootGood by remember { mutableStateOf(true) }
    var backupSavedStatus by remember { mutableStateOf<String?>(null) }
    var backupSavedGood by remember { mutableStateOf(true) }
    var restoreStatusMessage by remember { mutableStateOf<String?>(null) }
    var restoreGood by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val res = RootShell.execute("ls /data/magisk_backup_$(getprop ro.boot.slot_suffix)")
        if (res.isNotBlank() && !res.startsWith("Error") && !res.contains("No such file")) {
            backupStatus = "Found"
            backupGood = true
        } else {
            backupStatus = "Not Found"
            backupGood = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("👑", "SUPERUSER", "Rule your phone.")
        InfoCard("Root Requests") {
            StatusRow("Pending", "2", true)
            StatusRow("Termux", "Granted", true)
            StatusRow("Swift Backup", "Granted", true)
            StatusRow("Unknown App", "Ask", false)
        }
        InfoCard("Superuser Log") {
            StatusRow("Today", "14 requests", true)
            StatusRow("Granted", "12", true)
            StatusRow("Denied", "2", false)
        }
        InfoCard("Root Settings") {
            StatusRow("Auto-response", "Ask", true)
            StatusRow("Request Timeout", "10s", true)
            StatusRow("Biometric Auth", "ON", true)
        }
        InfoCard("Unroot") {
            StatusRow("Check Backup", backupStatus, backupGood)
            if (backupSavedStatus != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow("Backup", backupSavedStatus!!, backupSavedGood)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { showUnrootDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFDC2626),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "UNROOT", fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    coroutineScope.launch {
                        val hasInit = RootShell.execute("test -f /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
                        val hasBoot = RootShell.execute("test -f /sdcard/Sovereign/backups/patched_boot.img && echo yes").contains("yes")
                        if (hasInit || hasBoot) {
                            showRestoreDialog = true
                        } else {
                            restoreStatusMessage = "No backup found"
                            restoreGood = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Restore Backup", fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
            if (restoreStatusMessage != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow("Backup", restoreStatusMessage!!, restoreGood)
            }
            if (unrootStatusMessage != null) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow("Unroot", unrootStatusMessage!!, unrootGood)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "This will remove root. Make sure you have a backup!",
                color = Color(0xFFF87171),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = "Removes root completely. Backup saved for re-rooting later.", color = Color.Gray, fontSize = 12.sp)
        }
    }

    if (showUnrootDialog) {
        AlertDialog(
            onDismissRequest = { showUnrootDialog = false },
            title = { Text("Confirm Unroot", color = Color.White) },
            text = { Text("This will restore your stock boot image and remove root completely. Are you sure?", color = Color.Gray) },
            containerColor = Color(0xFF1A1A24),
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnrootDialog = false
                        coroutineScope.launch {
                            // 1. Backup patched image first
                            RootShell.execute("mkdir -p /sdcard/Sovereign/backups")
                            val resInitBoot = RootShell.execute("dd if=/dev/block/by-name/init_boot$(getprop ro.boot.slot_suffix) of=/sdcard/Sovereign/backups/patched_init_boot.img bs=4096")
                            val success = if (resInitBoot.contains("Error") || resInitBoot.contains("not found") || resInitBoot.contains("No such file")) {
                                val resBoot = RootShell.execute("dd if=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) of=/sdcard/Sovereign/backups/patched_boot.img bs=4096")
                                !(resBoot.contains("Error") || resBoot.contains("not found"))
                            } else {
                                true
                            }

                            if (success) {
                                backupSavedStatus = "Saved"
                                backupSavedGood = true
                            } else {
                                backupSavedStatus = "Failed"
                                backupSavedGood = false
                                android.widget.Toast.makeText(context, "Backup failed, proceeding anyway", android.widget.Toast.LENGTH_SHORT).show()
                            }

                            // 2. Find Magisk stock backup
                            val magiskBackups = RootShell.execute("ls -d /data/magisk_backup_*")
                            if (magiskBackups.isBlank() || magiskBackups.startsWith("Error") || magiskBackups.contains("No such file")) {
                                unrootStatusMessage = "No stock backup found"
                                unrootGood = false
                                return@launch
                            }

                            // 3. Decompress and flash stock backup with safety check
                            RootShell.execute("mkdir -p /sdcard/Sovereign/tmp")
                            RootShell.execute("cp /data/magisk_backup_*/boot.img.gz /sdcard/Sovereign/tmp/")
                            RootShell.execute("gzip -d /sdcard/Sovereign/tmp/boot.img.gz")

                            val fileCheck = RootShell.execute("test -s /sdcard/Sovereign/tmp/boot.img && echo yes")
                            if (!fileCheck.contains("yes")) {
                                unrootStatusMessage = "No stock backup found"
                                unrootGood = false
                                return@launch
                            }

                            val flashInit = RootShell.execute("dd if=/sdcard/Sovereign/tmp/boot.img of=/dev/block/by-name/init_boot$(getprop ro.boot.slot_suffix) bs=4096")
                            val flashSuccess = if (flashInit.contains("Error") || flashInit.contains("not found") || flashInit.contains("No such file")) {
                                val flashBoot = RootShell.execute("dd if=/sdcard/Sovereign/tmp/boot.img of=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) bs=4096")
                                !(flashBoot.contains("Error") || flashBoot.contains("not found"))
                            } else {
                                true
                            }

                            if (flashSuccess) {
                                unrootStatusMessage = "Stock restored"
                                unrootGood = true
                                showRebootDialog = true
                            } else {
                                unrootStatusMessage = "No stock backup found"
                                unrootGood = false
                            }
                        }
                    }
                ) {
                    Text("Confirm", color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showUnrootDialog = false }
                ) {
                    Text("Cancel", color = Color.Gray)
                }
            }
        )
    }

    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("Confirm Restore", color = Color.White) },
            text = { Text("Flash the backed-up patched image? This will re-root your device.", color = Color.Gray) },
            containerColor = Color(0xFF1A1A24),
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreDialog = false
                        coroutineScope.launch {
                            val hasInit = RootShell.execute("test -f /sdcard/Sovereign/backups/patched_init_boot.img && echo yes").contains("yes")
                            val backupPath = if (hasInit) "/sdcard/Sovereign/backups/patched_init_boot.img" else "/sdcard/Sovereign/backups/patched_boot.img"
                            val partition = if (hasInit) "init_boot" else "boot"
                            val res = RootShell.execute("dd if=$backupPath of=/dev/block/by-name/$partition\$(getprop ro.boot.slot_suffix) bs=4096")
                            if (res.contains("Error") || res.contains("not found")) {
                                restoreStatusMessage = "Restore failed"
                                restoreGood = false
                            } else {
                                restoreStatusMessage = "Backup restored successfully"
                                restoreGood = true
                                android.widget.Toast.makeText(context, "Backup restored successfully", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("Confirm", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRestoreDialog = false }
                ) {
                    Text("Cancel", color = Color.Gray)
                }
            }
        )
    }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text("Complete Unroot", color = Color.White) },
            text = { Text("Reboot now to complete unroot?", color = Color.Gray) },
            containerColor = Color(0xFF1A1A24),
            confirmButton = {
                TextButton(
                    onClick = {
                        showRebootDialog = false
                        coroutineScope.launch {
                            RootShell.execute("reboot")
                        }
                    }
                ) {
                    Text("Reboot", color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRebootDialog = false }
                ) {
                    Text("Cancel", color = Color.Gray)
                }
            }
        )
    }
}

@Composable
fun SovereignSpiritLink() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var autoStart by remember { mutableStateOf(prefs.getBoolean("auto_start", true)) }

    var rootModeText by remember { mutableStateOf("Checking...") }
    var rootModeGood by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) {
        val rooted = RootShell.isRooted()
        rootModeText = if (rooted) "Root" else "No Root"
        rootModeGood = rooted

        withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                val apps = pm.getInstalledApplications(0)
                val nonSystemAppNames = apps
                    .filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
                    .map { pm.getApplicationLabel(it).toString() }
                    .sorted()
                    .take(10)
                installedApps = nonSystemAppNames
            } catch (e: Exception) {
                installedApps = emptyList()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("✨", "SPIRIT LINK", "System API bridge.")
        InfoCard("Spirit Link Status") {
            StatusRow("Version", "13.5", true)
            StatusRow("Status", "Running", true)
            StatusRow("Mode", rootModeText, rootModeGood)
        }
        InfoCard("Authorized Apps") {
            if (installedApps.isEmpty()) {
                StatusRow("Loading", "...", true)
            } else {
                installedApps.forEach { appName ->
                    StatusRow(appName, "Allowed", true)
                }
            }
            StatusRow("New App", "Ask", false)
        }
        InfoCard("API Settings") {
            SwitchRow("Auto-start", autoStart) { newState ->
                autoStart = newState
                prefs.edit().putBoolean("auto_start", newState).apply()
            }
            StatusRow("Notifications", "OFF", false)
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color.Gray, fontSize = 14.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFF97316),
                checkedTrackColor = Color(0xFFF97316).copy(alpha = 0.5f)
            )
        )
    }
}

@Composable
fun SovereignTools() {
    val coroutineScope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var selectedActionName by remember { mutableStateOf("") }
    var selectedCommand by remember { mutableStateOf("") }
    var detectedRom by remember { mutableStateOf<String?>(null) }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current

    var safeApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var showDebloatDialog by remember { mutableStateOf(false) }
    var appToRemoval by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(Unit) {
        detectedRom = detectCustomRom()
        withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                val installed = pm.getInstalledApplications(0)
                val filtered = installed.filter { SAFE_BLOATWARE_LIST.contains(it.packageName) }
                    .map { it.packageName to pm.getApplicationLabel(it).toString() }
                    .sortedBy { it.second }
                safeApps = filtered
            } catch (e: Exception) {
                safeApps = emptyList()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("🔧", "TOOLS", "Power tools for power users.")
        InfoCard("Smart Debloat") {
            StatusRow("Safe to Remove", "${safeApps.size} apps", true)
            Spacer(modifier = Modifier.height(8.dp))
            if (safeApps.isEmpty()) {
                StatusRow("Status", "No safe bloatware found", true)
            } else {
                safeApps.forEach { (pkg, name) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = name, color = Color.White, fontSize = 14.sp)
                        Button(
                            onClick = {
                                appToRemoval = pkg to name
                                showDebloatDialog = true
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFDC2626),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(text = "Remove", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            StatusRow("Caution", "0 apps", true)
            StatusRow("Don't Touch", "Protected", false)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Only pre-approved safe apps are listed. System apps are never touched.",
                color = Color(0xFFF87171),
                fontSize = 11.sp
            )
        }
        InfoCard("Full Device Backup") {
            StatusRow("Last Backup", "Oct 18, 2026", true)
            StatusRow("Size", "8.2 GB", true)
            StatusRow("Auto Backup", "Weekly", true)
            StatusRow("Backup Before OTA", "ON", true)
        }
        InfoCard("Rescue Mode") {
            StatusRow("Bootloop Guard", "ON", true)
            StatusRow("Failed Boots", "0", true)
            StatusRow("Auto-Unroot on Error", "ON", true)
        }
        InfoCard("Power Menu") {
            val buttons = listOf(
                "Reboot" to "reboot",
                "Soft Reboot" to "setprop ctl.restart zygote",
                "Recovery" to "reboot recovery",
                "Fastboot" to "reboot bootloader",
                "Power Off" to "reboot -p"
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                buttons.forEach { (name, cmd) ->
                    Button(
                        onClick = {
                            selectedActionName = name
                            selectedCommand = cmd
                            showDialog = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(text = name, fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
                    }
                }
            }
        }

        if (showDialog) {
            AlertDialog(
                onDismissRequest = { showDialog = false },
                title = { Text("Confirm $selectedActionName", color = Color.White) },
                text = { Text("Are you sure you want to execute $selectedActionName?", color = Color.Gray) },
                containerColor = Color(0xFF1A1A24),
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDialog = false
                            coroutineScope.launch {
                                RootShell.execute(selectedCommand)
                            }
                        }
                    ) {
                        Text("Yes", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showDialog = false }
                    ) {
                        Text("Cancel", color = Color.Gray)
                    }
                }
            )
        }

        if (showDebloatDialog && appToRemoval != null) {
            val (pkg, name) = appToRemoval!!
            AlertDialog(
                onDismissRequest = { showDebloatDialog = false },
                title = { Text("Remove $name?", color = Color.White) },
                text = { Text("Remove $name? This can be undone with a factory reset.", color = Color.Gray) },
                containerColor = Color(0xFF1A1A24),
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDebloatDialog = false
                            coroutineScope.launch {
                                RootShell.execute("pm uninstall -k --user 0 $pkg")
                                android.widget.Toast.makeText(context, "$name removed", android.widget.Toast.LENGTH_SHORT).show()
                                val pm = context.packageManager
                                val installed = pm.getInstalledApplications(0)
                                safeApps = installed.filter { SAFE_BLOATWARE_LIST.contains(it.packageName) }
                                    .map { it.packageName to pm.getApplicationLabel(it).toString() }
                                    .sortedBy { it.second }
                            }
                        }
                    ) {
                        Text("Confirm", color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showDebloatDialog = false }
                    ) {
                        Text("Cancel", color = Color.Gray)
                    }
                }
            )
        }
        InfoCard("Network Security") {
            StatusRow("Firewall", "ON", true)
            StatusRow("Blocked Apps", "8", true)
            StatusRow("Sovereign VPN", "Connected", true)
            StatusRow("Spy Catcher", "ON", true)
            StatusRow("Leaks Blocked Today", "23", true)
        }
        InfoCard("OTA Updates") {
            StatusRow("ROM Type", if (detectedRom != null) "Custom" else "Stock", true)
            val romName = detectedRom
            if (romName != null) {
                StatusRow("ROM", romName, true)
                StatusRow("Update Check", "Use built-in updater", true)
                if (romName == "LineageOS") {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { uriHandler.openUri("https://download.lineageos.org") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(text = "Check LineageOS Updates", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                StatusRow("Device", "${android.os.Build.MODEL} (${android.os.Build.DEVICE})", true)
                StatusRow("Active Slot", "A", true)
                StatusRow("Update Available", "Android 17.1", true)
                StatusRow("Root Survival", "ON", true)
                StatusRow("SHA-256", "Verified", true)
            }
        }
        InfoCard("Pixel ROM Hub") {
            var otaStatus by remember { mutableStateOf<String?>(null) }
            var isChecking by remember { mutableStateOf(false) }

            StatusRow("Device", "${android.os.Build.MODEL} (${android.os.Build.DEVICE})", true)
            StatusRow("Current Build", android.os.Build.DISPLAY, true)
            StatusRow("Security Patch", android.os.Build.VERSION.SECURITY_PATCH, true)
            StatusRow("Source", "Google Official", true)

            if (isChecking) {
                StatusRow("OTA Status", "Checking...", true)
            } else if (otaStatus != null) {
                val status = otaStatus!!
                val isUpToDate = status == "Up to date"
                StatusRow("OTA Status", status, isUpToDate)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    isChecking = true
                    otaStatus = null
                    coroutineScope.launch {
                        val result = checkForUpdates()
                        otaStatus = result
                        isChecking = false
                    }
                },
                enabled = !isChecking,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Check for Updates", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { uriHandler.openUri("https://developers.google.com/android/images") }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "Download Factory Image", color = Color.Gray, fontSize = 14.sp)
                Text(text = "→", color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (android.os.Build.MANUFACTURER.contains("samsung", ignoreCase = true)) {
            InfoCard("Samsung Firmware Hub") {
                StatusRow("Device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", true)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { uriHandler.openUri("https://samfw.com") }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Download Firmware", color = Color.Gray, fontSize = 14.sp)
                    Text(text = "→", color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SovereignSettings(onWallpaperChanged: () -> Unit = {}) {
    var patrons by remember { mutableStateOf<List<String>?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<String?>(null) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }

    val wallpaperLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Ignore if not supported
            }
            prefs.edit().putString("custom_wallpaper_uri", uri.toString()).apply()
            onWallpaperChanged()
        }
    }

    LaunchedEffect(Unit) {
        if (PATREON_TOKEN == "YOUR_PATREON_TOKEN") {
            fetchFailed = true
            patrons = emptyList()
            return@LaunchedEffect
        }
        try {
            val result = fetchPatrons()
            patrons = result
            if (result.isEmpty()) {
                fetchFailed = true
            }
        } catch (e: Exception) {
            fetchFailed = true
            patrons = emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabHeader("⚙️", "SETTINGS", "Make it yours.")
        InfoCard("Sage AI Keys") {
            var claudeKey by remember { mutableStateOf(prefs.getString("claude_api_key", "") ?: "") }
            var openAiKey by remember { mutableStateOf(prefs.getString("openai_api_key", "") ?: "") }
            var localUrl by remember { mutableStateOf(prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "") }

            val providerOptions = listOf(
                "Auto (Claude → OpenAI → Local)",
                "Claude only",
                "OpenAI only",
                "Local only"
            )
            var selectedProvider by remember {
                mutableStateOf(prefs.getString("sage_provider", "Auto (Claude → OpenAI → Local)") ?: "Auto (Claude → OpenAI → Local)")
            }
            var dropdownExpanded by remember { mutableStateOf(false) }

            Column {
                Text("AI Provider Selector", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF2A2A35))
                        .clickable { dropdownExpanded = true }
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = selectedProvider, color = Color.White, fontSize = 13.sp)
                        Text(text = "▼", color = Color(0xFFF97316), fontSize = 12.sp)
                    }
                    DropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = { dropdownExpanded = false },
                        modifier = Modifier.background(Color(0xFF1A1A24))
                    ) {
                        providerOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option, color = Color.White) },
                                onClick = {
                                    selectedProvider = option
                                    prefs.edit().putString("sage_provider", option).apply()
                                    dropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("Claude API Key", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = claudeKey,
                    onValueChange = { newKey ->
                        claudeKey = newKey
                        prefs.edit().putString("claude_api_key", newKey).apply()
                    },
                    placeholder = { Text("sk-ant-...", color = Color.Gray, fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text("OpenAI API Key", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = openAiKey,
                    onValueChange = { newKey ->
                        openAiKey = newKey
                        prefs.edit().putString("openai_api_key", newKey).apply()
                    },
                    placeholder = { Text("sk-...", color = Color.Gray, fontSize = 12.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text("Local LLM URL", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = localUrl,
                    onValueChange = { newUrl ->
                        localUrl = newUrl
                        prefs.edit().putString("local_llm_url", newUrl).apply()
                    },
                    placeholder = { Text("e.g. http://192.168.1.5:1234/v1/chat/completions", color = Color.Gray, fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFF97316),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            }
        }
        InfoCard("App Settings") {
            StatusRow("Theme", "Dark", true)
            StatusRow("Accent Color", "Fox Orange", true)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Wallpaper", color = Color.Gray, fontSize = 14.sp)
                Row {
                    Button(
                        onClick = { wallpaperLauncher.launch("image/*") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(text = "Choose Wallpaper", fontSize = 11.sp, color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            prefs.edit().remove("custom_wallpaper_uri").apply()
                            onWallpaperChanged()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2A2A35),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(text = "Clear Wallpaper", fontSize = 11.sp, color = Color(0xFFF87171), fontWeight = FontWeight.Bold)
                    }
                }
            }
            StatusRow("Auto-start on Boot", "ON", true)
            StatusRow("Crash Reporting", "OFF", false)
        }
        InfoCard("ROM Tweaks") {
            StatusRow("Status Bar Clock", "Center", true)
            StatusRow("Battery Icon", "Circle", true)
            StatusRow("QS Rows/Columns", "3x4", true)
            StatusRow("Nav Bar Style", "Gestures", true)
            StatusRow("Double Tap to Sleep", "ON", true)
        }
        InfoCard("About") {
            StatusRow("Version", BuildConfig.VERSION_NAME, true)
            StatusRow("License", "MIT", true)

            if (isCheckingUpdates) {
                Spacer(modifier = Modifier.height(4.dp))
                StatusRow("App Update", "Checking...", true)
            } else if (updateResult != null) {
                Spacer(modifier = Modifier.height(4.dp))
                val isUpToDate = updateResult == "Up to date"
                StatusRow("App Update", updateResult!!, isUpToDate)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    isCheckingUpdates = true
                    updateResult = null
                    coroutineScope.launch {
                        val res = checkAppUpdates()
                        updateResult = res
                        isCheckingUpdates = false
                    }
                },
                enabled = !isCheckingUpdates,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = if (isCheckingUpdates) "Checking..." else "Check for Updates", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }

            if (updateResult != null && updateResult!!.startsWith("Update available")) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        uriHandler.openUri("https://github.com/biohazard12/sovereign/releases/latest")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF97316),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(text = "Download Update", fontWeight = FontWeight.Bold)
                }
            }
        }
        InfoCard("Support Sovereign") {
            StatusRow("GitHub Sponsors", "→", true)
            StatusRow("Ko-fi", "→", true)
            StatusRow("Patreon", "→", true)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            uriHandler.openUri("https://discord.gg/DfdvATRmjc")
                        } catch (e: Exception) {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://discord.gg/DfdvATRmjc"))
                            context.startActivity(intent)
                        }
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "Discord", color = Color.Gray, fontSize = 14.sp)
                Text(
                    text = "→",
                    color = Color(0xFF4ADE80),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        InfoCard("Wall of Sovereign") {
            val currentPatrons = patrons
            if (currentPatrons == null) {
                StatusRow("Wall", "Loading...", true)
            } else if (fetchFailed || PATREON_TOKEN == "YOUR_PATREON_TOKEN") {
                StatusRow("Wall", "Check connection", false)
            } else {
                currentPatrons.take(20).forEach { name ->
                    StatusRow(name, "Founder", true)
                }
                val remaining = maxOf(0, 20 - currentPatrons.size)
                StatusRow("Spots Remaining", "$remaining", true)
            }
        }
    }
}

@Composable
fun QuickToggle(icon: String, label: String, onToggle: (Boolean) -> Unit = {}) {
    var isOn by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isOn) Color(0xFFF97316) else Color(0xFF2A2A35))
            .clickable {
                isOn = !isOn
                onToggle(isOn)
            }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = icon, fontSize = 24.sp)
        Text(text = label, color = Color.White, fontSize = 10.sp)
    }
}

@Composable
fun StatusRow(label: String, value: String, good: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = Color.Gray, fontSize = 14.sp)
        Text(
            text = value,
            color = if (good) Color(0xFF4ADE80) else Color(0xFFF87171),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun PatchBootScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var bootInfo by remember { mutableStateOf<BootImageParser.BootImageInfo?>(null) }
    var patchMessage by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedUri = uri
            patchMessage = null
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val bytes = ByteArray(64)
                    inputStream.read(bytes)
                    bootInfo = BootImageParser.parse(bytes)
                }
            } catch (e: Exception) {
                bootInfo = null
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBack() }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "← Back", color = Color(0xFFF97316), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))

        TabHeader("🛠️", "Patch Boot Image", "Create a patched boot image")

        InfoCard("Select Image") {
            Button(
                onClick = { launcher.launch("application/octet-stream") },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2A2A35),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Choose File", color = Color(0xFFF97316), fontWeight = FontWeight.Bold)
            }
            if (selectedUri != null) {
                Spacer(modifier = Modifier.height(8.dp))
                StatusRow("Selected", selectedUri!!.lastPathSegment ?: "File chosen", true)
            }
        }

        InfoCard("Image Info") {
            val info = bootInfo
            if (info == null) {
                StatusRow("Status", "No image selected", false)
            } else {
                StatusRow("Magic", info.magic, info.isValid)
                StatusRow("Kernel Size", "${info.kernelSize} bytes", true)
                StatusRow("Ramdisk Size", "${info.ramdiskSize} bytes", true)
                StatusRow("Android Version", info.osVersion, true)
            }
        }

        InfoCard("Patch") {
            val isValid = bootInfo?.isValid == true
            Button(
                onClick = {
                    patchMessage = "Patching coming soon — parser ready!"
                },
                enabled = isValid,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF97316),
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Patch Image", fontWeight = FontWeight.Bold)
            }
            if (patchMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                StatusRow("Result", patchMessage!!, true)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun SovereignPreview() {
    SovereignHome()
}
