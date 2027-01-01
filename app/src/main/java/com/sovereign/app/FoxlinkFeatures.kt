package com.sovereign.app

import androidx.compose.ui.res.stringResource
// Foxlink Tools (Dec 3, 2026): four tools for the Spirit Link lane, each
// inspired by a proven Shizuku-ecosystem app, all riding the existing
// graduated executor (RootShell: daemon when rooted, Foxlink lane as the
// adb shell user otherwise). No new exec plumbing, no new permissions.
//
//   Terminal   <- aShell You        (local shell console through the lane)
//   Permissions<- App Ops           (per-app AppOps control via cmd appops)
//   Installer  <- InstallWithOptions(pm install with options + splits)
//   Monitor    <- Xhizuku           (lane + Stage 3 server monitor)
//
// Entry point: the "Foxlink Tools" button inside Stage3ShizukuCard opens
// FoxlinkToolsScreen in a full-screen dialog.

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.sovereign.app.shizuku.Stage3Shizuku
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FL_BG = Color(0xFF17171D)
private val FL_PANEL = Color(0xFF2A2A35)
private val FL_GRAY = Color(0xFF9CA3AF)
private val FL_AMBER = Color(0xFFF59E0B)
private val FL_GREEN = Color(0xFF4ADE80)
private val FL_RED = Color(0xFFF87171)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoxlinkToolsScreen(onBack: () -> Unit) {
    var section by remember { mutableStateOf(0) }
    Surface(color = FL_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(stringResource(R.string.back_2), fontSize = 12.sp, color = Color.White) }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(stringResource(R.string.foxlink_tools), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                    Text(stringResource(R.string.spirit_link_lane_tools), fontSize = 11.sp, color = FL_GRAY)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val names = listOf(tr(R.string.fx_terminal), tr(R.string.fx_permissions), tr(R.string.fx_installer), tr(R.string.fx_monitor))
                names.forEachIndexed { i, name ->
                    Button(
                        onClick = { section = i },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (section == i) Color(0xFF3D3D4D) else FL_PANEL
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text(name, fontSize = 12.sp, color = if (section == i) Color.White else FL_GRAY) }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            when (section) {
                0 -> FoxlinkTerminal()
                1 -> FoxlinkPermissions()
                2 -> FoxlinkInstaller()
                else -> FoxlinkMonitor()
            }
        }
    }
}

// ---------------------------------------------------------------- Terminal

