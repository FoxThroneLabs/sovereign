package com.sovereign.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Bootloop rescue card for the Modules screen.
 *
 * - Degraded: a red banner with why rescue ran, the suspect module,
 *   what it turned off, and the three ways out (rescue-clear).
 * - Normal: the "next boot safe" switch (rescue-arm), plus any
 *   modules disabled for timing out in post-fs-data.
 * - Daemon unreachable / pre-0.9.0: renders nothing.
 *
 * [onChanged] runs after a clear so the module list can reload.
 */
@Composable
fun RescueCard(onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<RescueEngine.Status?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<RescueEngine.ClearMode?>(null) }

    suspend fun refresh() {
        status = withContext(Dispatchers.IO) { RescueEngine.status() }
    }

    LaunchedEffect(Unit) { refresh() }

    val s = status ?: return
    val red = Color(0xFFE5484D)
    val muted = Color(0xFF9A97A3)
    val body = Color(0xFFE8E6E3)
    val accent = Color(0xFFFF7A1A)

    if (s.degraded) {
        InfoCard("⚠ Safe mode — modules are off") {
            val rec = s.record
            Column {
                Text(
                    text = if (rec != null)
                        "Sovereign turned modules off because ${RescueEngine.describeReason(rec.reason)}."
                    else
                        "Sovereign is in safe mode. Modules will not run until you clear it.",
                    color = body, fontSize = 14.sp
                )
                if (rec != null) {
                    if (rec.at > 0) {
                        Text(
                            "When: " + DateFormat.getDateTimeInstance().format(Date(rec.at * 1000)),
                            color = muted, fontSize = 12.sp
                        )
                    }
                    when {
                        rec.suspectId != null -> Text(
                            "Likely cause: ${rec.suspectId}" +
                                (rec.suspectStage?.let { " (during $it)" } ?: ""),
                            color = red, fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                        rec.completedPhase != null -> Text(
                            "The failed boot finished every module step (${rec.completedPhase}), so no single module is blamed.",
                            color = muted, fontSize = 12.sp
                        )
                    }
                    if (rec.autoDisabled.isNotEmpty()) {
                        Text(
                            "Turned off: " + rec.autoDisabled.joinToString(", "),
                            color = muted, fontSize = 12.sp
                        )
                    }
                    if (rec.kmsgSaved) {
                        Text(
                            "The last boot's kernel log was saved (last_kmsg.txt) for the support bundle.",
                            color = muted, fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                val hasSuspect = rec?.suspectId != null
                if (hasSuspect) {
                    M3Button(
                        onClick = { confirm = RescueEngine.ClearMode.EXCEPT_SUSPECT },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = accent)
                    ) { Text("Turn modules back on, except ${rec!!.suspectId}") }
                }
                OutlinedButton(
                    onClick = { confirm = RescueEngine.ClearMode.ALL },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Turn all modules back on", color = body) }
                OutlinedButton(
                    onClick = { confirm = RescueEngine.ClearMode.NONE },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Leave modules off, exit safe mode", color = body) }
            }
        }
        Spacer(Modifier.height(16.dp))
    } else {
        InfoCard("Boot safety") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (s.skipNextBoot) "Next boot: modules will be skipped (safe mode)."
                        else "Trying a risky module? Make the next boot skip modules, just once.",
                        color = if (s.skipNextBoot) accent else muted, fontSize = 13.sp
                    )
                }
                if (!s.skipNextBoot) {
                    OutlinedButton(
                        onClick = {
                            busy = true
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { RescueEngine.armNextBootSafe() }
                                Toast.makeText(
                                    context,
                                    if (ok) "Next boot will skip modules" else "Could not reach sovereignd",
                                    Toast.LENGTH_SHORT
                                ).show()
                                refresh()
                                busy = false
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Make next boot safe", color = body) }
                }
                if (s.timeoutDisabled.isNotEmpty()) {
                    Text(
                        "Turned off for hanging at boot twice in a row: " + s.timeoutDisabled.joinToString(", "),
                        color = red, fontSize = 12.sp
                    )
                }
                Text(
                    "Also: hold volume-down after the \"G\" logo to boot in safe mode.",
                    color = muted, fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    confirm?.let { mode ->
        val suspect = s.record?.suspectId
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Exit safe mode?") },
            text = {
                Text(
                    when (mode) {
                        RescueEngine.ClearMode.EXCEPT_SUSPECT ->
                            "Modules rescue turned off come back on, except $suspect. They start at the next reboot."
                        RescueEngine.ClearMode.ALL ->
                            "Every module rescue turned off comes back on, including the likely cause. If it still fails, rescue will trip again after 3 failed boots."
                        RescueEngine.ClearMode.NONE ->
                            "Safe mode ends but modules stay off. Turn them on one by one below."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    busy = true
                    scope.launch {
                        val back = withContext(Dispatchers.IO) { RescueEngine.clear(mode) }
                        Toast.makeText(
                            context,
                            when {
                                back == null -> "Could not clear safe mode"
                                back.isEmpty() -> "Safe mode cleared"
                                else -> "Safe mode cleared — reboot to start ${back.size} module(s)"
                            },
                            Toast.LENGTH_LONG
                        ).show()
                        refresh()
                        busy = false
                        onChanged()
                    }
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
}
