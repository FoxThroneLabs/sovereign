package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Real ROM Hub catalog -- detects THIS phone's ROM (device codename +
 * running build) and lists ONLY the matching catalog entries from
 * RomRepositoryClient (roms.json in the sovereign-roms repo). Downloads
 * happen in-app via RomDownloader, verifying SHA-256 against the catalog
 * entry before reporting success. No links out, no catalog browsing.
 * NO flashing -- download + verify only.
 *
 * Drop RomHubContent() inside the "Pixel ROM Hub" InfoCard in the Tools tab.
 */
@Composable
fun RomHubContent() {
    var roms by remember { mutableStateOf<List<RemoteRom>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val fetched = RomRepositoryClient.fetchRomsForDeviceOrNull(Build.DEVICE)
        if (fetched == null) {
            loadFailed = true
        } else {
            roms = fetched.filter { it.build.equals(Build.ID, ignoreCase = true) }
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            loading -> {
                Text(stringResource(R.string.loading_catalog), color = Color.Gray, fontSize = 14.sp)
            }
            loadFailed -> {
                Text(
                    stringResource(R.string.couldn_t_load_the_catalog_check_your_connection),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }
            roms.isEmpty() -> {
                Text(
                    "No catalog entry for this build (${Build.ID}) yet — the hub lists only the ROM this phone is running.",
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }
            else -> {
                roms.forEach { rom ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${rom.version} — ${rom.build}",
                                color = currentTheme().bodyText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "${rom.type.uppercase()} · ${rom.sizeGb} GB",
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    downloadingId = rom.id
                                    progress = 0
                                    status = "Downloading ${rom.build}..."
                                    val result = RomDownloader.download(
                                        url = rom.downloadUrl,
                                        fileName = rom.id + ".zip",
                                        onProgress = { percent, _, _ ->
                                            if (percent >= 0) progress = percent
                                        }
                                    )
                                    status = when {
                                        !result.success ->
                                            "Download failed: " + (result.error ?: "unknown error")
                                        rom.sha256 != null && result.sha256 != null &&
                                            !rom.sha256.equals(result.sha256, ignoreCase = true) ->
                                            "Downloaded but SHA-256 MISMATCH — do not flash!"
                                        rom.sha256 != null && result.sha256 == null ->
                                            "Downloaded — SHA-256 could not be computed, so it is NOT verified"
                                        rom.sha256 != null ->
                                            "Downloaded + SHA-256 verified ✓"
                                        else ->
                                            "Downloaded (no catalog hash to verify against)"
                                    }
                                    downloadingId = null
                                }
                            },
                            enabled = downloadingId == null,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                        ) {
                            Text(if (downloadingId == rom.id) "..." else "Download", fontSize = 13.sp)
                        }
                    }
                    if (downloadingId == rom.id && progress > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(0xFFF97316)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }

        status?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF97316), fontSize = 13.sp)
        }
    }
}