private data class TermEntry(val command: String, val output: String, val asRoot: Boolean)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoxlinkTerminal() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Is sovereignd answering right now: true = commands run as root,
    // false = the daemon refused/unreachable and commands are refused,
    // null = not checked yet. Checked live on open and after every run —
    // never assumed.
    var asRoot by remember { mutableStateOf<Boolean?>(null) }
    val history = remember { mutableStateListOf<TermEntry>() }
    // January's terminal door (Midnight): the worker's verdict for a
    // word typed in the midnight hour, shown through BetaEggOutcome.
    var januaryDoorVerdict by remember { mutableStateOf<BetaHuntRemote.Verdict?>(null) }

    LaunchedEffect(Unit) {
        asRoot = try { RootShell.isRooted() } catch (e: Exception) { false }
    }

    fun run(cmd: String) {
        val c = cmd.trim()
        if (c.isEmpty() || busy) return
        busy = true
        scope.launch {
            // Egg door first: in the midnight hour, a short single word is
            // judged by the worker against the Midnight door (never a real
            // command). If the worker confirms the door — egg or decoy —
            // the word never reaches sovereignd or a shell; otherwise, and
            // at every other hour, it runs normally below. The answer is
            // not on this phone.
            if (isBetaHuntChannel() && BetaHuntRemote.isSendableWord(c) &&
                JanuaryMidnight.isOpenNow()
            ) {
                val v = BetaHuntRemote.judge(context, "midnight", c)
                if (v == BetaHuntRemote.Verdict.EGG || v == BetaHuntRemote.Verdict.DECOY) {
                    januaryDoorVerdict = v
                    busy = false
                    return@launch
                }
            }
            // The Terminal talks to sovereignd DIRECTLY through SovereignSu —
            // the same call the Root Check screen makes — and never through
            // RootShell. RootShell's silent lane fallback turned a refused
            // root command into a shell result with no sign anything was
            // wrong (founder's bug report, 2026-12-10). Here, if the daemon
            // refuses, the entry shows the daemon's own error word and
            // NOTHING runs. No silent downgrade, ever.
            var root = false
            val out = withContext(Dispatchers.IO) {
                try {
                    val r = SovereignSu.execShell(c)
                    root = r.daemonError == null
                    when {
                        r.daemonError != null ->
                            "Error: ${r.daemonError} — sovereignd refused, so nothing ran. This terminal does not fall back to the shell lane."
                        !r.ok -> {
                            val merged = listOf(r.stdoutText.trim(), r.stderrText.trim())
                                .filter { it.isNotEmpty() }.joinToString("\n")
                            if (merged.isNotEmpty()) "Error: exit ${r.exitCode ?: "signal"}: $merged"
                            else "Error: exit ${r.exitCode ?: "signal"}"
                        }
                        else -> listOf(r.stdoutText.trim(), r.stderrText.trim())
                            .filter { it.isNotEmpty() }.joinToString("\n")
                    }
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
            }
            asRoot = root
            history.add(0, TermEntry(c, out.ifBlank { tr(R.string.ff_no_output) }, root))
            busy = false
        }
    }

    januaryDoorVerdict?.let { v ->
        BetaEggOutcome(
            id = "midnight",
            secret = null,
            preResolved = v,
            onDismiss = { januaryDoorVerdict = null }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = when (asRoot) {
                true -> tr(R.string.ff_root_sovereignd_runs_your_commands_as)
                false -> tr(R.string.ff_no_daemon_sovereignd_isn_t_answering)
                null -> tr(R.string.ff_checking_who_answers)
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = when (asRoot) {
                true -> FL_GREEN
                false -> FL_AMBER
                null -> FL_GRAY
            }
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.that_badge_is_checked_live_not_assumed_and_every),
            fontSize = 11.sp, color = FL_GRAY
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("id", "pm list packages | wc -l", "getprop ro.build.id", "dumpsys battery").forEach { chip ->
                Button(
                    onClick = { run(chip) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(chip, fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace) }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text(stringResource(R.string.command)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { run(input); input = "" },
                enabled = !busy && input.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(if (busy) tr(R.string.fp_running_ellipsis) else tr(R.string.fp_run), fontSize = 12.sp, color = Color.White) }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = { history.clear() },
                enabled = history.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.clear), fontSize = 12.sp, color = Color.White) }
        }
        Spacer(modifier = Modifier.height(12.dp))
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(history) { entry ->
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(FL_PANEL, RoundedCornerShape(8.dp))
                        .padding(10.dp)
                ) {
                    Text("$ " + entry.command, fontSize = 12.sp, color = FL_GREEN, fontFamily = FontFamily.Monospace)
                    Text(
                        if (entry.asRoot) tr(R.string.ff_ran_as_root) else tr(R.string.ff_refused_nothing_ran),
                        fontSize = 9.sp,
                        color = if (entry.asRoot) FL_GREEN else FL_AMBER,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(entry.output, fontSize = 11.sp, color = Color.White, fontFamily = FontFamily.Monospace)
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

// ------------------------------------------------------------- Permissions

private data class FlApp(val label: String, val packageName: String)

// Curated AppOps settable through `cmd appops set --uid`. "Ignore" is the
// App Ops classic: the app is silently denied (empty data / no access)
// without a permission revocation the system can auto-reset.
private val FL_OPS = listOf(
    "CAMERA", "RECORD_AUDIO", "FINE_LOCATION", "COARSE_LOCATION",
    "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "READ_CONTACTS",
    "WRITE_CONTACTS", "SEND_SMS", "CALL_PHONE", "READ_CALL_LOG",
    "READ_PHONE_STATE", "BODY_SENSORS", "ACTIVITY_RECOGNITION",
    "POST_NOTIFICATION", "GET_USAGE_STATS"
)

@Composable
private fun FoxlinkPermissions() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<FlApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<FlApp?>(null) }
    var opsText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadFlApps(context) }
    }

    fun loadOps(app: FlApp) {
        busy = true
        scope.launch {
            opsText = try { RootShell.executeWithErr("cmd appops get ${app.packageName}") }
                catch (e: Exception) { "Error: ${e.message}" }
            busy = false
        }
    }

    fun setOp(app: FlApp, op: String, mode: String) {
        busy = true
        note = null
        scope.launch {
            val out = try { RootShell.executeWithErr("cmd appops set --uid ${app.packageName} $op $mode") }
                catch (e: Exception) { "Error: ${e.message}" }
            note = if (out.startsWith("Error")) out else "$op -> $mode for ${app.label}"
            loadOps(app)
        }
    }

    val sel = selected
    if (sel == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.per_app_permission_control_through_the_lane_app),
                fontSize = 11.sp, color = FL_GRAY
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.search_apps)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            val filtered = apps.filter {
                query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filtered) { app ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { selected = app; opsText = ""; note = null; loadOps(app) }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(app.label, fontSize = 13.sp, color = Color.White)
                        Text(app.packageName, fontSize = 10.sp, color = FL_GRAY)
                    }
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Button(
                onClick = { selected = null },
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.all_apps), fontSize = 12.sp, color = Color.White) }
            Spacer(modifier = Modifier.height(8.dp))
            Text(sel.label, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
            Text(sel.packageName, fontSize = 11.sp, color = FL_GRAY)
            note?.let {
                Spacer(modifier = Modifier.height(6.dp))
                Text(it, fontSize = 11.sp, color = if (it.startsWith("Error")) FL_RED else FL_GREEN)
            }
            Spacer(modifier = Modifier.height(10.dp))
            FL_OPS.forEach { op ->
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(op, fontSize = 11.sp, color = Color.White, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f))
                    Button(
                        onClick = { setOp(sel, op, "allow") },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text(stringResource(R.string.allow), fontSize = 10.sp, color = FL_GREEN) }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { setOp(sel, op, "ignore") },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text(stringResource(R.string.ignore), fontSize = 10.sp, color = FL_AMBER) }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { setOp(sel, op, "default") },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text(stringResource(R.string.reset), fontSize = 10.sp, color = FL_GRAY) }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(stringResource(R.string.current_state_cmd_appops_get), fontSize = 11.sp, color = FL_GRAY)
            Spacer(modifier = Modifier.height(4.dp))
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(FL_PANEL, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(
                    if (busy && opsText.isEmpty()) tr(R.string.fp_reading) else opsText.ifBlank { tr(R.string.ff_no_output) },
                    fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

private fun loadFlApps(context: Context): List<FlApp> {
    val pm = context.packageManager
    val infos = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledApplications(0)
        }
    } catch (e: Exception) { emptyList<ApplicationInfo>() }
    return infos.map { info ->
        FlApp(
            label = try { pm.getApplicationLabel(info).toString() } catch (e: Exception) { info.packageName },
            packageName = info.packageName
        )
    }.sortedBy { it.label.lowercase() }
}

