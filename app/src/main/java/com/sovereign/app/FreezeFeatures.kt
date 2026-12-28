package com.sovereign.app

import androidx.compose.ui.res.stringResource
// Smart Freeze (Dec 4, 2026): freeze and unfreeze user apps through the
// existing graduated executor (RootShell: daemon when rooted, Foxlink lane
// as the adb shell user otherwise) - the same lane Hail speaks through
// Sovereign's Shizuku server, no root required and no new exec plumbing.
// Freeze is `pm disable-user --user 0`, unfreeze is `pm enable`, exactly
// what Hail does. Sovereign itself is never offered for freezing.
//
// Entry point: the "Smart Freeze" button inside Stage3ShizukuCard opens
// FreezeScreen in a full-screen dialog, next to the App Guardian button.

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FZ_BG = Color(0xFF17171D)
private val FZ_PANEL = Color(0xFF2A2A35)
private val FZ_GRAY = Color(0xFF9CA3AF)
private val FZ_AMBER = Color(0xFFF59E0B)
private val FZ_GREEN = Color(0xFF4ADE80)
private val FZ_RED = Color(0xFFF87171)
private val FZ_ICE = Color(0xFF7DD3FC)

private data class FzApp(
    val label: String,
    val packageName: String,
    val frozen: Boolean,
    val icon: ImageBitmap?
)

private fun fzLaneText(): String = when {
    FoxlinkLane.isConnected() -> tr(R.string.sv_connected)
    FoxlinkLane.hasEndpoint() -> tr(R.string.fz_endpoint_known_not_connected)
    else -> tr(R.string.fz_not_connected)
}

private fun fzLaneDown(): Boolean = !FoxlinkLane.isConnected() && !FoxlinkLane.hasEndpoint()

private fun fzLoadApps(context: Context): List<FzApp> {
    val pm = context.packageManager
    val infos = try {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(0)
        }
    } catch (e: Exception) { emptyList() }
    val out = ArrayList<FzApp>()
    for (pi in infos) {
        val ai = pi.applicationInfo ?: continue
        if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
        if (pi.packageName == context.packageName) continue
        // ApplicationInfo.enabled is the public signal the SDK 37 stubs
        // expose: it is false exactly when the app sits in a disabled or
        // disabled-user state (what `pm disable-user` sets). The state
        // getter and enabledSetting field are not in the public stubs.
        val frozen = !ai.enabled
        val iconBmp = try {
            val drawable = pm.getApplicationIcon(pi.packageName)
            val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, 72, 72)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        } catch (e: Exception) { null }
        out.add(
            FzApp(
                label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { pi.packageName },
                packageName = pi.packageName,
                frozen = frozen,
                icon = iconBmp
            )
        )
    }
    return out.sortedWith(compareByDescending<FzApp> { it.frozen }.thenBy { it.label.lowercase() })
}

@Composable
private fun FzButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = FZ_PANEL),
        shape = RoundedCornerShape(8.dp)
    ) { Text(text, fontSize = 12.sp, color = Color.White) }
}

@Composable
fun FreezeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<FzApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var busyPkg by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteIsError by remember { mutableStateOf(false) }
    var confirmFreeze by remember { mutableStateOf<FzApp?>(null) }
    val laneDown = fzLaneDown()
    val pkgPattern = remember { Regex("^[A-Za-z0-9_.]+$") }

    fun reload() {
        scope.launch { apps = withContext(Dispatchers.IO) { fzLoadApps(context) } }
    }

    LaunchedEffect(Unit) { reload() }

    fun runAction(app: FzApp, freeze: Boolean) {
        if (!pkgPattern.matches(app.packageName)) {
            note = tr(R.string.fz_refused_unexpected_package_name, app.packageName)
            noteIsError = true
            return
        }
        busyPkg = app.packageName
        note = null
        scope.launch {
            val cmd = if (freeze) "pm disable-user --user 0 ${app.packageName}" else "pm enable ${app.packageName}"
            val out = try { RootShell.executeWithErr(cmd) } catch (e: Exception) { "Error: ${e.message}" }
            if (out.startsWith("Error")) {
                note = tr(if (freeze) R.string.fz_freeze_failed else R.string.fz_unfreeze_failed, app.label, out)
                noteIsError = true
            } else {
                note = "${app.label} ${if (freeze) "frozen" else "unfrozen"}."
                noteIsError = false
                if (!freeze) BootDefaults.forgetApp(app.packageName)
            }
            busyPkg = null
            reload()
        }
    }

    confirmFreeze?.let { app ->
        AlertDialog(
            onDismissRequest = { confirmFreeze = null },
            title = { Text(stringResource(R.string.fmt_freeze_q, app.label)) },
            text = {
                Text(
                    stringResource(R.string.fmt_freeze_disable_explain, app.label, app.packageName)
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmFreeze = null; runAction(app, true) }) { Text(stringResource(R.string.freeze)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFreeze = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    Surface(color = FZ_BG, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FzButton(tr(R.string.back_2)) { onBack() }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(stringResource(R.string.smart_freeze), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                    Text(
                        stringResource(R.string.freeze_apps_through_the_lane_the_hail_trick_no_r),
                        fontSize = 11.sp, color = FZ_GRAY
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                stringResource(R.string.foxlink_lane) + fzLaneText(),
                fontSize = 12.sp,
                color = if (FoxlinkLane.isConnected()) FZ_GREEN else FZ_AMBER
            )
            Text(
                tr(R.string.frm_commands_run_through_the_graduated_executor),
                fontSize = 11.sp, color = FZ_GRAY
            )
            if (laneDown) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    stringResource(R.string.the_lane_is_down_so_freeze_and_unfreeze_are_grey),
                    fontSize = 11.sp, color = FZ_AMBER
                )
            }
            note?.let {
                Spacer(modifier = Modifier.height(6.dp))
                Text(it, fontSize = 11.sp, color = if (noteIsError) FZ_RED else FZ_GREEN)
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
                Text(stringResource(R.string.loading_apps), fontSize = 12.sp, color = FZ_GRAY)
            } else {
                val filtered = list.filter {
                    query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                val frozenCount = list.count { it.frozen }
                Text(
                    stringResource(R.string.fmt_user_apps_frozen, filtered.size, frozenCount),
                    fontSize = 11.sp, color = FZ_GRAY
                )
                Spacer(modifier = Modifier.height(6.dp))
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.packageName }) { app ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        ) {
                            if (app.icon != null) {
                                Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                            } else {
                                Spacer(modifier = Modifier.size(36.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, fontSize = 13.sp, color = Color.White)
                                Text(app.packageName, fontSize = 10.sp, color = FZ_GRAY)
                                if (app.frozen) {
                                    Text(
                                        stringResource(R.string.frozen),
                                        fontSize = 9.sp, color = FZ_ICE, fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .background(FZ_PANEL, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            val busy = busyPkg == app.packageName
                            FzButton(
                                text = when {
                                    busy -> tr(R.string.bg2_working)
                                    app.frozen -> tr(R.string.fz_unfreeze)
                                    else -> tr(R.string.freeze)
                                },
                                enabled = !laneDown && busyPkg == null
                            ) {
                                if (app.frozen) runAction(app, false) else confirmFreeze = app
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FzButton(tr(R.string.fz_refresh_list)) { reload() }
            }
        }
    }
}
