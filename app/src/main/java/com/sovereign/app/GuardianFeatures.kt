package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
// App Guardian (Dec 4, 2026): a permission & risk audit for installed
// apps. Report-only and honest by design: every flag comes from
// Android's own records - installer source, active device admins,
// accessibility / notification-listener grants, draw-over-apps,
// granted dangerous permissions, the debuggable flag, targetSdk.
// It is NOT a virus scanner and never claims to be one.
//
// Entry point: the "App Guardian" button inside Stage3ShizukuCard
// opens GuardianScreen in a full-screen dialog, next to the
// Toolbox II button.

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val GD_BG = Color(0xFF17171D)
private val GD_PANEL = Color(0xFF2A2A35)
private val GD_GRAY = Color(0xFF9CA3AF)
private val GD_AMBER = Color(0xFFF59E0B)
private val GD_GREEN = Color(0xFF4ADE80)
private val GD_RED = Color(0xFFF87171)

@Composable
private fun GdButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = GD_PANEL),
        shape = RoundedCornerShape(8.dp)
    ) { Text(text, fontSize = 12.sp, color = Color.White) }
}

private enum class GdTier(val label: String) {
    NEEDS_LOOK("Needs a look"),
    WORTH_KNOWING("Worth knowing"),
    CLEAN("Clean"),
    SELF("Sovereign")
}

private data class GdApp(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap?,
    val isSystem: Boolean,
    val installerText: String,
    val sideloaded: Boolean,
    val powerFlags: List<String>,
    val notes: List<String>,
    val dangerousGrants: List<String>,
    val targetSdk: Int,
    val sourceDir: String,
    val tier: GdTier
)

// Dangerous permissions Guardian reports in plain words, in the order
// they should be listed.
private val GD_DANGEROUS: List<Pair<String, Int>> = listOf(
    Manifest.permission.READ_SMS to R.string.gd_perm_read_sms,
    Manifest.permission.SEND_SMS to R.string.gd_perm_send_sms,
    Manifest.permission.RECEIVE_SMS to R.string.gd_perm_receive_sms,
    Manifest.permission.READ_CALL_LOG to R.string.gd_perm_call_log,
    Manifest.permission.READ_CONTACTS to R.string.gd_perm_contacts,
    Manifest.permission.ACCESS_FINE_LOCATION to R.string.gd_perm_location,
    Manifest.permission.RECORD_AUDIO to R.string.gd_perm_mic,
    Manifest.permission.CAMERA to R.string.gd_perm_camera
)

private fun gdInstallerOf(pm: PackageManager, pkg: String): String? {
    return try {
        if (Build.VERSION.SDK_INT >= 30) {
            pm.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
        }
    } catch (e: Exception) { null }
}

private fun gdCanDrawOverlays(context: Context, pkg: String, uid: Int): Boolean {
    return try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, pkg)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, pkg)
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }
}

