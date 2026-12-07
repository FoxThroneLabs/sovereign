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

/**
 * Real Module Store UI -- lists the curated catalog from ModuleRepositoryClient
 * and installs modules fully in-app: download the zip (RomDownloader),
 * install it through sovereignd's Module Engine (ModuleEngine), then
 * report the result. There is no foreign-root install path: without
 * sovereignd, installs say so instead of shelling out to Magisk.
 *
 * Drop ModuleStoreContent() inside the Modules tab where the store card goes.
 */
@Composable
fun ModuleStoreContent() {
    var modules by remember { mutableStateOf<List<RemoteModule>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Round 14c: install a module zip the user already has on the
    // phone (outside the catalog), through the Module Engine like
    // the catalog Install button.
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
                } else {
                    status = "Installing via the Module Engine..."
                    val installRes = withContext(Dispatchers.IO) {
                        ModuleEngine.installZip(context, picked)
                    }
                    status = if (installRes.startsWith("Error")) {
                        installRes
                    } else {
                        "Module $installRes installed — reboot to activate!"
                    }
                    picked.delete()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        modules = ModuleRepositoryClient.fetchAvailableModules()
        loading = false
    }

    Column(modifier = Modifier.fillMaxWidth()) {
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
                        progress = if (installingId == module.id) progress else 0,
                        installEnabled = installingId == null,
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
                                    status = "Installing ${module.name} via the Module Engine..."
                                    val installRes = withContext(Dispatchers.IO) {
                                        ModuleEngine.installZip(context, result.file)
                                    }
                                    status = when {
                                        installRes == module.id ->
                                            "${module.name} installed — reboot to activate!"
                                        installRes.startsWith("Error") -> installRes
                                        // The zip's module.prop named a different
                                        // module than the catalog entry.
                                        else ->
                                            "Warning: ${module.name} installed as module '$installRes', not '${module.id}' — check it before rebooting"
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
}

@Composable
private fun ModuleStoreRow(
    module: RemoteModule,
    isInstalling: Boolean,
    progress: Int,
    installEnabled: Boolean,
    onInstall: () -> Unit
) {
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
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onInstall,
                enabled = installEnabled,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
            ) {
                Text(if (isInstalling) "..." else "Install", fontSize = 13.sp)
            }
        }
        if (isInstalling && progress > 0) {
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
