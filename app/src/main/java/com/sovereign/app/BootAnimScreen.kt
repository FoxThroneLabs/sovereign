package com.sovereign.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private const val BA_PREFS = "sovereign_prefs"
private const val BA_NAME = "bootanim_name"

private fun displayName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "bootanimation.zip"

/** Tweaks tab: pick a boot animation zip and show it at every boot (root). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BootAnimationCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val prefs = remember { context.getSharedPreferences(BA_PREFS, Context.MODE_PRIVATE) }

    var state by remember { mutableStateOf<BootAnimBackend.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf<BootAnimBackend.Prepared?>(null) }
    var confirmStock by remember { mutableStateOf(false) }
    var currentName by remember { mutableStateOf(prefs.getString(BA_NAME, null)) }

    suspend fun reload() { state = BootAnimBackend.state(context) }
    LaunchedEffect(Unit) { reload() }

    fun toast(s: String) = Toast.makeText(context, s, Toast.LENGTH_LONG).show()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val name = displayName(context, uri)
            when (val r = BootAnimBackend.prepare(context, uri, name)) {
                is BootAnimBackend.Prep.Ok -> prepared = r.p
                is BootAnimBackend.Prep.Bad -> toast(context.getString(r.reason, r.arg))
            }
            busy = false
        }
    }

    fun play() {
        if (busy) return
        busy = true
        playing = true
        scope.launch {
            val r = BootAnimBackend.play(10)
            if (!r.ok) toast(context.getString(R.string.files_op_failed, r.message))
            playing = false
            busy = false
        }
    }

    InfoCard(tr(R.string.ba_title)) {
        Text(tr(R.string.ba_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == BootAnimBackend.Lane.NO_ROOT ->
                Text(tr(R.string.ba_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.lane == BootAnimBackend.Lane.NO_BOOT_SCRIPTS ->
                Text(tr(R.string.ba_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            s.targets.isEmpty() && !s.installed ->
                Text(tr(R.string.ba_no_target), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val now = if (s.installed) {
                    tr(R.string.ba_now_custom, currentName ?: "bootanimation.zip")
                } else {
                    tr(R.string.ba_now_stock)
                }
                Text(now, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (s.installed && !s.live) {
                    Text(tr(R.string.ba_after_restart), color = theme.mutedText, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { if (!busy) picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.ba_choose), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    Button(
                        onClick = { play() },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                    ) { Text(tr(R.string.ba_play), color = theme.bodyText) }
                    if (s.installed) {
                        Button(
                            onClick = { confirmStock = true },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                        ) { Text(tr(R.string.ba_stock), color = theme.bodyText) }
                    }
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            if (playing) Text(tr(R.string.ba_playing), color = theme.mutedText, fontSize = 12.sp)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }

    prepared?.let { p ->
        AlertDialog(
            onDismissRequest = { if (!busy) prepared = null },
            containerColor = theme.cardFill,
            title = { Text(p.name, color = theme.bodyText, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    p.preview?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        tr(R.string.ba_info, p.desc.width, p.desc.height, p.desc.fps, p.frames),
                        color = theme.bodyText,
                        fontSize = 13.sp,
                    )
                    if (p.repacked) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(tr(R.string.ba_repacked), color = theme.mutedText, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(tr(R.string.ba_how), color = theme.mutedText, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val r = BootAnimBackend.install(p)
                        if (r.ok) {
                            prefs.edit().putString(BA_NAME, p.name).apply()
                            currentName = p.name
                            toast(context.getString(R.string.ba_set))
                        } else {
                            toast(context.getString(R.string.files_op_failed, r.message))
                        }
                        prepared = null
                        reload()
                        busy = false
                    }
                }) { Text(tr(R.string.ba_use), color = theme.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { prepared = null }) { Text(tr(R.string.cancel), color = theme.mutedText) }
            },
        )
    }

    if (confirmStock) {
        ConfirmActionDialog(
            title = tr(R.string.ba_stock_title),
            message = tr(R.string.ba_stock_body),
            confirmText = tr(R.string.ba_stock),
            onConfirm = {
                confirmStock = false
                busy = true
                scope.launch {
                    val r = BootAnimBackend.remove()
                    if (r.ok) {
                        prefs.edit().remove(BA_NAME).apply()
                        currentName = null
                        toast(context.getString(R.string.ba_stock_done))
                    } else {
                        toast(context.getString(R.string.files_op_failed, r.message))
                    }
                    reload()
                    busy = false
                }
            },
            onDismiss = { confirmStock = false },
        )
    }
}
