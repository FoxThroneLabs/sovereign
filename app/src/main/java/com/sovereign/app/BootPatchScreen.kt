package com.sovereign.app

import androidx.compose.ui.res.stringResource
// ─────────────────────────────────────────────────────────────────────────────
// Patch Boot Image — the on-phone, Magisk-style init_boot patcher.
//
// Flow (no root required to patch; root arrives AFTER you flash):
//   1. Pick the STOCK init_boot.img for your exact build.
//   2. Sovereign injects its payload with BootImagePatcher.patchForRoot(), using
//      the bundled sovereign_init asset — all offline, on the phone.
//   3. Export the patched image, then flash ONLY init_boot from a PC (fastboot).
//
// Safety: this NEVER flashes anything itself. It only produces a file. The user
// flashes init_boot manually — never vbmeta, never with verification disabled.
// The patched image drops the AVB trailer (payload-only, orange-state) exactly
// like the images Sovereign builds server-side; flashing init_boot only on an
// unlocked bootloader is the proven-safe path (CF-proven 7/7, 2026-12-10).
// ─────────────────────────────────────────────────────────────────────────────

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val SOVEREIGN_INIT_ASSET = "sovereign_init.arm64"
private val PATCH_ORANGE = Color(0xFFF97316)

@Composable
fun BootPatchScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var bootInfo by remember { mutableStateOf<BootImageParser.BootImageInfo?>(null) }
    var patching by remember { mutableStateOf(false) }
    var resultOk by remember { mutableStateOf<Boolean?>(null) }
    var resultLog by remember { mutableStateOf("") }
    var patchedFile by remember { mutableStateOf<File?>(null) }
    var exportMsg by remember { mutableStateOf<String?>(null) }
    // Success flag for the export row colour (the message itself is translated).
    var exportOk by remember { mutableStateOf(false) }
    var providerScan by remember { mutableStateOf<RootProviderScanner.ScanResult?>(null) }
    var imageId by remember { mutableStateOf<BootImageIdentifier.Identity?>(null) }
    var mismatch by remember { mutableStateOf<String?>(null) }
    // Same phone (or can't tell) but another build: refused, same as another phone.
    var buildDiff by remember { mutableStateOf<String?>(null) }
    // The image check runs in the background; Patch waits for it.
    var analyzing by remember { mutableStateOf(false) }
    // The check finished but can't tie the image to a phone (or couldn't read it): refused.
    var unidentified by remember { mutableStateOf(false) }
    // Where a hash match proved an unnamed image is this phone's own (rooted phones), or null.
    var hashMatch by remember { mutableStateOf<String?>(null) }
    var useMagiskEngine by remember { mutableStateOf(true) }
    // Kernel patch (KernelPatch/APatch): patches boot.img, not init_boot.
    var useKernelMethod by remember { mutableStateOf(false) }
    val kernelEngine = remember { ApatchPatcher.isEngineAvailable(context) }

    // Pick the stock init_boot.img.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedUri = uri
            selectedName = uri.lastPathSegment
            resultOk = null; resultLog = ""; patchedFile = null; exportMsg = null
            providerScan = null; imageId = null; mismatch = null; buildDiff = null; unidentified = false; hashMatch = null
            analyzing = true
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val head = ByteArray(4096)
                    val n = input.read(head)
                    bootInfo = if (n > 0) BootImageParser.parse(head) else null
                }
            } catch (e: Exception) {
                bootInfo = null
            }
            // Read the image once and both (a) identify what it is — device, ROM,
            // Android version, a device-MISMATCH safety check — and (b) scan for a
            // root provider that already patched it. Informational only; never blocks.
            scope.launch {
                val runningKernel = "Linux version " + (System.getProperty("os.version") ?: "")
                val analysis: Triple<RootProviderScanner.ScanResult?, BootImageIdentifier.Identity?, String?>? =
                    withContext(Dispatchers.IO) {
                        try {
                            // One exact-size read: readBytes() grows a buffer and copies it,
                            // needing ~2x the file, which a 64 MB boot.img can't afford.
                            val bytes = readWholeImage(context, uri) ?: return@withContext null
                            // Pass the bytes as both surfaces so the ramdisk (Sovereign/Magisk)
                            // and the kernel (KernelSU/APatch) are both scanned, whatever was picked.
                            val scan = try { RootProviderScanner.scan(bytes, bytes) } catch (e: Exception) { null }
                            val id = BootImageIdentifier.identify(bytes)
                            // No phone name to go by: try to prove it by hash against this
                            // phone's own images (root only).
                            val match = if (id.ok && !BootImageIdentifier.identifiesPhone(id, runningKernel))
                                try { GenuineImageCheck.matchesThisPhone(context, bytes) } catch (e: Throwable) { null }
                            else null
                            Triple(scan, id, match)
                        } catch (e: Throwable) {
                            // Informational only: out of memory or a bad read skips the check.
                            null
                        }
                    }
                providerScan = analysis?.first
                val id = analysis?.second
                imageId = id
                mismatch = if (id != null && id.ok)
                    BootImageIdentifier.deviceMismatchWarning(id, Build.DEVICE ?: "", Build.PRODUCT ?: "")
                else null
                buildDiff = if (id != null && id.ok && mismatch == null)
                    BootImageIdentifier.buildDifference(
                        id, Build.VERSION.RELEASE ?: "", Build.VERSION.SECURITY_PATCH ?: "",
                        "Linux version " + (System.getProperty("os.version") ?: "")
                    )
                else null
                hashMatch = analysis?.third
                unidentified = id == null ||
                    (id.ok && !BootImageIdentifier.identifiesPhone(id, runningKernel) && hashMatch == null)
                analyzing = false
            }
        }
    }

    // Export the patched image wherever the user wants (Downloads, etc.).
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { dest ->
        val src = patchedFile
        if (dest != null && src != null) {
            scope.launch {
                val (ok, msg) = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(dest)?.use { out ->
                            src.inputStream().use { it.copyTo(out) }
                        }
                        true to tr(R.string.bp_saved_flash_only_init_boot)
                    } catch (e: Exception) {
                        false to tr(R.string.fmt_export_failed, e.message)
                    }
                }
                exportOk = ok; exportMsg = msg
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onBack() }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.back), color = PATCH_ORANGE, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }

        TabHeader("🛠️", tr(R.string.lbl_patch_boot_image), tr(R.string.bp_build_a_rooted_init_boot_on))

        InfoCard(stringResource(if (useKernelMethod) R.string.lbl_1_select_stock_boot else R.string.lbl_1_select_stock_init_boot)) {
            Text(
                if (useKernelMethod) tr(R.string.bp_pick_the_stock_boot_img) else tr(R.string.bp_pick_the_stock_init_boot_img),
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { picker.launch("application/octet-stream") },
                enabled = !patching,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(if (useKernelMethod) R.string.choose_boot_img else R.string.choose_init_boot_img), color = PATCH_ORANGE, fontWeight = FontWeight.Bold) }
            if (selectedName != null) {
                Spacer(Modifier.height(8.dp))
                StatusRow(stringResource(R.string.lbl_selected), selectedName!!, true)
            }
        }

        if (bootInfo != null) {
            InfoCard(stringResource(R.string.lbl_image_info)) {
                val info = bootInfo!!
                StatusRow(stringResource(R.string.lbl_magic), info.magic, info.isValid)
                StatusRow(stringResource(R.string.lbl_kernel_size), "${info.kernelSize} bytes", true)
                StatusRow(stringResource(R.string.lbl_ramdisk_size), "${info.ramdiskSize} bytes", info.ramdiskSize > 0)
                if (info.osVersion.isNotBlank()) StatusRow(stringResource(R.string.lbl_android_version), info.osVersion, true)
                if (!info.isValid) StatusRow(stringResource(R.string.lbl_warning), tr(R.string.bp_not_a_recognized_boot_image), false)
            }
        }

        imageId?.let { id ->
            InfoCard(stringResource(R.string.lbl_what_this_image_is)) {
                if (!id.ok) {
                    StatusRow(stringResource(R.string.lbl_readable), tr(R.string.bp_no, id.error), false)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr(R.string.bp_this_file_doesn_t_parse_as),
                        color = Color(0xFFB8B6B3), fontSize = 12.sp
                    )
                } else {
                    StatusRow(stringResource(R.string.lbl_type), id.imageType, true)
                    if (id.androidVersion.isNotBlank()) StatusRow(stringResource(R.string.lbl_android), id.androidVersion, true)
                    if (id.securityPatch.isNotBlank()) StatusRow(stringResource(R.string.lbl_security_patch), id.securityPatch, true)
                    if (id.device.isNotBlank()) StatusRow(stringResource(R.string.lbl_device), id.device, true)
                    if (id.model.isNotBlank()) StatusRow(stringResource(R.string.lbl_model), id.model, true)
                    val rom = if (id.romVersion.isNotBlank()) "${id.romName} ${id.romVersion}" else id.romName
                    StatusRow(stringResource(R.string.lbl_rom), rom, id.romName != "Unknown")
                    val conf = when (id.confidence) {
                        BootImageIdentifier.Confidence.HIGH -> tr(R.string.bp_high)
                        BootImageIdentifier.Confidence.MEDIUM -> tr(R.string.bp_medium)
                        BootImageIdentifier.Confidence.LOW -> tr(R.string.bp_low_header_only)
                    }
                    StatusRow(stringResource(R.string.lbl_confidence), conf, id.confidence != BootImageIdentifier.Confidence.LOW)

                    // The safety net: flag an image that belongs to a DIFFERENT phone.
                    val warn = mismatch
                    if (warn != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF3A1A1A), RoundedCornerShape(8.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                stringResource(R.string.fmt_wrong_device_image, warn),
                                color = Color(0xFFFF6B6B), fontSize = 12.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    } else if (id.device.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.fmt_image_matches_phone, Build.DEVICE ?: ""),
                            color = Color(0xFF34D399), fontSize = 12.sp, fontWeight = FontWeight.Bold
                        )
                    }

                    if (id.notes.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        id.notes.forEach { n ->
                            Text("• $n", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        providerScan?.let { scan ->
            InfoCard(stringResource(R.string.lbl_root_provider_check)) {
                when {
                    scan.conflict -> {
                        val names = scan.foreignRoots.joinToString(", ") { it.provider.name }
                        StatusRow(stringResource(R.string.lbl_detected), names, false)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            tr(R.string.bp_heads_up_this_image_is_already, names),
                            color = PATCH_ORANGE, fontSize = 12.sp
                        )
                    }
                    scan.sovereignPresent -> {
                        StatusRow(stringResource(R.string.lbl_detected), tr(R.string.bp_sovereign_already_patched), true)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            tr(R.string.bp_this_image_is_already_sovereign_patched),
                            color = Color(0xFFB8B6B3), fontSize = 12.sp
                        )
                    }
                    else -> StatusRow(stringResource(R.string.lbl_detected), tr(R.string.bp_stock_no_known_root), true)
                }
            }
        }

        InfoCard(stringResource(R.string.lbl_2_choose_root_engine)) {
            Text(
                tr(R.string.bp_magisk_is_the_proven_recommended_engine),
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            EngineOption(
                tr(R.string.bp_magisk_recommended),
                tr(R.string.bp_magisk_v_bundled_battle_tested, MagiskPatcher.MAGISK_VERSION),
                useMagiskEngine && !useKernelMethod, !patching
            ) { useMagiskEngine = true; useKernelMethod = false }
            Spacer(Modifier.height(8.dp))
            EngineOption(
                tr(R.string.bp_sovereign_experimental),
                tr(R.string.bp_our_own_in_house_patcher),
                !useMagiskEngine && !useKernelMethod, !patching
            ) { useMagiskEngine = false; useKernelMethod = false }
            if (kernelEngine) {
                Spacer(Modifier.height(8.dp))
                EngineOption(
                    stringResource(R.string.kernel_method_title),
                    stringResource(R.string.kernel_method_subtitle, ApatchPatcher.APATCH_VERSION),
                    useKernelMethod, !patching
                ) { useKernelMethod = true; useMagiskEngine = false }
            }
            if (useKernelMethod) {
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.kernel_method_explain),
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                )
            }
            if (useMagiskEngine && !useKernelMethod) {
                Spacer(Modifier.height(10.dp))
                Text(
                    tr(R.string.bp_based_on_magisk_gpl_3_0),
                    color = Color(0xFF6E6E6E), fontSize = 11.sp
                )
            }
        }

        InfoCard(stringResource(R.string.lbl_3_patch)) {
            // Refuse to patch an image we can PROVE is wrong — no patched file means
            // nothing to flash, which is the only point where the app can stop a bad
            // flash. Only a certain-wrong image blocks; when detection can't tell
            // (e.g. a Pixel init_boot with no build.prop) it does NOT block, so the
            // normal flow still works. A conscious override stays available.
            val blockReason: String? = when {
                imageId?.ok == false ->
                    tr(R.string.bp_this_file_isn_t_a_valid)
                mismatch != null ->
                    tr(R.string.bp_this_image_is_built_for_a)
                buildDiff != null ->
                    tr(R.string.bp_build_differs, buildDiff!!)
                unidentified ->
                    tr(R.string.bp_cant_identify)
                providerScan?.conflict == true ->
                    tr(R.string.bp_this_image_is_already_rooted_by)
                // The kernel method patches the kernel, so the file must contain one:
                // an init_boot.img has none (kernel_size 0) and can't be kernel-patched.
                useKernelMethod && bootInfo?.isValid == true && bootInfo?.kernelSize == 0 ->
                    context.getString(R.string.kernel_method_needs_boot)
                else -> null
            }
            val blocked = blockReason != null
            val canPatch = selectedUri != null && bootInfo?.isValid == true && !patching && !blocked && !analyzing

            Text(
                if (useKernelMethod)
                    context.getString(R.string.kernel_method_patch_explain)
                else if (useMagiskEngine)
                    tr(R.string.bp_runs_magisk_s_own_engine_on)
                else
                    tr(R.string.bp_injects_sovereign_s_payload_into_the),
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )

            // Hard stop: a proven-wrong image cannot be patched at all. There is no
            // override — most phones aren't A/B-reversible, so one wrong flash can
            // hard-brick. The button simply greys out and the reason is shown below.
            Spacer(Modifier.height(10.dp))
            var pendingPatch by remember { mutableStateOf(false) }
            Button(
                onClick = { pendingPatch = true },
                enabled = canPatch,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PATCH_ORANGE,
                    disabledContainerColor = Color(0xFF2A2A35),
                    contentColor = Color.White,
                    disabledContentColor = Color.Gray
                ),
                shape = RoundedCornerShape(8.dp)
            ) { Text(if (patching) tr(R.string.bp_patching) else tr(R.string.bp_patch_image), fontWeight = FontWeight.Bold) }

            if (analyzing) {
                Spacer(Modifier.height(8.dp))
                Text(tr(R.string.bp_checking_image), color = Color.Gray, fontSize = 12.sp)
            }
            if (!analyzing && !blocked && hashMatch != null) {
                Spacer(Modifier.height(8.dp))
                Text(tr(R.string.bp_hash_match), color = Color(0xFF66BB6A), fontSize = 12.sp)
            }

            if (blocked && blockReason != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.fmt_block_reason_pick_correct, blockReason),
                    color = Color(0xFFFF8A80), fontSize = 12.sp
                )
            }

            if (pendingPatch) {
                ConfirmActionDialog(
                    title = tr(R.string.bp_patch_boot_image),
                    message = tr(R.string.bp_this_builds_a_rooted_boot_image),
                    confirmText = tr(R.string.slot_patch_confirm_ok),
                    onConfirm = {
                        pendingPatch = false
                        val uri = selectedUri ?: return@ConfirmActionDialog
                        patching = true; resultOk = null; resultLog = ""; patchedFile = null; exportMsg = null
                        val magisk = useMagiskEngine
                        val kernel = useKernelMethod
                        scope.launch {
                            val (ok, log, out) = withContext(Dispatchers.IO) {
                                if (kernel) runKernelPatch(context, uri)
                                else if (magisk) runMagiskPatch(context, uri) else runPatch(context, uri)
                            }
                            resultOk = ok; resultLog = log; patchedFile = out; patching = false
                        }
                    },
                    onDismiss = { pendingPatch = false },
                )
            }

            if (resultOk != null) {
                Spacer(Modifier.height(8.dp))
                StatusRow(stringResource(R.string.lbl_result), if (resultOk == true) "Patched & verified" else "Failed", resultOk == true)
            }
            if (resultLog.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(resultLog, color = Color(0xFF9A9A9A), fontSize = 11.sp)
            }
        }

        if (resultOk == true && patchedFile != null) {
            InfoCard(stringResource(R.string.lbl_4_export_flash)) {
                Button(
                    onClick = {
                        exporter.launch(
                            if (useKernelMethod) "kernel_patched_boot.img"
                            else if (useMagiskEngine) "magisk_patched_init_boot.img"
                            else "sovereign_patched_init_boot.img"
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(stringResource(R.string.save_patched_image), color = PATCH_ORANGE, fontWeight = FontWeight.Bold) }
                if (exportMsg != null) {
                    Spacer(Modifier.height(8.dp))
                    StatusRow(stringResource(R.string.lbl_export), exportMsg!!, exportOk)
                }
                Spacer(Modifier.height(10.dp))
                Text(tr(R.string.bp_flash_this_phone_only), color = Color(0xFFFFB74D), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (useKernelMethod) Text(
                    stringResource(R.string.kernel_method_flash_steps),
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                ) else Text(
                    tr(R.string.bp_flash_from_a_pc_with_the),
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                )
            }
        }
    }
}

/** Read a picked image into one array of its exact size (null if the size is unknown or over 128 MB). */
private fun readWholeImage(context: android.content.Context, uri: Uri): ByteArray? {
    val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: return null
    if (size <= 0 || size > 128L * 1024 * 1024) return null
    val bytes = ByteArray(size.toInt())
    context.contentResolver.openInputStream(uri)?.use { java.io.DataInputStream(it).readFully(bytes) } ?: return null
    return bytes
}

/** Runs the real patch off the main thread. Returns (success, log, outputFile?). */
private fun runPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_init_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, tr(R.string.bp_could_not_read_the_selected_file), null)

        val initBytes = context.assets.open(SOVEREIGN_INIT_ASSET).use { it.readBytes() }
        val out = File(context.cacheDir, "sovereign_patched_init_boot.img")

        val result = BootImagePatcher.patchForRoot(
            input = stock,
            output = out,
            sovereignInit = initBytes,
            outFormat = BootImagePatcher.RamdiskFormat.LZ4_LEGACY
        )
        stock.delete()
        Triple(result.success, result.log, if (result.success) result.outputFile else null)
    } catch (e: Throwable) {
        Triple(false, tr(R.string.bp_patch_error, e.message), null)
    }
}