private fun gdSha256(path: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    FileInputStream(File(path)).use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

// ------------------------------------------------------------------ audit

private fun auditGuardian(context: Context): List<GdApp> {
    val pm = context.packageManager
    val infos = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        }
    } catch (e: Exception) { emptyList() }

    // Device admins (check 2)
    val adminPkgs: Set<String> = try {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        dpm.getActiveAdmins()?.map { it.packageName }?.toSet() ?: emptySet()
    } catch (e: Exception) { emptySet() }

    // Accessibility services enabled (check 3): the secure setting plus
    // the AccessibilityManager's own enabled list, unioned.
    val a11yPkgs = mutableSetOf<String>()
    try {
        val raw = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        if (!raw.isNullOrBlank()) {
            raw.split(':').forEach { part ->
                ComponentName.unflattenFromString(part)?.let { a11yPkgs.add(it.packageName) }
            }
        }
    } catch (e: Exception) { }
    try {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .forEach { info ->
                try {
                    info.resolveInfo?.serviceInfo?.packageName?.let { a11yPkgs.add(it) }
                } catch (e: Exception) { }
            }
    } catch (e: Exception) { }

    // Notification listeners (check 4)
    val listenerPkgs = mutableSetOf<String>()
    try {
        val raw = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        )
        if (!raw.isNullOrBlank()) {
            raw.split(':').forEach { part ->
                ComponentName.unflattenFromString(part)?.let { listenerPkgs.add(it.packageName) }
            }
        }
    } catch (e: Exception) { }

    val apps = infos.mapNotNull { pi ->
        val ai = pi.applicationInfo ?: return@mapNotNull null
        val pkg = pi.packageName
        val isSelf = pkg == "com.sovereign.app"
        val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

        // Check 1: installer source
        val installer = gdInstallerOf(pm, pkg)
        val sideloaded = !isSystem && installer != "com.android.vending"
        val installerText = when {
            isSystem -> context.getString(R.string.gd_system_app)
            installer == "com.android.vending" -> "Google Play"
            installer == null -> context.getString(R.string.gd_no_installer)
            else -> try {
                pm.getApplicationLabel(pm.getApplicationInfo(installer, 0)).toString()
            } catch (e: Exception) { installer }
        }

        // Checks 2-5: the powerful accesses
        val power = mutableListOf<String>()
        if (adminPkgs.contains(pkg)) {
            power.add(context.getString(R.string.gd_power_admin))
        }
        if (a11yPkgs.contains(pkg)) {
            power.add(context.getString(R.string.gd_power_a11y))
        }
        if (listenerPkgs.contains(pkg)) {
            power.add(context.getString(R.string.gd_power_notif))
        }
        if (gdCanDrawOverlays(context, pkg, ai.uid)) {
            power.add(context.getString(R.string.gd_power_overlay))
        }

        // Check 6: granted dangerous permissions
        val granted = mutableSetOf<String>()
        val perms = pi.requestedPermissions
        val pflags = pi.requestedPermissionsFlags
        if (perms != null && pflags != null) {
            for (i in perms.indices) {
                if (i < pflags.size &&
                    (pflags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                ) {
                    granted.add(perms[i])
                }
            }
        }
        val dangerous = GD_DANGEROUS.filter { granted.contains(it.first) }.map { context.getString(it.second) }
        val hasSms = listOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        ).any { granted.contains(it) }
        val hasInternet = granted.contains(Manifest.permission.INTERNET)

        // Checks 7-8 plus plain-language notes
        val debuggable = (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val oldTarget = ai.targetSdkVersion < 28
        val notes = mutableListOf<String>()
        if (sideloaded) {
            notes.add(context.getString(R.string.gd_note_sideloaded, installerText))
        }
        if (debuggable) {
            notes.add(context.getString(R.string.gd_note_debuggable))
        }
        if (oldTarget) {
            notes.add(context.getString(R.string.gd_note_oldtarget, ai.targetSdkVersion))
        }
        if (hasSms && hasInternet) {
            notes.add(context.getString(R.string.gd_note_sms_internet))
        }

        val tier = when {
            isSelf -> GdTier.SELF
            power.isNotEmpty() || (sideloaded && dangerous.isNotEmpty()) -> GdTier.NEEDS_LOOK
            sideloaded || debuggable || oldTarget || dangerous.isNotEmpty() ->
                GdTier.WORTH_KNOWING
            else -> GdTier.CLEAN
        }

        val iconBmp = try {
            val drawable = pm.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, 72, 72)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        } catch (e: Exception) { null }

        GdApp(
            label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pkg },
            packageName = pkg,
            icon = iconBmp,
            isSystem = isSystem,
            installerText = installerText,
            sideloaded = sideloaded,
            powerFlags = power,
            notes = notes,
            dangerousGrants = dangerous,
            targetSdk = ai.targetSdkVersion,
            sourceDir = ai.sourceDir ?: "",
            tier = tier
        )
    }
    return apps.sortedWith(
        compareBy<GdApp> { it.tier.ordinal }.thenBy { it.label.lowercase() }
    )
}

// ------------------------------------------------------------------ screen

