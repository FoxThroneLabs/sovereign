package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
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
 * SOVEREINED devices, or through the Magisk module engine
 * (MagiskModuleEngine, straight into /data/adb/modules) under a foreign
 * root, then report the result.
 *
 * Drop ModuleStoreContent() inside the Modules tab where the store card goes.
 */
@Composable
fun ModuleStoreContent(onInstalled: () -> Unit = {}) {
    var modules by remember { mutableStateOf<List<RemoteModule>>(emptyList()) }
    var revocationStatus by remember { mutableStateOf(ModuleRevocation.NOT_CHECKED) }
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var viewingId by remember { mutableStateOf<String?>(null) }
    var codeSource by remember { mutableStateOf<ModuleCodeSource?>(null) }
    var progress by remember { mutableStateOf(0) }
    // A local zip the install gate sent to the confirmation dialog;
    // non-null while the dialog is up.
    var pendingLocalFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // The result of an install, said where it can be seen: the status line sits under
    // "Install from storage", often off the screen, so it pops up too, and the
    // installed list above is refreshed.
    fun installDone(msg: String, ok: Boolean) {
        status = msg
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        if (ok) onInstalled()
    }

    // The two install routes for a local zip, shared by the direct
    // path and the post-confirmation path: the Module Engine on
    // SOVEREINED devices, the Magisk module engine under a foreign root.
    fun installLocalZip(picked: File) {
        scope.launch {
            if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                status = tr(R.string.ms_installing_via_the_module_engine_2)
                val installRes = ModuleEngine.installZip(context, picked)
                val ok = !installRes.startsWith("Error")
                installDone(if (ok) tr(R.string.ms_module_installed_reboot_to_activate, installRes) else installRes, ok)
            } else {
                status = tr(R.string.ms_installing_via_the_magisk_module_engine_2)
                val installRes = MagiskModuleEngine.installZip(context, picked)
                val ok = !installRes.startsWith("Error")
                installDone(if (ok) tr(R.string.ms_module_installed_reboot_to_activate, installRes) else installRes, ok)
            }
        }
    }

    // Round 14c: install a module zip the user already has on the
    // phone (outside the catalog). Since 1.0.17 the install gate
    // (ModuleInstallGate) decides first, from the picked bytes:
    // the zip's own module.prop names the release it claims to be,
    // so a catalog module is checked against its published
    // signature and the revocation list; anything else is unsigned
    // and goes through the confirmation dialog.
    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = tr(R.string.ms_reading_module_zip)
                val picked = withContext(Dispatchers.IO) {
                    ModuleEngine.copyPickedZip(context, uri)
                }
                if (picked == null) {
                    status = tr(R.string.ms_error_could_not_read_the_picked)
                } else {
                    val decision = withContext(Dispatchers.IO) {
                        val prop = ModuleInstallGate.readModuleProp(picked)
                        val id = prop?.get("id")
                        val versionCode = prop?.get("versionCode")?.toLongOrNull() ?: 0L
                        val catalogModule = id?.let { cid ->
                            modules.firstOrNull { it.id == cid }
                        }
                        val revoked = id != null &&
                            revocationStatus.revocationFor(id, versionCode) != null
                        val bytes = try { picked.readBytes() } catch (e: Exception) { null }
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
                        is ModuleInstallGate.Decision.Block -> status = decision.reason
                        ModuleInstallGate.Decision.NeedsConfirmation -> {
                            status = null
                            pendingLocalFile = picked
                        }
                        ModuleInstallGate.Decision.Allow -> installLocalZip(picked)
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        modules = ModuleRepositoryClient.fetchAvailableModules()
        loading = false
    }

    // Revocation list, on the same refresh path as the catalog:
    // fetched + signature-verified by ModuleRevocationClient (last
    // verified copy cached for offline). Until a verified list
    // exists the status stays NOT_CHECKED and nothing shows as
    // revoked — an unchecked list revokes nothing.
    LaunchedEffect(Unit) {
        revocationStatus = ModuleRevocationClient.load(context)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        RiddlebookSection()
        // Honest compatibility labeling (1.0.17): the engine runs
        // the core Magisk module format, not all of it — say so
        // where modules are installed, not in fine print elsewhere.
        // With the Magisk engine's environment in place, installs go through
        // Magisk's own installer, so the full format works (MagiskEnv).
        var fullMagisk by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { fullMagisk = MagiskEnv.isComplete() }
        Text(
            if (fullMagisk) stringResource(R.string.modules_full_magisk_support)
            else tr(R.string.mom_magisk_format_modules_partial_compatibility_sovereign),
            color = Color.Gray,
            fontSize = 11.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        when {
            loading -> {
                Text(stringResource(R.string.loading_modules), color = Color.Gray, fontSize = 14.sp)
            }
            modules.isEmpty() -> {
                Text(
                    stringResource(R.string.no_modules_found_is_the_sovereign_modules_repo_l),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
            }
            else -> {
                modules.forEach { module ->
                    ModuleStoreRow(
                        module = module,
                        revocation = revocationStatus.revocationFor(module.id, module.versionCode),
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
                                status = tr(R.string.ms_downloading_to_inspect_viewing_never_installs, module.name)
                                val result = RomDownloader.download(
                                    url = module.zipUrl,
                                    fileName = module.id + ".zip",
                                    onProgress = { percent, _, _ ->
                                        if (percent >= 0) progress = percent
                                    }
                                )
                                if (result.success && result.file != null) {
                                    status = tr(R.string.ms_viewing_read_only_nothing_installed, module.name)
                                    codeSource = ModuleCodeSource.Package(
                                        zipFile = result.file,
                                        downloadSha256 = result.sha256,
                                        displayName = module.name,
                                        signature = module.signature
                                    )
                                } else {
                                    status = tr(R.string.ms_couldnt_download_inspect, module.name, result.error ?: tr(R.string.ms_unknown_error))
                                }
                                viewingId = null
                            }
                        },
                        onInstall = {
                            // Revocation gate, enforced here as well as
                            // on the button: a release on the verified
                            // kill-list does not install, full stop.
                            val rev = revocationStatus.revocationFor(module.id, module.versionCode)
                            if (!ModuleRevocation.installAllowed(rev)) {
                                status = if (rev?.reason?.isNotBlank() == true) tr(R.string.ms_revoked_reason, module.name, rev.reason)
                                    else tr(R.string.ms_revoked, module.name)
                            } else {
                            scope.launch {
                                installingId = module.id
                                progress = 0
                                status = tr(R.string.ms_downloading, module.name)
                                val result = RomDownloader.download(
                                    url = module.zipUrl,
                                    fileName = module.id + ".zip",
                                    onProgress = { percent, _, _ ->
                                        if (percent >= 0) progress = percent
                                    }
                                )
                                if (result.success && result.file != null) {
                                    val dlFile = result.file
                                    // Install gate (1.0.17): the verdict is
                                    // computed from the bytes just
                                    // downloaded — the exact file about to
                                    // be installed — never from the row's
                                    // earlier display state. A catalog
                                    // module installs only when its
                                    // signature verifies over those bytes.
                                    val gate = withContext(Dispatchers.IO) {
                                        val bytes = try {
                                            dlFile.readBytes()
                                        } catch (e: Exception) {
                                            null
                                        }
                                        val state = if (bytes != null) {
                                            ModuleSigning.stateFor(module.signature, bytes)
                                        } else {
                                            ModuleSigning.State.SIGNED_UNVERIFIED
                                        }
                                        ModuleInstallGate.decide(
                                            ModuleInstallGate.Source.CATALOG,
                                            state,
                                            revoked = rev != null
                                        )
                                    }
                                    if (gate is ModuleInstallGate.Decision.Block) {
                                        installDone(gate.reason, false)
                                    } else if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                                        status = tr(R.string.ms_installing_via_the_module_engine, module.name)
                                        val installRes = ModuleEngine.installZip(context, result.file)
                                        val ok = installRes == module.id
                                        installDone(if (ok) tr(R.string.ms_installed_reboot_to_activate, module.name) else installRes, ok)
                                    } else {
                                        status = tr(R.string.ms_installing_via_the_magisk_module_engine, module.name)
                                        val installRes = MagiskModuleEngine.installZip(context, result.file)
                                        val ok = !installRes.startsWith("Error")
                                        installDone(if (ok) tr(R.string.ms_installed_reboot_to_activate, module.name) else installRes, ok)
                                    }
                                } else {
                                    installDone(tr(R.string.ms_download_failed, result.error ?: tr(R.string.ms_unknown_error)), false)
                                }
                                installingId = null
                            }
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
            Text(stringResource(R.string.install_from_storage), color = Color(0xFFF97316), fontSize = 13.sp)
        }

        status?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF97316), fontSize = 13.sp)
        }
    }

    codeSource?.let { src ->
        ModuleCodeViewerDialog(source = src, onDismiss = { codeSource = null })
    }

    // The install gate's confirmation for a local zip that is
    // unsigned or unverifiable. Shown only after the gate has
    // already let everything else through — a blocked module
    // never reaches this dialog.
    pendingLocalFile?.let { file ->
        AlertDialog(
            onDismissRequest = {
                pendingLocalFile = null
                status = tr(R.string.fp_install_cancelled)
            },
            title = { Text(ModuleInstallGate.CONFIRM_TITLE) },
            text = { Text(ModuleInstallGate.CONFIRM_BODY) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLocalFile = null
                        installLocalZip(file)
                    }
                ) {
                    Text(stringResource(R.string.install_anyway), color = Color(0xFFF97316))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingLocalFile = null
                        status = tr(R.string.fp_install_cancelled)
                    }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun ModuleStoreRow(
    module: RemoteModule,
    revocation: ModuleRevocation.Entry?,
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

    // Layout: the text stacks at FULL card width — name, version
    // line, description, revocation and signature labels — and the
    // View code / Install actions sit on their own row beneath it.
    // (The old side-by-side row squeezed the text into a skinny
    // column beside the buttons and every line wrapped after a few
    // words; the founder flagged the scrambled wording three times.)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            module.name,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            stringResource(R.string.fmt_version_by, module.version, module.author),
            color = Color.Gray,
            fontSize = 12.sp
        )
        if (module.description.isNotBlank()) {
            Text(autoTranslated(module.description), color = Color.Gray, fontSize = 12.sp)
        }
        if (revocation != null) {
            // On the verified kill-list: louder than the
            // signature line, and the reason is the
            // publisher's own words, shown verbatim.
            Text(
                stringResource(R.string.revoked_by_sovereign),
                color = Color(0xFFEF4444),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            if (revocation.reason.isNotBlank()) {
                Text(
                    revocation.reason,
                    color = Color(0xFFEF4444),
                    fontSize = 11.sp
                )
            }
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
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(
                onClick = onViewCode,
                enabled = installEnabled
            ) {
                Text(
                    if (isViewing) "..." else tr(R.string.ms_view_code),
                    color = Color(0xFFF97316),
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Button(
                onClick = onInstall,
                enabled = installEnabled && ModuleRevocation.installAllowed(revocation),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
            ) {
                Text(
                    if (revocation != null) tr(R.string.st_revoked) else if (isInstalling) "..." else tr(R.string.ff_install),
                    fontSize = 13.sp
                )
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