// --------------------------------------------------------------- Installer

@Composable
private fun FoxlinkInstaller() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var allowDowngrade by remember { mutableStateOf(true) }
    var grantAll by remember { mutableStateOf(false) }
    var allowTest by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) { picked = uris; log = "" } }

    fun install() {
        if (picked.isEmpty() || busy) return
        busy = true
        log = tr(R.string.ff_staging_files)
        scope.launch {
            val out = StringBuilder()
            try {
                val files = withContext(Dispatchers.IO) { stageApks(context, picked) }
                out.append(tr(R.string.fx_staged_file_s_n, files.size))
                val flags = buildString {
                    append("-r")
                    if (allowDowngrade) append(" -d")
                    if (grantAll) append(" -g")
                    if (allowTest) append(" -t")
                }
                if (files.size == 1) {
                    val r = RootShell.executeWithErr("pm install $flags '${files[0].absolutePath}'")
                    out.append(r).append("\n")
                } else {
                    val create = RootShell.executeWithErr("pm install-create $flags")
                    out.append(create).append("\n")
                    val sessionId = Regex("\\[(\\d+)]").find(create)?.groupValues?.get(1)
                    if (sessionId == null) {
                        out.append(tr(R.string.fx_could_not_create_an_install_session))
                    } else {
                        for (f in files) {
                            val w = RootShell.executeWithErr(
                                "pm install-write $sessionId '${f.name}' '${f.absolutePath}'"
                            )
                            out.append(w).append("\n")
                        }
                        val commit = RootShell.executeWithErr("pm install-commit $sessionId")
                        out.append(commit).append("\n")
                    }
                }
            } catch (e: Exception) {
                out.append("Error: ${e.message}\n")
            }
            log = out.toString().trim()
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.install_apks_through_the_lane_with_the_options_t),
            fontSize = 11.sp, color = FL_GRAY
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { picker.launch(arrayOf("application/vnd.android.package-archive")) },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
            shape = RoundedCornerShape(8.dp)
        ) { Text(stringResource(R.string.pick_apk_file_s), fontSize = 12.sp, color = Color.White) }
        if (picked.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(stringResource(R.string.fmt_files_picked, picked.size), fontSize = 11.sp, color = Color.White)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = allowDowngrade, onCheckedChange = { allowDowngrade = it })
            Text(stringResource(R.string.allow_downgrade_d), fontSize = 12.sp, color = Color.White)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = grantAll, onCheckedChange = { grantAll = it })
            Text(stringResource(R.string.grant_all_permissions_at_install_g), fontSize = 12.sp, color = Color.White)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = allowTest, onCheckedChange = { allowTest = it })
            Text(stringResource(R.string.allow_test_packages_t), fontSize = 12.sp, color = Color.White)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { install() },
            enabled = !busy && picked.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
            shape = RoundedCornerShape(8.dp)
        ) { Text(if (busy) tr(R.string.fp_installing) else tr(R.string.ff_install), fontSize = 12.sp, color = Color.White) }
        if (log.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(FL_PANEL, RoundedCornerShape(8.dp))
                    .padding(10.dp)
            ) {
                Text(log, fontSize = 11.sp, color = Color.White, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private fun stageApks(context: Context, uris: List<Uri>): List<File> {
    val dir = context.externalCacheDir ?: context.cacheDir
    val out = ArrayList<File>()
    uris.forEachIndexed { i, uri ->
        val name = queryDisplayName(context, uri) ?: "split_$i.apk"
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, "foxlink_install_$safe")
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        out.add(target)
    }
    return out
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    } catch (e: Exception) { null }
}