@Composable
private fun GdChip(tier: GdTier) {
    val color = when (tier) {
        GdTier.NEEDS_LOOK -> GD_RED
        GdTier.WORTH_KNOWING -> GD_AMBER
        GdTier.CLEAN -> GD_GREEN
        GdTier.SELF -> GD_GRAY
    }
    Text(
        stringResource(
            when (tier) {
                GdTier.NEEDS_LOOK -> R.string.gd_tier_needs
                GdTier.WORTH_KNOWING -> R.string.gd_tier_worth
                GdTier.CLEAN -> R.string.gd_tier_clean
                GdTier.SELF -> R.string.gd_tier_self
            }
        ),
        fontSize = 10.sp,
        color = Color(0xFF17171D),
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
fun GuardianScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var results by remember { mutableStateOf<List<GdApp>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var hashes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun runScan() {
        scanning = true
        scope.launch {
            val found = withContext(Dispatchers.IO) { auditGuardian(context) }
            results = found
            scanning = false
        }
    }

    Surface(color = GD_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GdButton(stringResource(R.string.gd_back)) { onBack() }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        stringResource(R.string.app_guardian),
                        fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White
                    )
                    Text(
                        stringResource(R.string.permission_risk_audit_not_a_virus_scanner),
                        fontSize = 11.sp, color = GD_GRAY
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            val list = results
            if (list == null) {
                Column {
                    Text(
                        stringResource(R.string.gd_scan_intro),
                        fontSize = 12.sp, color = GD_GRAY
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    GdButton(if (scanning) stringResource(R.string.gd_scanning_btn) else stringResource(R.string.gd_run_scan), enabled = !scanning) {
                        runScan()
                    }
                    if (scanning) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(stringResource(R.string.scanning_installed_apps), fontSize = 12.sp, color = GD_GRAY)
                    }
                }
            } else {
                val needs = list.count { it.tier == GdTier.NEEDS_LOOK }
                val worth = list.count { it.tier == GdTier.WORTH_KNOWING }
                val clean = list.count { it.tier == GdTier.CLEAN }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.fmt_scanned_n_apps, list.size),
                            fontSize = 13.sp, color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            stringResource(R.string.fmt_guardian_counts, needs, worth, clean),
                            fontSize = 11.sp, color = GD_GRAY
                        )
                        Text(
                            stringResource(R.string.needs_a_look_holds_a_powerful_access_or_was_side),
                            fontSize = 10.sp, color = GD_GRAY
                        )
                    }
                    GdButton(if (scanning) stringResource(R.string.gd_scanning_btn) else stringResource(R.string.gd_rescan), enabled = !scanning) {
                        runScan()
                    }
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
                val filtered = list.filter {
                    query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.packageName }) { app ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    expanded =
                                        if (expanded == app.packageName) null else app.packageName
                                }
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
                                    Text(
                                        app.packageName, fontSize = 10.sp, color = GD_GRAY
                                    )
                                }
                                GdChip(app.tier)
                            }
                            if (expanded == app.packageName) {
                                Spacer(modifier = Modifier.height(6.dp))
                                if (app.tier == GdTier.SELF) {
                                    Text(
                                        stringResource(R.string.this_is_sovereign_itself_guardian_does_not_grade),
                                        fontSize = 11.sp, color = GD_GRAY
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                Text(
                                    stringResource(R.string.fmt_installer, app.installerText),
                                    fontSize = 11.sp, color = GD_GRAY
                                )
                                Text(
                                    stringResource(R.string.fmt_targets_api, app.targetSdk),
                                    fontSize = 11.sp, color = GD_GRAY
                                )
                                app.powerFlags.forEach { flag ->
                                    Text(
                                        "- $flag",
                                        fontSize = 11.sp, color = GD_RED
                                    )
                                }
                                app.notes.forEach { note ->
                                    Text(
                                        "- $note",
                                        fontSize = 11.sp, color = GD_AMBER
                                    )
                                }
                                if (app.dangerousGrants.isNotEmpty()) {
                                    Text(
                                        stringResource(R.string.granted_dangerous_permissions) +
                                            app.dangerousGrants.joinToString(", "),
                                        fontSize = 11.sp, color = Color.White
                                    )
                                }
                                if (app.powerFlags.isEmpty() && app.notes.isEmpty() &&
                                    app.dangerousGrants.isEmpty() && app.tier != GdTier.SELF
                                ) {
                                    Text(
                                        stringResource(R.string.nothing_flagged_in_android_s_records_for_this_ap),
                                        fontSize = 11.sp, color = GD_GRAY
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                val hash = hashes[app.packageName]
                                if (hash == null) {
                                    GdButton(stringResource(R.string.gd_compute_fp)) {
                                        hashes = hashes + (app.packageName to context.getString(R.string.gd_computing))
                                        scope.launch {
                                            val h = withContext(Dispatchers.IO) {
                                                try { gdSha256(app.sourceDir) }
                                                catch (e: Exception) { context.getString(R.string.gd_cant_read_apk) }
                                            }
                                            hashes = hashes + (app.packageName to h)
                                        }
                                    }
                                } else {
                                    Text(
                                        stringResource(R.string.apk_sha_256),
                                        fontSize = 11.sp, color = GD_GRAY
                                    )
                                    Text(
                                        hash,
                                        fontSize = 10.sp, color = Color.White,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (hash.length == 64) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        GdButton(stringResource(R.string.gd_copy_fp)) {
                                            clipboard.setText(AnnotatedString(hash))
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    GdButton(stringResource(R.string.gd_app_settings)) {
                                        try {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                    Uri.parse("package:${app.packageName}")
                                                )
                                            )
                                        } catch (e: Exception) { }
                                    }
                                    if (!app.isSystem && app.tier != GdTier.SELF) {
                                        GdButton(stringResource(R.string.gd_uninstall)) {
                                            try {
                                                context.startActivity(
                                                    Intent(
                                                        Intent.ACTION_DELETE,
                                                        Uri.parse("package:${app.packageName}")
                                                    )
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
    }
}
