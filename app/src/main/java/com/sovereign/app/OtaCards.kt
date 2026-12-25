package com.sovereign.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Orange = Color(0xFFF97316)

private fun buildDate(epochSeconds: Long): String =
    if (epochSeconds <= 0) "" else
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(epochSeconds * 1000))

/** The build the phone is running, by the feed's datetime. */
private fun isRunning(b: RomFeed.Build) = b.datetime == android.os.Build.TIME / 1000

@Composable
private fun CardButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF2A2A35),
            disabledContainerColor = Color(0xFF2A2A35),
            contentColor = Color.White,
            disabledContentColor = Color.Gray
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(text = text, color = if (enabled) Orange else Color.Gray, fontWeight = FontWeight.Bold)
    }
}

/**
 * OTA Updates card body for a custom ROM: checks the ROM's own feed and
 * installs updates inside Sovereign ([OtaInstaller]).
 */
@Composable
fun RomOtaSection(rom: RomDetect.Rom) {
    val context = LocalContext.current
    val state by OtaInstaller.state.collectAsState()
    var confirm by remember { mutableStateOf<RomFeed.Build?>(null) }
    LaunchedEffect(Unit) {
        if (state is OtaInstaller.State.Idle) OtaInstaller.check(context)
    }

    StatusRow(stringResource(R.string.lbl_rom), rom.name, true)
    rom.basedOn?.let { StatusRow(stringResource(R.string.lbl_rom_based_on), it, true) }
    if (rom.version.isNotBlank()) StatusRow(stringResource(R.string.lbl_rom_version), rom.version, true)
    rom.maintainer?.let { StatusRow(stringResource(R.string.lbl_rom_maintainer), it, true) }

    val status = stringResource(R.string.lbl_ota_status)
    when (val s = state) {
        OtaInstaller.State.Idle, OtaInstaller.State.Checking ->
            StatusRow(status, tr(R.string.ota_checking), true)

        OtaInstaller.State.NoFeed -> {
            StatusRow(status, tr(R.string.ota_no_feed_short), false)
            Text(stringResource(R.string.ota_no_feed, rom.name), color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.open_rom_updater, rom.name)) { openRomUpdater(context, rom) }
        }

        is OtaInstaller.State.CheckFailed -> {
            StatusRow(status, tr(R.string.ota_check_failed_short), false)
            Text(s.reason, color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.ota_check_again)) { OtaInstaller.check(context) }
        }

        is OtaInstaller.State.UpToDate -> {
            StatusRow(status, tr(R.string.ota_up_to_date), true)
            s.latest?.let { StatusRow(stringResource(R.string.lbl_ota_latest), "${it.version} · ${buildDate(it.datetime)}", true) }
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.ota_check_again)) { OtaInstaller.check(context) }
        }

        is OtaInstaller.State.Available -> {
            val b = s.build
            StatusRow(status, tr(R.string.ota_update_available_short), false)
            StatusRow(stringResource(R.string.lbl_ota_new_build), "${b.version} · ${buildDate(b.datetime)}", true)
            b.osPatchLevel?.let { StatusRow(stringResource(R.string.lbl_security_patch_2), it, true) }
            StatusRow(stringResource(R.string.lbl_ota_size), Formatter.formatFileSize(context, b.size), true)
            RomChangelog()
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.ota_install_update)) { confirm = b }
        }

        OtaInstaller.State.Starting -> {
            StatusRow(status, tr(R.string.ota_starting), true)
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Orange)
        }

        is OtaInstaller.State.Installing -> {
            val label = when (s.phase) {
                OtaInstaller.Phase.DOWNLOADING -> tr(R.string.ota_installing, s.percent)
                OtaInstaller.Phase.VERIFYING -> tr(R.string.ota_verifying, s.percent)
                OtaInstaller.Phase.FINALIZING -> tr(R.string.ota_finalizing, s.percent)
            }
            StatusRow(status, label, true)
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth(), color = Orange)
            Spacer(modifier = Modifier.height(4.dp))
            Text(stringResource(R.string.ota_keep_using), color = Color.Gray, fontSize = 12.sp)
            if (s.phase == OtaInstaller.Phase.DOWNLOADING) {
                Spacer(modifier = Modifier.height(8.dp))
                CardButton(stringResource(R.string.cancel)) { OtaInstaller.cancel(context) }
            }
        }

        OtaInstaller.State.KeepingRoot -> {
            StatusRow(status, tr(R.string.ota_keeping_root), true)
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Orange)
        }

        is OtaInstaller.State.Ready -> {
            StatusRow(status, tr(R.string.ota_ready_short), true)
            Text(stringResource(R.string.ota_ready_restart), color = Color.Gray, fontSize = 13.sp)
            Text(s.rootNote, color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.ota_restart_now)) { OtaInstaller.restart() }
        }

        is OtaInstaller.State.Failed -> {
            StatusRow(status, tr(R.string.ota_failed_short), false)
            Text(s.reason, color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            CardButton(stringResource(R.string.ota_check_again)) { OtaInstaller.check(context) }
        }
    }

    confirm?.let { b ->
        ConfirmActionDialog(
            title = tr(R.string.ota_confirm_title, rom.name, b.version),
            message = tr(R.string.ota_confirm_body, Formatter.formatFileSize(context, b.size)),
            confirmText = tr(R.string.ota_install),
            onConfirm = { confirm = null; OtaInstaller.install(context, b) },
            onDismiss = { confirm = null },
        )
    }
}

