package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Feature pack (v61): the founder's ten-idea round, built as expandable
 * cards inside their host tabs. Every card follows the house rule: real
 * data or an honest "can't" - no placeholder UI. Second Space is NOT in
 * this pack: provisioning a managed profile needs a supervised first run
 * on the founder's only phone, so it ships as its own build later.
 */

private val FP_RED = Color(0xFFF87171)
private val FP_GREEN = Color(0xFF4ADE80)

@Composable
private fun FeatureCard(title: String, blurb: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    InfoCard(title) {
        val theme = currentTheme()
        if (!open) {
            Text(blurb, color = theme.mutedText, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(onClick = { open = true }) {
                Text(stringResource(R.string.open), color = theme.accent, fontWeight = FontWeight.Bold)
            }
        } else {
            content()
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(onClick = { open = false }) {
                Text(stringResource(R.string.close), color = theme.mutedText)
            }
        }
    }
}

// fmtBytes: shared with Sovereign.kt (same package).

// ---------------------------------------------------------------------
// 1. Module X-Ray (Modules): read a module zip BEFORE it installs.
// ---------------------------------------------------------------------

private data class XRayFlag(val file: String, val pattern: String, val line: String)

private val XRAY_RULES: List<Pair<Regex, String>> = listOf(
    Regex("""rm\s+-rf\s+/(\s|$|\*)""") to "recursive delete of the root filesystem",
    Regex("""\bmkfs\b""") to "formats a filesystem",
    Regex("""of=/dev/block""") to "writes raw data to a block device",
    Regex("""/dev/block/by-name""") to "touches a named partition directly",
    Regex("""setenforce\s+0""") to "turns SELinux enforcement off",
    Regex("""(curl|wget)\b[^|]*\|\s*(sh|bash)""") to "downloads code and pipes it into a shell",
    Regex("""base64\s+(-d|--decode)[^|]*\|\s*(sh|bash)""") to "decodes base64 and pipes it into a shell",
    Regex("""reboot\s+(recovery|bootloader|fastboot|download)""") to "reboots into a special mode",
    Regex("""pm\s+uninstall""") to "uninstalls apps",
    Regex("""chmod\s+777\s+/""") to "makes a system path world-writable"
)

@Composable
fun ModuleXRayCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var scanning by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    var flags by remember { mutableStateOf<List<XRayFlag>>(emptyList()) }
    var fileLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var scannedZip by remember { mutableStateOf<File?>(null) }
    var installResult by remember { mutableStateOf<String?>(null) }
    // Install gate (1.0.17): true while the unsigned-module
    // confirmation for the scanned zip is up.
    var confirmUnsigned by remember { mutableStateOf(false) }

    fun doXRayInstall(zip: File) {
        scope.launch {
            installResult = context.getString(R.string.fp_installing)
            installResult = ModuleEngine.installZip(context, zip)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scanning = true
        report = null
        flags = emptyList()
        fileLines = emptyList()
        installResult = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val zip = ModuleEngine.copyPickedZip(context, uri)
                if (zip == null) {
                    Triple(context.getString(R.string.fp_couldnt_read_zip), emptyList<XRayFlag>(), emptyList<String>())
                } else {
                    scannedZip = zip
                    val dir = ModuleEngine.unpackModuleZip(context, zip)
                    if (dir == null) {
                        Triple(context.getString(R.string.fp_couldnt_unpack_zip), emptyList<XRayFlag>(), emptyList<String>())
                    } else {
                        val foundFlags = mutableListOf<XRayFlag>()
                        val lines = mutableListOf<String>()
                        var propText: String? = null
                        dir.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(dir).path }
                            .forEach { f ->
                                val rel = f.relativeTo(dir).path
                                lines.add("$rel  (${fmtBytes(f.length())})")
                                if (f.name == "module.prop") {
                                    propText = try { f.readText() } catch (e: Exception) { null }
                                }
                                val isScript = f.extension in setOf("sh", "prop", "rc") ||
                                    f.name in setOf("customize.sh", "service.sh", "post-fs-data.sh", "install.sh")
                                if (isScript) {
                                    val text = try { f.readText() } catch (e: Exception) { "" }
                                    for (line in text.lines()) {
                                        for ((regex, why) in XRAY_RULES) {
                                            if (regex.containsMatchIn(line)) {
                                                foundFlags.add(XRayFlag(rel, why, line.trim().take(110)))
                                            }
                                        }
                                    }
                                } else if (f.extension in setOf("so", "bin", "ko") || (f.canExecute() && f.extension.isEmpty())) {
                                    lines.add(context.getString(R.string.fp_binary_payload))
                                }
                            }
                        val prop = propText?.let { ModuleEngine.parseModuleProp(it) }
                        val head = if (prop != null) {
                            "Module: ${prop["name"] ?: prop["id"] ?: "unknown"}  ·  id ${prop["id"] ?: "?"}  ·  v${prop["version"] ?: "?"}"
                        } else {
                            context.getString(R.string.fp_no_moduleprop)
                        }
                        Triple(head, foundFlags, lines)
                    }
                }
            }
            report = outcome.first
            flags = outcome.second
            fileLines = outcome.third
            scanning = false
        }
    }

    FeatureCard(
        stringResource(R.string.fp_module_xray_title),
        stringResource(R.string.fp_module_xray_desc)
    ) {
        M3Button(
            onClick = { picker.launch("*/*") },
            enabled = !scanning,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) {
            Text(if (scanning) stringResource(R.string.fp_scanning) else stringResource(R.string.fp_pick_module_zip), fontWeight = FontWeight.Bold)
        }
        if (report != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(report!!, color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (flags.isEmpty()) {
                Text(
                    stringResource(R.string.fp_no_red_flags, fileLines.count { !it.startsWith("   ^") }),
                    color = FP_GREEN, fontSize = 13.sp
                )
            } else {
                Text(stringResource(R.string.fmt_red_flags, flags.size), color = FP_RED, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                for (fl in flags.take(20)) {
                    Text("• ${fl.file}: ${fl.pattern}", color = FP_RED, fontSize = 12.sp)
                    Text("    ${fl.line}", color = theme.mutedText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                fileLines.take(60).joinToString("\n"),
                color = theme.mutedText, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
            if (fileLines.size > 60) {
                Text(stringResource(R.string.fmt_and_n_more_files, fileLines.size - 60), color = theme.mutedText, fontSize = 11.sp)
            }
            if (scannedZip != null) {
                Spacer(modifier = Modifier.height(8.dp))
                M3Button(
                    onClick = {
                        val zip = scannedZip!!
                        scope.launch {
                            // Install gate (1.0.17): a picked zip goes
                            // through the same gate as the Store's
                            // Install from storage — the zip's own
                            // module.prop names the release, so a
                            // catalog module is checked against its
                            // published signature and the verified
                            // revocation list; anything unverifiable
                            // asks first, and a mismatched signature
                            // or a revoked release never installs.
                            installResult = context.getString(R.string.fp_checking_module)
                            val decision = withContext(Dispatchers.IO) {
                                val catalog = ModuleRepositoryClient.fetchAvailableModules()
                                val revocations = ModuleRevocationClient.load(context)
                                val prop = ModuleInstallGate.readModuleProp(zip)
                                val id = prop?.get("id")
                                val versionCode = prop?.get("versionCode")?.toLongOrNull() ?: 0L
                                val catalogModule = id?.let { cid ->
                                    catalog.firstOrNull { it.id == cid }
                                }
                                val revoked = id != null &&
                                    revocations.revocationFor(id, versionCode) != null
                                val bytes = try { zip.readBytes() } catch (e: Exception) { null }
                                val state = if (bytes != null) {
                                    ModuleSigning.stateFor(catalogModule?.signature, bytes)
                                } else {
                                    ModuleSigning.State.SIGNED_UNVERIFIED
                                }
                                ModuleInstallGate.decide(
                                    ModuleInstallGate.Source.LOCAL, state, revoked
                                )
                            }
                            when (decision) {
                                is ModuleInstallGate.Decision.Block ->
                                    installResult = decision.reason
                                ModuleInstallGate.Decision.NeedsConfirmation -> {
                                    installResult = null
                                    confirmUnsigned = true
                                }
                                ModuleInstallGate.Decision.Allow -> doXRayInstall(zip)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText)
                ) {
                    Text(stringResource(R.string.install_this_module), fontWeight = FontWeight.Bold)
                }
                if (installResult != null) {
                    Text(installResult!!, color = theme.bodyText, fontSize = 12.sp)
                }
            }
        }
    }

    if (confirmUnsigned) {
        val zip = scannedZip
        AlertDialog(
            onDismissRequest = {
                confirmUnsigned = false
                installResult = context.getString(R.string.fp_install_cancelled)
            },
            title = { Text(ModuleInstallGate.CONFIRM_TITLE) },
            text = { Text(ModuleInstallGate.CONFIRM_BODY) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnsigned = false
                        if (zip != null) doXRayInstall(zip)
                    }
                ) {
                    Text(stringResource(R.string.install_anyway))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmUnsigned = false
                        installResult = context.getString(R.string.fp_install_cancelled)
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

// ---------------------------------------------------------------------
// 10. Wakelock Detective (Boost): who is holding the phone awake.
// ---------------------------------------------------------------------

@Composable
fun WakelockCard() {
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var heldNow by remember { mutableStateOf<List<String>?>(null) }
    var history by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }

    FeatureCard(
        stringResource(R.string.fp_wakelock_title),
        stringResource(R.string.fp_wakelock_desc)
    ) {
        M3Button(
            onClick = {
                if (scanning) return@M3Button
                scanning = true
                scope.launch {
                    val power = RootShell.execute("dumpsys power")
                    heldNow = if (power.startsWith("Error")) {
                        listOf(context.getString(R.string.fp_couldnt_read_power, power))
                    } else {
                        val lines = power.lines()
                        val start = lines.indexOfFirst { it.contains("Wake Locks:") }
                        if (start < 0) {
                            listOf(context.getString(R.string.fp_no_wakelock_section))
                        } else {
                            val out = mutableListOf<String>()
                            for (i in start + 1 until lines.size) {
                                val l = lines[i].trim()
                                if (l.isEmpty() || !lines[i].startsWith(" ") && !lines[i].startsWith("\t")) break
                                if (l.isNotEmpty()) out.add(l)
                                if (out.size >= 15) break
                            }
                            if (out.isEmpty()) listOf(context.getString(R.string.fp_no_wakelocks_held)) else out
                        }
                    }
                    val stats = RootShell.execute("dumpsys batterystats | grep -i \"wake lock\" | head -n 40")
                    history = when {
                        stats.startsWith("Error") -> context.getString(R.string.fp_battery_stats_unavail, stats)
                        stats.isBlank() -> context.getString(R.string.fp_no_wakelock_lines)
                        else -> stats
                    }
                    scanning = false
                }
            },
            enabled = !scanning,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) {
            Text(if (scanning) stringResource(R.string.fp_scanning) else stringResource(R.string.fp_scan_wakelocks), fontWeight = FontWeight.Bold)
        }
        if (heldNow != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.held_right_now), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            for (l in heldNow!!) {
                Text(l, color = theme.mutedText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
        if (history != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.from_battery_stats), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(history!!, color = theme.mutedText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

// ---------------------------------------------------------------------
// 2. Permission Baseline & Drift Watcher (Spirit): snapshot the granted
// dangerous permissions per app; later, show exactly what changed.
// ---------------------------------------------------------------------

private fun dangerousGrants(context: Context): Map<String, List<String>> {
    val pm = context.packageManager
    val out = mutableMapOf<String, List<String>>()
    val packages = try {
        pm.getInstalledPackages(0)
    } catch (e: Exception) {
        return out
    }
    for (info in packages) {
        val req = info.requestedPermissions ?: continue
        val granted = mutableListOf<String>()
        for (perm in req) {
            val isDangerous = try {
                val pi = pm.getPermissionInfo(perm, 0)
                (pi.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE) ==
                    android.content.pm.PermissionInfo.PROTECTION_DANGEROUS
            } catch (e: Exception) {
                false
            }
            if (isDangerous && pm.checkPermission(perm, info.packageName) == PackageManager.PERMISSION_GRANTED) {
                granted.add(perm.substringAfterLast('.'))
            }
        }
        if (granted.isNotEmpty()) out[info.packageName] = granted.sorted()
    }
    return out
}

@Composable
fun PermissionDriftCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var status by remember { mutableStateOf<String?>(null) }
    var driftLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val baselineFile = remember { File(context.filesDir, "perm-baseline.json") }

    FeatureCard(
        stringResource(R.string.fp_permdrift_title),
        stringResource(R.string.fp_permdrift_desc)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            M3Button(
                onClick = {
                    if (busy) return@M3Button
                    busy = true
                    scope.launch {
                        val snap = withContext(Dispatchers.IO) { dangerousGrants(context) }
                        val root = JSONObject()
                        root.put("takenAt", System.currentTimeMillis())
                        val apps = JSONObject()
                        for ((pkg, perms) in snap) apps.put(pkg, JSONArray(perms))
                        root.put("apps", apps)
                        withContext(Dispatchers.IO) { baselineFile.writeText(root.toString()) }
                        status = context.getString(R.string.fp_baseline_saved, snap.size)
                        driftLines = emptyList()
                        busy = false
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
            ) { Text(stringResource(R.string.take_baseline), fontWeight = FontWeight.Bold) }
            M3Button(
                onClick = {
                    if (busy) return@M3Button
                    busy = true
                    scope.launch {
                        if (!baselineFile.exists()) {
                            status = context.getString(R.string.fp_no_baseline)
                            busy = false
                            return@launch
                        }
                        val base = withContext(Dispatchers.IO) {
                            val root = JSONObject(baselineFile.readText())
                            val apps = root.getJSONObject("apps")
                            val map = mutableMapOf<String, Set<String>>()
                            val keys = apps.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val arr = apps.getJSONArray(k)
                                map[k] = (0 until arr.length()).map { arr.getString(it) }.toSet()
                            }
                            map
                        }
                        val now = withContext(Dispatchers.IO) { dangerousGrants(context) }
                        val lines = mutableListOf<String>()
                        for ((pkg, perms) in now) {
                            val before = base[pkg] ?: emptySet()
                            for (p in perms) if (p !in before) lines.add(context.getString(R.string.fp_pkg_gained, pkg, p))
                        }
                        for ((pkg, perms) in base) {
                            val after = now[pkg]?.toSet() ?: emptySet()
                            for (p in perms) if (p !in after) lines.add(context.getString(R.string.fp_pkg_lost, pkg, p))
                        }
                        driftLines = lines.sorted()
                        status = if (lines.isEmpty()) {
                            context.getString(R.string.fp_no_drift)
                        } else {
                            context.getString(R.string.fp_n_changes, lines.size)
                        }
                        busy = false
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText)
            ) { Text(stringResource(R.string.check_drift), fontWeight = FontWeight.Bold) }
        }
        if (status != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(status!!, color = theme.bodyText, fontSize = 13.sp)
        }
        for (l in driftLines.take(40)) {
            Text(l, color = if (l.startsWith("+")) FP_RED else FP_GREEN, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        if (driftLines.size > 40) {
            Text(stringResource(R.string.fp_and_n_more_period, driftLines.size - 40), color = theme.mutedText, fontSize = 12.sp)
        }
    }
}

// ---------------------------------------------------------------------
// 5. CorpseFinder (Spirit): leftover data folders of uninstalled apps.
// ---------------------------------------------------------------------

@Composable
fun CorpseFinderCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var corpses by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var confirmPath by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    FeatureCard(
        stringResource(R.string.fp_corpse_title),
        stringResource(R.string.fp_corpse_desc)
    ) {
        M3Button(
            onClick = {
                if (scanning) return@M3Button
                scanning = true
                message = null
                scope.launch {
                    val installed = withContext(Dispatchers.IO) {
                        try {
                            context.packageManager.getInstalledPackages(0).map { it.packageName }.toSet()
                        } catch (e: Exception) {
                            emptySet()
                        }
                    }
                    val found = mutableListOf<Pair<String, String>>()
                    for (base in listOf("/sdcard/Android/data", "/sdcard/Android/media")) {
                        val listing = RootShell.execute("ls -1 $base")
                        if (listing.startsWith("Error")) {
                            message = context.getString(R.string.fp_cant_read_base, base, listing)
                            continue
                        }
                        for (name in listing.lines().map { it.trim() }.filter { it.contains('.') }) {
                            if (name !in installed) {
                                val size = RootShell.execute("du -sh $base/$name | cut -f1")
                                found.add("$base/$name" to if (size.startsWith("Error")) "?" else size.trim())
                            }
                        }
                    }
                    corpses = found
                    scanning = false
                }
            },
            enabled = !scanning,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) { Text(if (scanning) stringResource(R.string.fp_scanning) else stringResource(R.string.fp_scan_leftovers), fontWeight = FontWeight.Bold) }
        if (message != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(message!!, color = FP_RED, fontSize = 12.sp)
        }
        if (corpses != null) {
            Spacer(modifier = Modifier.height(6.dp))
            if (corpses!!.isEmpty()) {
                Text(stringResource(R.string.no_leftovers_every_folder_belongs_to_an_installe), color = FP_GREEN, fontSize = 13.sp)
            } else {
                Text(stringResource(R.string.fmt_leftover_folders, corpses!!.size), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                for ((path, size) in corpses!!) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(path.substringAfterLast('/'), color = theme.bodyText, fontSize = 13.sp)
                            Text("$path · $size", color = theme.mutedText, fontSize = 11.sp)
                        }
                        if (confirmPath == path) {
                            TextButton(onClick = {
                                scope.launch {
                                    val res = RootShell.execute("rm -rf \"$path\" && echo DELETED")
                                    if (res.contains("DELETED")) {
                                        corpses = corpses!!.filter { it.first != path }
                                        Toast.makeText(context, context.getString(R.string.fmt_deleted, path), Toast.LENGTH_SHORT).show()
                                    } else {
                                        message = context.getString(R.string.fp_delete_failed, res)
                                    }
                                    confirmPath = null
                                }
                            }) { Text(stringResource(R.string.confirm_delete), color = FP_RED, fontWeight = FontWeight.Bold) }
                        } else {
                            TextButton(onClick = { confirmPath = path }) {
                                Text(stringResource(R.string.delete), color = FP_RED)
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.deleting_is_permanent_and_goes_through_the_lane),
                    color = theme.mutedText, fontSize = 11.sp
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
// 3. Root Profiles (Throne): named snapshots of the daemon grant list.
// Applying a profile prunes every grant that is not in the snapshot.
// Lockdown revokes everything. The daemon is the only store touched.
// ---------------------------------------------------------------------

@Composable
fun RootProfilesCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var daemonUp by remember { mutableStateOf<Boolean?>(null) }
    var grantBackend by remember { mutableStateOf(GrantSource.Backend.NONE) }
    var grantsNow by remember { mutableStateOf<List<SovereignSu.Grant>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var confirmLockdown by remember { mutableStateOf(false) }
    var pendingApply by remember { mutableStateOf<String?>(null) }

    fun profileNames(): List<String> =
        (prefs.getString("root_profiles", "") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }

    var profiles by remember { mutableStateOf(profileNames()) }

    suspend fun refresh() {
        // Daemon first, else the forked Magisk engine's policy db (Tier 2, via
        // the foreign-root lane). daemonUp stays the "a backend is up" flag.
        val be = GrantSource.backend()
        grantBackend = be
        daemonUp = be != GrantSource.Backend.NONE
        if (be != GrantSource.Backend.NONE) {
            grantsNow = GrantSource.listGrants(context, be)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    FeatureCard(
        stringResource(R.string.fp_rootprofiles_title),
        stringResource(R.string.fp_rootprofiles_desc)
    ) {
        when (daemonUp) {
            null -> Text(stringResource(R.string.checking_the_daemon), color = theme.mutedText, fontSize = 13.sp)
            false -> Text(
                stringResource(R.string.needs_root_no_root_backend_is_active_on_this_pho),
                color = theme.mutedText, fontSize = 13.sp
            )
            true -> {
                Text(stringResource(R.string.fmt_current_grants, grantsNow.size), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                for (g in grantsNow.take(12)) {
                    Text(
                        stringResource(R.string.fp_grant_bullet, g.packages.joinToString(", ").ifBlank { context.getString(R.string.fp_uid, g.uid) }, g.uses),
                        color = theme.mutedText, fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (name in listOf("Everyday", "Strict")) {
                        M3Button(
                            onClick = {
                                val arr = JSONArray()
                                for (g in grantsNow) arr.put(g.uid)
                                prefs.edit()
                                    .putString("root_profile_$name", arr.toString())
                                    .putString("root_profiles", (profileNames() + name).distinct().joinToString(","))
                                    .apply()
                                profiles = profileNames()
                                status = context.getString(R.string.fp_profile_saved, name, grantsNow.size)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText)
                        ) { Text(stringResource(R.string.fp_save_named, name), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
                for (name in profiles) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.fp_profile_named, name), color = theme.bodyText, fontSize = 13.sp)
                        TextButton(onClick = { pendingApply = name }) {
                            Text(stringResource(R.string.apply), color = theme.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                if (!confirmLockdown) {
                    TextButton(onClick = { confirmLockdown = true }) {
                        Text(stringResource(R.string.lockdown_revoke_all_grants), color = FP_RED, fontWeight = FontWeight.Bold)
                    }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            scope.launch {
                                var n = 0
                                for (g in grantsNow) {
                                    if (GrantSource.revoke(g.uid, grantBackend)) n++
                                }
                                confirmLockdown = false
                                refresh()
                                status = context.getString(R.string.fp_lockdown_done, n)
                            }
                        }) { Text(stringResource(R.string.yes_revoke_all), color = FP_RED, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { confirmLockdown = false }) {
                            Text(stringResource(R.string.cancel), color = theme.mutedText)
                        }
                    }
                }
                if (status != null) {
                    Text(status!!, color = theme.bodyText, fontSize = 12.sp)
                }
                pendingApply?.let { name ->
                    ConfirmActionDialog(
                        title = context.getString(R.string.fp_apply_named_q, name),
                        message = context.getString(R.string.fp_apply_msg),
                        confirmText = context.getString(R.string.apply),
                        onConfirm = {
                            pendingApply = null
                            scope.launch {
                                val raw = prefs.getString("root_profile_$name", "[]") ?: "[]"
                                val arr = JSONArray(raw)
                                val keep = (0 until arr.length()).map { arr.getInt(it) }.toSet()
                                var revoked = 0
                                for (g in grantsNow) {
                                    if (g.uid !in keep) {
                                        if (GrantSource.revoke(g.uid, grantBackend)) revoked++
                                    }
                                }
                                refresh()
                                status = context.getString(R.string.fp_applied_named, name, revoked)
                            }
                        },
                        onDismiss = { pendingApply = null },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// 7a. Shell Console (Tools): run commands through RootShell and see the
// raw output. Identity line shows which tier answered (root vs shell).
// ---------------------------------------------------------------------

@Composable
fun ShellConsoleCard() {
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var identity by remember { mutableStateOf<String?>(null) }
    var command by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val id = RootShell.execute("id")
        identity = when {
            id.startsWith("Error") -> context.getString(R.string.fp_no_shell)
            id.contains("uid=0") -> context.getString(R.string.fp_running_root)
            else -> context.getString(R.string.fp_running_shell, id)
        }
    }

    FeatureCard(
        stringResource(R.string.fp_shell_title),
        stringResource(R.string.fp_shell_desc)
    ) {
        Text(identity ?: stringResource(R.string.fp_checking_identity), color = theme.mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = command,
            onValueChange = { command = it },
            label = { Text(stringResource(R.string.command)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        M3Button(
            onClick = {
                val cmd = command.trim()
                if (cmd.isEmpty() || running) return@M3Button
                running = true
                scope.launch {
                    val res = RootShell.executeWithErr(cmd)
                    output = res.take(6000)
                    running = false
                }
            },
            enabled = !running,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) { Text(if (running) stringResource(R.string.fp_running_ellipsis) else stringResource(R.string.fp_run), fontWeight = FontWeight.Bold) }
        if (output != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                output!!,
                color = theme.bodyText, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
        }
    }
}

// ---------------------------------------------------------------------
// 7b. Logcat Viewer (Tools): the last lines of the system log, live.
// ---------------------------------------------------------------------

@Composable
fun LogcatCard() {
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var log by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }

    FeatureCard(
        stringResource(R.string.fp_logcat_title),
        stringResource(R.string.fp_logcat_desc)
    ) {
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            label = { Text(stringResource(R.string.filter_optional)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        M3Button(
            onClick = {
                if (loading) return@M3Button
                loading = true
                scope.launch {
                    val f = filter.trim().replace("\"", "")
                    val cmd = if (f.isEmpty()) {
                        "logcat -d -t 120"
                    } else {
                        "logcat -d -t 400 | grep -i \"$f\" | tail -n 120"
                    }
                    val res = RootShell.execute(cmd)
                    log = when {
                        res.startsWith("Error") -> res
                        res.isBlank() -> context.getString(R.string.fp_no_lines_matched)
                        else -> res.take(8000)
                    }
                    loading = false
                }
            },
            enabled = !loading,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) { Text(if (loading) stringResource(R.string.fp_reading) else stringResource(R.string.fp_read_log), fontWeight = FontWeight.Bold) }
        if (log != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(log!!, color = theme.mutedText, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

// ---------------------------------------------------------------------
// Root File Manager (Tools, founder's idea 2026-12-01): browse the whole
// filesystem through the daemon/lane. v1: browse + sizes + file delete
// (two-step confirm, /sdcard only). v2 (v65): copy/move via a pick-then-paste
// flow and inline rename, same /sdcard-only guardrail as delete.
// ---------------------------------------------------------------------

private data class FmEntry(val name: String, val isDir: Boolean, val sizeText: String)

@Composable
fun RootFileManagerCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("/sdcard") }
    var entries by remember { mutableStateOf<List<FmEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var pendingOp by remember { mutableStateOf<Pair<String, String>?>(null) }
    var actionFor by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    suspend fun load(p: String) {
        val out = RootShell.execute("ls -la \"$p\"")
        if (out.startsWith("Error")) {
            error = out
            entries = null
            return
        }
        error = null
        val parsed = mutableListOf<FmEntry>()
        for (line in out.lines()) {
            val parts = line.trim().split(Regex("\\s+"), limit = 8)
            if (parts.size < 8) continue
            val perms = parts[0]
            if (perms.length < 10) continue
            val name = parts[7]
            if (name == "." || name == "..") continue
            val isDir = perms[0] == 'd'
            val size = parts[4].toLongOrNull()
            parsed.add(FmEntry(name, isDir, if (isDir) "" else if (size != null) fmtBytes(size) else parts[4]))
        }
        entries = parsed.filter { it.isDir }.sortedBy { it.name.lowercase() } + parsed.filter { !it.isDir }.sortedBy { it.name.lowercase() }
    }

    LaunchedEffect(path) { load(path) }

    FeatureCard(
        stringResource(R.string.fp_rootfm_title),
        stringResource(R.string.fp_rootfm_desc)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = {
                val parent = path.trimEnd('/').substringBeforeLast('/', "")
                path = if (parent.isEmpty()) "/" else parent
            }) { Text(stringResource(R.string.up), color = theme.accent, fontWeight = FontWeight.Bold) }
            TextButton(onClick = { path = "/sdcard" }) { Text(stringResource(R.string.sdcard), color = theme.mutedText) }
            TextButton(onClick = { path = "/" }) { Text(stringResource(R.string.str_6), color = theme.mutedText) }
        }
        Text(path, color = theme.bodyText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        if (pendingOp != null) {
            val srcPath = pendingOp!!.first
            val op = pendingOp!!.second
            val srcName = srcPath.substringAfterLast('/')
            Text(
                stringResource(R.string.fp_cp_mv_prompt, if (op == "cp") stringResource(R.string.fp_copying) else stringResource(R.string.fp_moving), srcName),
                color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        var destName = srcName
                        if (op == "cp" && path == srcPath.substringBeforeLast('/')) destName = "$srcName.copy"
                        val dest = if (path == "/") "/$destName" else "$path/$destName"
                        val cmd = if (op == "cp") "cp \"$srcPath\" \"$dest\" && echo OKDONE" else "mv \"$srcPath\" \"$dest\" && echo OKDONE"
                        val res = RootShell.execute(cmd)
                        if (res.contains("OKDONE")) {
                            Toast.makeText(context, context.getString(R.string.fp_cp_mv_done, if (op == "cp") context.getString(R.string.fp_copied) else context.getString(R.string.fp_moved), srcName), Toast.LENGTH_SHORT).show()
                            pendingOp = null
                            load(path)
                        } else {
                            error = context.getString(R.string.fp_paste_failed, res)
                        }
                    }
                }) { Text(stringResource(R.string.paste_here), color = theme.accent, fontWeight = FontWeight.Bold) }
                TextButton(onClick = { pendingOp = null }) { Text(stringResource(R.string.cancel), color = theme.mutedText) }
            }
        }
        if (error != null) {
            Text(error!!, color = FP_RED, fontSize = 12.sp)
        }
        if (entries != null) {
            for (e in entries!!.take(80)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (e.isDir) {
                        TextButton(onClick = { path = if (path == "/") "/${e.name}" else "$path/${e.name}" }) {
                            Text("📁 ${e.name}", color = theme.accent, fontSize = 13.sp)
                        }
                    } else {
                        val full = if (path == "/") "/${e.name}" else "$path/${e.name}"
                        if (path.startsWith("/sdcard")) {
                            TextButton(onClick = { actionFor = if (actionFor == full) null else full }) {
                                Text("📄 ${e.name}", color = theme.bodyText, fontSize = 13.sp)
                            }
                        } else {
                            Text(
                                "📄 ${e.name}",
                                color = theme.bodyText, fontSize = 13.sp,
                                modifier = Modifier.weight(1f).padding(start = 8.dp, top = 8.dp)
                            )
                        }
                        Text(e.sizeText, color = theme.mutedText, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
                val fullPath = if (path == "/") "/${e.name}" else "$path/${e.name}"
                if (!e.isDir && actionFor == fullPath && path.startsWith("/sdcard")) {
                    if (renameTarget == fullPath) {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                val newName = renameText.trim()
                                if (newName.isEmpty() || newName.contains('/') || newName == e.name) {
                                    error = context.getString(R.string.fp_pick_newname)
                                    renameTarget = null
                                } else {
                                    scope.launch {
                                        val dest = if (path == "/") "/$newName" else "$path/$newName"
                                        val res = RootShell.execute("mv \"$fullPath\" \"$dest\" && echo OKDONE")
                                        if (res.contains("OKDONE")) {
                                            Toast.makeText(context, context.getString(R.string.fmt_renamed_to, newName), Toast.LENGTH_SHORT).show()
                                            renameTarget = null
                                            actionFor = null
                                            load(path)
                                        } else {
                                            error = context.getString(R.string.fp_rename_failed, res)
                                        }
                                    }
                                }
                            }) { Text(stringResource(R.string.save_name), color = theme.accent, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel), color = theme.mutedText) }
                        }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                pendingOp = fullPath to "cp"
                                actionFor = null
                                Toast.makeText(context, context.getString(R.string.open_the_destination_folder_then_tap_paste_here), Toast.LENGTH_LONG).show()
                            }) { Text(stringResource(R.string.copy), color = theme.accent) }
                            TextButton(onClick = {
                                pendingOp = fullPath to "mv"
                                actionFor = null
                                Toast.makeText(context, context.getString(R.string.open_the_destination_folder_then_tap_paste_here), Toast.LENGTH_LONG).show()
                            }) { Text(stringResource(R.string.move), color = theme.accent) }
                            TextButton(onClick = {
                                renameTarget = fullPath
                                renameText = e.name
                            }) { Text(stringResource(R.string.rename), color = theme.accent) }
                            if (confirmDelete == fullPath) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val res = RootShell.execute("rm \"$fullPath\" && echo GONE")
                                        if (res.contains("GONE")) {
                                            Toast.makeText(context, context.getString(R.string.fmt_deleted, e.name), Toast.LENGTH_SHORT).show()
                                            load(path)
                                        } else {
                                            error = context.getString(R.string.fp_delete_failed, res)
                                        }
                                        confirmDelete = null
                                        actionFor = null
                                    }
                                }) { Text(stringResource(R.string.confirm), color = FP_RED, fontWeight = FontWeight.Bold) }
                            } else {
                                TextButton(onClick = { confirmDelete = fullPath }) {
                                    Text(stringResource(R.string.delete), color = FP_RED)
                                }
                            }
                        }
                    }
                }
            }
            if (entries!!.size > 80) {
                Text(stringResource(R.string.fmt_showing_first_80, entries!!.size), color = theme.mutedText, fontSize = 11.sp)
            }
            Text(
                stringResource(R.string.tap_a_file_s_name_for_copy_move_rename_and_delet),
                color = theme.mutedText, fontSize = 11.sp
            )
        }
    }
}

// ---------------------------------------------------------------------
// 9. Sideload Update Tracker (Tools): apps that did NOT come from the
// Play Store, their versions, and a ledger that flags version changes.
// Android cannot ask other stores for updates - this watches what is
// installed and tells you when a version moved.
// ---------------------------------------------------------------------

@Composable
fun SideloadTrackerCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var rows by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    var changed by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    val ledgerFile = remember { File(context.filesDir, "sideload-ledger.json") }

    fun readLedger(): MutableMap<String, String> {
        if (!ledgerFile.exists()) return mutableMapOf()
        return try {
            val obj = JSONObject(ledgerFile.readText())
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.getString(k)
            }
            map
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val list = mutableListOf<Triple<String, String, String>>()
            val ledger = readLedger()
            val diff = mutableMapOf<String, String>()
            try {
                for (info in pm.getInstalledPackages(0)) {
                    val installer = try {
                        pm.getInstallerPackageName(info.packageName)
                    } catch (e: Exception) {
                        null
                    }
                    val isSystem = (info.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    if (installer != "com.android.vending" && !isSystem) {
                        val label = pm.getApplicationLabel(info.applicationInfo!!).toString()
                        val version = info.versionName ?: "?"
                        list.add(Triple(label, info.packageName, version))
                        val seen = ledger[info.packageName]
                        if (seen != null && seen != version) {
                            diff[info.packageName] = "$seen → $version"
                        }
                    }
                }
            } catch (e: Exception) {
                // list stays as-is; the card reports the count it found
            }
            rows = list.sortedBy { it.first.lowercase() }
            changed = diff
            loaded = true
        }
    }

    FeatureCard(
        stringResource(R.string.fp_sideload_title),
        stringResource(R.string.fp_sideload_desc)
    ) {
        if (!loaded) {
            Text(stringResource(R.string.reading_installed_apps), color = theme.mutedText, fontSize = 13.sp)
        } else {
            Text(stringResource(R.string.fmt_sideloaded_apps, rows.size), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            for ((label, pkg, version) in rows.take(40)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("$label", color = theme.bodyText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    val ch = changed[pkg]
                    if (ch != null) {
                        Text(stringResource(R.string.fp_updated, ch), color = FP_GREEN, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Text("v$version", color = theme.mutedText, fontSize = 11.sp)
                    }
                }
            }
            if (rows.size > 40) {
                Text(stringResource(R.string.fp_and_n_more_period, rows.size - 40), color = theme.mutedText, fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(6.dp))
            M3Button(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            val obj = JSONObject()
                            for ((_, pkg, version) in rows) obj.put(pkg, version)
                            ledgerFile.writeText(obj.toString())
                        }
                        changed = emptyMap()
                        Toast.makeText(context, context.getString(R.string.ledger_updated_these_versions_are_the_new_baseli), Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
            ) { Text(stringResource(R.string.mark_all_as_seen), fontWeight = FontWeight.Bold) }
            Text(
                stringResource(R.string.android_can_t_ask_other_stores_for_updates_this),
                color = theme.mutedText, fontSize = 11.sp
            )
        }
    }
}

// ---------------------------------------------------------------------
// 4. When -> Do (Tools): simple automation. A WorkManager worker checks
// every ~15 minutes; when a trigger matches, the action fires through
// RootShell. Each rule fires once per state change, never in a loop.
// ---------------------------------------------------------------------

private val WHENDO_TRIGGERS get() = listOf(
    "battery<=20" to "Battery at or below 20%",
    "battery<=30" to "Battery at or below 30%",
    "battery<=50" to "Battery at or below 50%",
    "charging" to tr(R.string.fp_trig_charging),
    "not_charging" to tr(R.string.fp_trig_not_charging)
)

private val WHENDO_ACTIONS get() = listOf(
    "dnd_on" to tr(R.string.fp_act_dnd_on),
    "dnd_off" to tr(R.string.fp_act_dnd_off),
    "saver_on" to tr(R.string.fp_act_saver_on),
    "saver_off" to tr(R.string.fp_act_saver_off),
    "night_on" to tr(R.string.fp_act_night_on),
    "night_off" to tr(R.string.fp_act_night_off),
    "sync_on" to tr(R.string.fp_act_sync_on),
    "sync_off" to tr(R.string.fp_act_sync_off)
)

private fun whenDoActionCommand(action: String): String = when (action) {
    "dnd_on" -> "settings put global zen_mode 2"
    "dnd_off" -> "settings put global zen_mode 0"
    "saver_on" -> "settings put global low_power 1"
    "saver_off" -> "settings put global low_power 0"
    "night_on" -> "settings put secure night_display_activated 1"
    "night_off" -> "settings put secure night_display_activated 0"
    "sync_on" -> "settings put global auto_sync 1"
    else -> "settings put global auto_sync 0"
}

class WhenDoWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("whendo_rules", "[]") ?: "[]"
        val rules = try {
            JSONArray(raw)
        } catch (e: Exception) {
            return Result.success()
        }
        if (rules.length() == 0) return Result.success()

        val battery = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0) level * 100 / scale else -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val stateKey = "pct=$pct,chg=$charging"

        var fired = 0
        for (i in 0 until rules.length()) {
            val rule = rules.getJSONObject(i)
            val trigger = rule.getString("trigger")
            val action = rule.getString("action")
            val matches = when (trigger) {
                "battery<=20" -> pct in 0..20
                "battery<=30" -> pct in 0..30
                "battery<=50" -> pct in 0..50
                "charging" -> charging
                "not_charging" -> !charging
                else -> false
            }
            val markerKey = "whendo_fired_$i"
            if (matches && prefs.getString(markerKey, "") != stateKey) {
                val res = RootShell.execute(whenDoActionCommand(action))
                if (!res.startsWith("Error")) {
                    prefs.edit().putString(markerKey, stateKey).apply()
                    fired++
                }
            }
        }
        prefs.edit()
            .putString("whendo_last_run", "Checked at battery $pct% (${if (charging) "charging" else "not charging"}): $fired rule(s) fired.")
            .apply()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "sovereign_whendo"
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WhenDoWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

@Composable
fun WhenDoCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    fun loadRules(): List<Pair<String, String>> {
        return try {
            val arr = JSONArray(prefs.getString("whendo_rules", "[]") ?: "[]")
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                o.getString("trigger") to o.getString("action")
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    var rules by remember { mutableStateOf<List<Pair<String, String>>>(loadRules()) }
    var triggerIdx by remember { mutableStateOf(0) }
    var actionIdx by remember { mutableStateOf(0) }
    val lastRun = prefs.getString("whendo_last_run", null)

    fun saveRules(next: List<Pair<String, String>>) {
        val arr = JSONArray()
        for ((t, a) in next) {
            val o = JSONObject()
            o.put("trigger", t)
            o.put("action", a)
            arr.put(o)
        }
        prefs.edit().putString("whendo_rules", arr.toString()).apply()
        rules = next
        if (next.isNotEmpty()) WhenDoWorker.schedule(context)
    }

    FeatureCard(
        stringResource(R.string.fp_whendo_title),
        stringResource(R.string.fp_whendo_desc)
    ) {
        if (rules.isEmpty()) {
            Text(stringResource(R.string.no_rules_yet), color = theme.mutedText, fontSize = 13.sp)
        }
        for ((idx, rule) in rules.withIndex()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    stringResource(R.string.fp_when_rule, whenDoTriggerLabel(context, rule.first), whenDoActionLabel(context, rule.second)),
                    color = theme.bodyText, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { saveRules(rules.filterIndexed { i, _ -> i != idx }) }) {
                    Text(stringResource(R.string.remove), color = FP_RED)
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        TextButton(onClick = { triggerIdx = (triggerIdx + 1) % WHENDO_TRIGGERS.size }) {
            Text(stringResource(R.string.fp_when_pick, whenDoTriggerLabel(context, WHENDO_TRIGGERS[triggerIdx].first)), color = theme.accent, fontSize = 13.sp)
        }
        TextButton(onClick = { actionIdx = (actionIdx + 1) % WHENDO_ACTIONS.size }) {
            Text(stringResource(R.string.fp_do_pick, whenDoActionLabel(context, WHENDO_ACTIONS[actionIdx].first)), color = theme.accent, fontSize = 13.sp)
        }
        M3Button(
            onClick = {
                saveRules(rules + (WHENDO_TRIGGERS[triggerIdx].first to WHENDO_ACTIONS[actionIdx].first))
                Toast.makeText(context, context.getString(R.string.rule_added_checks_run_every_15_minutes), Toast.LENGTH_SHORT).show()
            },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText)
        ) { Text(stringResource(R.string.add_rule), fontWeight = FontWeight.Bold) }
        if (lastRun != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(stringResource(R.string.fmt_last_check, lastRun), color = theme.mutedText, fontSize = 11.sp)
        }
        Text(
            stringResource(R.string.actions_run_through_the_lane_or_root_so_they_nee),
            color = theme.mutedText, fontSize = 11.sp
        )
    }
}