// ----------------------------------------------------------------- Monitor

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoxlinkMonitor() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var serverStatus by remember { mutableStateOf(Stage3Shizuku.statusText()) }
    var clients by remember { mutableStateOf<List<Stage3Shizuku.ClientApp>>(emptyList()) }
    var selfTest by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        busy = true
        scope.launch {
            serverStatus = Stage3Shizuku.statusText()
            clients = try { Stage3Shizuku.listClientApps(context) } catch (e: Exception) { emptyList() }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.lane), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.foxlink_lane) + if (FoxlinkLane.isConnected()) tr(R.string.sv_connected)
                else if (FoxlinkLane.hasEndpoint()) tr(R.string.fz_endpoint_known_not_connected)
                else tr(R.string.fz_not_connected),
            fontSize = 12.sp,
            color = if (FoxlinkLane.isConnected()) FL_GREEN else FL_AMBER
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.shizuku_server_stage_3), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
        Spacer(modifier = Modifier.height(4.dp))
        Text(locStatus(LocalContext.current, serverStatus), fontSize = 12.sp, color = Color.White)
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { refresh() },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(if (busy) tr(R.string.sl_refreshing) else tr(R.string.refresh), fontSize = 12.sp, color = Color.White) }
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        Stage3Shizuku.startServer(context)
                        serverStatus = Stage3Shizuku.statusText()
                        busy = false
                    }
                },
                enabled = !busy && !serverStatus.startsWith("Running"),
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.start_server), fontSize = 12.sp, color = Color.White) }
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        selfTest = try { Stage3Shizuku.selfTestNewProcess() } catch (e: Exception) { "Error: ${e.message}" }
                        busy = false
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = FL_PANEL),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.self_test), fontSize = 12.sp, color = Color.White) }
        }
        selfTest?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(tr(R.string.ff_self_test_newprocess, it), fontSize = 11.sp, color = FL_GRAY)
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            stringResource(R.string.fmt_client_apps, clients.size),
            fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White
        )
        Text(
            stringResource(R.string.apps_that_request_the_shizuku_api_and_their_gran),
            fontSize = 11.sp, color = FL_GRAY
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (clients.isEmpty()) {
            Text(stringResource(R.string.no_client_apps_found_or_the_lane_is_still_connec), fontSize = 11.sp, color = FL_GRAY)
        }
        clients.forEach { client ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(client.label, fontSize = 12.sp, color = Color.White)
                    Text(client.packageName, fontSize = 10.sp, color = FL_GRAY)
                }
                Text(
                    client.state,
                    fontSize = 11.sp,
                    color = if (client.state.equals("Granted", ignoreCase = true)) FL_GREEN else FL_GRAY
                )
            }
        }
    }
}
