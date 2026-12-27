package com.sovereign.app

// Reboot Quick Settings tile (Dec 21, 2026): a "Sovereign Power" QS tile that
// opens a small reboot menu — the same actions as the Foxgate fox-button portal
// (Reboot / Recovery / Bootloader / Download / EDL), reusing RootShell.execute.
// The advanced reboots are gated behind root (RootShell.isRooted); the tile is
// the reliable, no-SystemUI-hook route to those actions. A true entry in the
// long-press-Power menu would need a SystemUI overlay / Magisk module — a
// separate, device-specific effort tracked as a follow-up.

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val POWER_ACCENT = Color(0xFFF2771A)
private val POWER_DANGER = Color(0xFFEF4444)

private data class RebootOption(
    val label: String,
    val command: String,
    val icon: String,
    val danger: Boolean
)

// Reboot targets the device actually supports. Reboot/Recovery/Bootloader are
// universal. "Download" is Samsung (Odin) only; "EDL" is Qualcomm only — both
// do nothing on a Pixel/Tensor, so they're hidden unless the hardware matches,
// rather than shown as dead buttons that look broken.
private fun rebootOptions(): List<RebootOption> {
    val list = mutableListOf(
        RebootOption(tr(R.string.reboot), "reboot", "\uD83D\uDD04", danger = false),
        RebootOption(tr(R.string.sv_reboot_to_recovery), "reboot recovery", "\uD83D\uDEE0\uFE0F", danger = false),
        RebootOption(tr(R.string.sv_reboot_to_bootloader), "reboot bootloader", "\u26A1", danger = false)
    )
    val mfr = Build.MANUFACTURER?.lowercase().orEmpty()
    val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER?.lowercase().orEmpty() else ""
    if (mfr.contains("samsung")) {
        list.add(RebootOption(tr(R.string.sv_reboot_to_download), "reboot download", "\uD83D\uDCE5", danger = true))
    }
    if (soc.contains("qualcomm") || soc.contains("qti")) {
        list.add(RebootOption(tr(R.string.sv_reboot_to_edl), "reboot edl", "\uD83D\uDD12", danger = true))
    }
    return list
}

/** The QS tile. Opens the reboot menu activity; never crashes the QS panel. */
class RebootTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        try {
            qsTile?.let { tile ->
                tile.state = Tile.STATE_INACTIVE
                tile.updateTile()
            }
        } catch (e: Exception) { }
    }

    override fun onClick() {
        super.onClick()
        try {
            val intent = Intent(this, RebootMenuActivity::class.java)
                .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            // A tile must never take the QS panel down with it.
        }
    }
}

/** Translucent activity that shows the reboot action sheet. */
class RebootMenuActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RebootMenuDialog(onFinish = { finish() })
        }
    }
}

@Composable
private fun RebootMenuDialog(onFinish: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var confirm by remember { mutableStateOf<RebootOption?>(null) }
    var working by remember { mutableStateOf(false) }
    val options = remember { rebootOptions() }

    LaunchedEffect(Unit) {
        rooted = withContext(Dispatchers.IO) { RootShell.isRooted() }
    }

    Dialog(
        onDismissRequest = onFinish,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF15131A))
                .border(1.dp, POWER_ACCENT.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
                .padding(18.dp)
        ) {
            Text(
                tr(R.string.rt_sovereign_power),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when (rooted) {
                    null -> tr(R.string.rt_checking_root_u2026)
                    false -> tr(R.string.rt_root_required_u2014_these_reboots_run)
                    else -> tr(R.string.rt_pick_where_to_reboot_download_edl)
                },
                color = if (rooted == false) POWER_DANGER else Color.Gray,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(14.dp))

            options.forEach { opt ->
                val enabled = rooted == true && !working
                val lineColor = if (opt.danger) POWER_DANGER else POWER_ACCENT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(
                            1.dp,
                            lineColor.copy(alpha = if (enabled) 0.4f else 0.12f),
                            RoundedCornerShape(14.dp)
                        )
                        .then(
                            if (enabled) Modifier.clickable { confirm = opt } else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(opt.icon, fontSize = 18.sp, modifier = Modifier.alpha(if (enabled) 1f else 0.4f))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        opt.label,
                        color = if (enabled) Color.White else Color.Gray,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onFinish) { Text(tr(R.string.close), color = Color.Gray) }
            }
        }
    }

    confirm?.let { opt ->
        AlertDialog(
            onDismissRequest = { if (!working) confirm = null },
            containerColor = Color(0xFF1C1922),
            title = {
                Text(tr(R.string.sv_cast, opt.label), color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                val tail = if (opt.command == "reboot") tr(R.string.rt_restart_now)
                    else tr(R.string.rt_reboot_into, opt.command.removePrefix("reboot "))
                Text(tr(R.string.rt_the_phone_will, tail), color = Color.Gray)
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            val out = withContext(Dispatchers.IO) { RootShell.execute(opt.command) }
                            // If this line runs, the reboot didn't take the process down.
                            working = false
                            confirm = null
                            val msg = if (out.startsWith("Error")) tr(R.string.auto_couldnt_reboot, out) else tr(R.string.auto_rebooting)
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text(tr(R.string.reboot_now), color = POWER_DANGER, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !working, onClick = { confirm = null }) {
                    Text(tr(R.string.cancel), color = Color.Gray)
                }
            }
        )
    }
}