/**
 * ROM Hub body for a custom ROM: what the phone runs and the ROM's own
 * official zips from its feed, each downloadable with its checksum verified.
 */
@Composable
fun CustomRomHub(rom: RomDetect.Rom) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val builds by OtaInstaller.builds.collectAsState()
    val state by OtaInstaller.state.collectAsState()
    var downloading by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (state is OtaInstaller.State.Idle) OtaInstaller.check(context)
    }

    StatusRow(stringResource(R.string.lbl_device), "${android.os.Build.MODEL} (${android.os.Build.DEVICE})", true)
    StatusRow(stringResource(R.string.lbl_rom), rom.name, true)
    if (rom.version.isNotBlank()) StatusRow(stringResource(R.string.lbl_rom_version), rom.version, true)
    rom.maintainer?.let { StatusRow(stringResource(R.string.lbl_rom_maintainer), it, true) }
    StatusRow(stringResource(R.string.lbl_security_patch_2), android.os.Build.VERSION.SECURITY_PATCH, true)
    StatusRow(stringResource(R.string.lbl_source), tr(R.string.hub_source_rom, rom.name), true)
    Spacer(modifier = Modifier.height(8.dp))

    if (builds.isEmpty()) {
        val note = when (val s = state) {
            OtaInstaller.State.NoFeed -> stringResource(R.string.ota_no_feed, rom.name)
            is OtaInstaller.State.CheckFailed -> s.reason
            OtaInstaller.State.Idle, OtaInstaller.State.Checking -> stringResource(R.string.loading_catalog)
            else -> stringResource(R.string.hub_no_files)
        }
        Text(note, color = Color.Gray, fontSize = 14.sp)
    } else {
        Text(stringResource(R.string.hub_rom_files, rom.name), color = currentTheme().bodyText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        builds.forEach { b ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Zero-width spaces let a long zip name wrap at its hyphens, not mid-word.
                    Text(b.fileName.replace("-", "-\u200B"), color = currentTheme().bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    val bits = listOfNotNull(
                        b.version.takeIf { it.isNotBlank() },
                        buildDate(b.datetime).takeIf { it.isNotBlank() },
                        Formatter.formatFileSize(context, b.size),
                        if (isRunning(b)) tr(R.string.hub_running) else null,
                    )
                    Text(bits.joinToString(" · "), color = if (isRunning(b)) Color(0xFF34D399) else Color.Gray, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    modifier = Modifier.align(Alignment.End),
                    onClick = {
                        scope.launch {
                            downloading = b.fileName
                            progress = 0
                            message = tr(R.string.ms_downloading, b.fileName)
                            val result = RomDownloader.download(url = b.url, fileName = b.fileName) { pct, _, _ ->
                                if (pct >= 0) progress = pct
                            }
                            message = when {
                                !result.success -> tr(R.string.hub_download_failed, result.error ?: "?")
                                b.sha256 != null && result.sha256 != null && !b.sha256.equals(result.sha256, ignoreCase = true) ->
                                    tr(R.string.rhc_downloaded_but_sha_256_mismatch_do)
                                b.sha256 != null && result.sha256 == null -> tr(R.string.rhc_downloaded_sha_256_could_not_be)
                                b.sha256 != null -> tr(R.string.rhc_downloaded_sha_256_verified)
                                else -> tr(R.string.rhc_downloaded_no_catalog_hash_to_verify)
                            }
                            downloading = null
                        }
                    },
                    enabled = downloading == null,
                    colors = ButtonDefaults.buttonColors(containerColor = Orange)
                ) {
                    Text(if (downloading == b.fileName) "…" else stringResource(R.string.hub_download), fontSize = 13.sp)
                }
            }
            if (downloading == b.fileName && progress > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(), color = Orange)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        message?.let { Text(it, color = Color.Gray, fontSize = 13.sp) }
        RomChangelog()
    }
    Spacer(modifier = Modifier.height(4.dp))
    Text(stringResource(R.string.hub_stock_hidden, rom.name), color = Color.Gray, fontSize = 12.sp)
}

/**
 * "Changelog" row that opens the ROM's published notes for this device (fetched
 * with the feed). Shows nothing when the ROM publishes none.
 */
@Composable
internal fun RomChangelog() {
    val text by OtaInstaller.changelog.collectAsState()
    val notes = text ?: return
    var open by remember { mutableStateOf(false) }
    Spacer(modifier = Modifier.height(4.dp))
    androidx.compose.material3.TextButton(onClick = { open = !open }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Text(
            stringResource(if (open) R.string.hub_changelog_hide else R.string.hub_changelog_show),
            color = Orange, fontSize = 14.sp, fontWeight = FontWeight.Bold
        )
    }
    if (open) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(notes, color = currentTheme().bodyText, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