/** Runs the bundled KernelPatch engine on a boot.img. Returns (success, log, outputFile?). */
private fun runKernelPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, tr(R.string.bp_could_not_read_the_selected_file), null)

        val r = ApatchPatcher.patch(context, stock)
        stock.delete()
        Triple(r.success, r.log, r.outputFile)
    } catch (e: Throwable) {
        Triple(false, tr(R.string.auto_kernel_patch_error, e.message), null)
    }
}

/** Runs the bundled Magisk engine off the main thread. Returns (success, log, outputFile?). */
private fun runMagiskPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_init_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, tr(R.string.bp_could_not_read_the_selected_file), null)

        val r = MagiskPatcher.patch(context, stock)
        stock.delete()
        Triple(r.success, r.log, r.outputFile)
    } catch (e: Throwable) {
        Triple(false, tr(R.string.bp_magisk_patch_error, e.message), null)
    }
}

/** One selectable root-engine row for the Patch screen. */
@Composable
private fun EngineOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) Color(0xFF3A2A1A) else Color(0xFF2A2A35),
                RoundedCornerShape(8.dp)
            )
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (selected) "●" else "○",
            color = if (selected) PATCH_ORANGE else Color.Gray,
            fontSize = 16.sp
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(subtitle, color = Color(0xFF9A9A9A), fontSize = 11.sp)
        }
    }
}
