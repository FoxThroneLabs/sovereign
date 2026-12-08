package com.sovereign.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Real Module Store UI -- lists the curated catalog from ModuleRepositoryClient
 * and installs modules fully in-app: download the zip (RomDownloader),
 * install it through sovereignd's Module Engine (ModuleEngine) on
 * SOVEREINED devices, or flash it (magisk --install-module via
 * RootShell) under a foreign root, then report the result.
 *
 * Drop ModuleStoreContent() inside the Modules tab where the store card goes.
 */
@Composable
fun ModuleStoreContent() {
    var modules by remember { mutableStateOf<List<RemoteModule>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var viewingId by remember { mutableStateOf<String?>(null) }
    var codeSource by remember { mutableStateOf<ModuleCodeSource?>(null) }
    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Round 14c: install a module zip the user already has on the
    // phone (outside the catalog). Same two routes as the catalog
    // Install button: the Module Engine on SOVEREINED devices,
    // magisk under a foreign root.
    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = "Reading module zip..."
                val picked = withContext(Dispatchers.IO) {
                    ModuleEngine.copyPickedZip(context, uri)
                }
                if (picked == null) {
                    status = "Error: could not read the picked file"
                } else if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                    status = "Installing via the Module Engine..."
                    val installRes = ModuleEngine.installZip(context, picked)
                    status = if (installRes.startsWith("Error")) {
                        installRes
                    } else {
                        "Module $installRes installed — reboot to activate!"
                    }
                } else {
                    status = "Flashing..."
                    val out = RootShell.execute(
                        "magisk --install-module " + picked.absolutePath
                    )
                    status = if (
                        out.contains("Success", ignoreCase = true) ||
                        out.contains("Done", ignoreCase = true)
                    ) {
                        "Module installed — reboot to activate!"
                    } else {
                        "Flash finished: " + out.lineSequence().firstOrNull().orEmpty()
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        modules = ModuleRepositoryClient.fetchAvailableModules()
        loading = false
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        RiddlebookSection()
        when {
            loading -> {
                Text("Loading modules...", color = Color.Gray, fontSize = 14.sp)
            }
            modules.isEmpty() -> {
                Text(
                    "No modules found — is the sovereign-modules repo live?",
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }
            else -> {
                modules.forEach { module ->
                    ModuleStoreRow(
                        module = module,
                        isInstalling = installingId == module.id,
                        isViewing = viewingId == module.id,
                        progress = if (installingId == module.id || viewingId == module.id) progress else 0,
                        installEnabled = installingId == null && viewingId == null,
                        onViewCode = {
                            // Native catalog modules only: download the
                            // package purely to READ it in the code
                            // viewer. Viewing never installs.
                            scope.launch {
                                viewingId = module.id
                                progress = 0
                                status = "Downloading ${module.name} to inspect — viewing never installs..."
                                val result = RomDownloader.download(
                                    url = module.zipUrl,
                                    fileName = module.id + ".zip",
                                    onProgress = { percent, _, _ ->
                                        if (percent >= 0) progress = percent
                                    }
                                )
                                if (result.success && result.file != null) {
                                    status = "Viewing ${module.name} — read-only, nothing installed."
                                    codeSource = ModuleCodeSource.Package(
                                        zipFile = result.file,
                                        downloadSha256 = result.sha256,
                                        displayName = module.name,
                                        signature = module.signature
                                    )
                                } else {
                                    status = "Couldn't download ${module.name} to inspect: " +
                                        (result.error ?: "unknown error")
                                }
                                viewingId = null
                            }
                        },
                        onInstall = {
                            scope.launch {
                                installingId = module.id
                                progress = 0
                                status = "Downloading ${module.name}..."
                                val result = RomDownloader.download(
                                    url = module.zipUrl,
                                    fileName = module.id + ".zip",
                                    onProgress = { percent, _, _ ->
                                        if (percent >= 0) progress = percent
                                    }
                                )
                                if (result.success && result.file != null) {
                                    if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                                        status = "Installing ${module.name} via the Module Engine..."
                                        val installRes = ModuleEngine.installZip(context, result.file)
                                        status = if (installRes == module.id) {
                                            "${module.name} installed — reboot to activate!"
                                        } else {
                                            installRes
                                        }
                                    } else {
                                        status = "Flashing ${module.name}..."
                                        val out = RootShell.execute(
                                            "magisk --install-module " + result.file.absolutePath
                                        )
                                        status = if (
                                            out.contains("Success", ignoreCase = true) ||
                                            out.contains("Done", ignoreCase = true)
                                        ) {
                                            "${module.name} installed — reboot to activate!"
                                        } else {
                                            "Flash finished: " + out.lineSequence().firstOrNull().orEmpty()
                                        }
                                    }
                                } else {
                                    status = "Download failed: " + (result.error ?: "unknown error")
                                }
                                installingId = null
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { storageLauncher.launch("application/zip") },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35))
        ) {
            Text("Install from storage", color = Color(0xFFF97316), fontSize = 13.sp)
        }

        status?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF97316), fontSize = 13.sp)
        }
    }

    codeSource?.let { src ->
        ModuleCodeViewerDialog(source = src, onDismiss = { codeSource = null })
    }
}

@Composable
private fun ModuleStoreRow(
    module: RemoteModule,
    isInstalling: Boolean,
    isViewing: Boolean,
    progress: Int,
    installEnabled: Boolean,
    onViewCode: () -> Unit,
    onInstall: () -> Unit
) {
    // Signature state for this row: UNSIGNED straight from the
    // catalog when no signature is published. When one IS published,
    // the state is computed on real package bytes: the copy already
    // in the downloads folder when there is one (fast path), and
    // otherwise a fresh download through RomDownloader — the same
    // download View code makes — so a signed module shows its true
    // verdict on a fresh store open, not "not yet verified" just
    // because nobody downloaded it yet. SIGNED_UNVERIFIED remains
    // only for a download that genuinely cannot complete.
    // Recomputed after an install/view download lands.
    var sigState by remember(module.id) { mutableStateOf<ModuleSigning.State?>(null) }
    LaunchedEffect(module.id, isInstalling, isViewing) {
        sigState = withContext(Dispatchers.IO) {
            val info = module.signature
            if (info == null) {
                ModuleSigning.State.UNSIGNED
            } else {
                val dir = File("/sdcard/Download/${RomDownloader.DOWNLOAD_SUBDIR}")
                val local = listOf(
                    File(dir, module.id + ".zip"),
                    File(dir, module.id + "-new.zip")
                ).firstOrNull { it.isFile }
                val localBytes = local?.let {
                    try { it.readBytes() } catch (e: Exception) { null }
                }
                val downloadedBytes = if (localBytes == null) {
                    val result = RomDownloader.download(
                        url = module.zipUrl,
                        fileName = module.id + ".zip"
                    )
                    result.file?.let {
                        try { it.readBytes() } catch (e: Exception) { null }
                    }
                } else {
                    null
                }
                ModuleSigning.stateForStore(info, localBytes, downloadedBytes)
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    module.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "v${module.version} by ${module.author}",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                if (module.description.isNotBlank()) {
                    Text(module.description, color = Color.Gray, fontSize = 12.sp)
                }
                sigState?.let { state ->
                    Text(
                        ModuleSigning.labelFor(state),
                        color = when (state) {
                            ModuleSigning.State.VERIFIED -> Color(0xFF4ADE80)
                            ModuleSigning.State.MISMATCH -> Color(0xFFEF4444)
                            else -> Color.Gray
                        },
                        fontSize = 11.sp
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
                onClick = onViewCode,
                enabled = installEnabled
            ) {
                Text(
                    if (isViewing) "..." else "View code",
                    color = Color(0xFFF97316),
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Button(
                onClick = onInstall,
                enabled = installEnabled,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
            ) {
                Text(if (isInstalling) "..." else "Install", fontSize = 13.sp)
            }
        }
        if ((isInstalling || isViewing) && progress > 0) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                color = Color(0xFFF97316)
            )
        }
    }
}
