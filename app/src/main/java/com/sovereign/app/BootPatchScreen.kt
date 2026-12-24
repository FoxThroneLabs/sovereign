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
    var providerScan by remember { mutableStateOf<RootProviderScanner.ScanResult?>(null) }
    var imageId by remember { mutableStateOf<BootImageIdentifier.Identity?>(null) }
    var mismatch by remember { mutableStateOf<String?>(null) }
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
            providerScan = null; imageId = null; mismatch = null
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
                val analysis: Pair<RootProviderScanner.ScanResult?, BootImageIdentifier.Identity?>? =
                    withContext(Dispatchers.IO) {
                        try {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                ?: return@withContext null
                            // Pass the bytes as both surfaces so the ramdisk (Sovereign/Magisk)
                            // and the kernel (KernelSU/APatch) are both scanned, whatever was picked.
                            val scan = try { RootProviderScanner.scan(bytes, bytes) } catch (e: Exception) { null }
                            val id = BootImageIdentifier.identify(bytes)
                            scan to id
                        } catch (e: Exception) {
                            null
                        }
                    }
                providerScan = analysis?.first
                val id = analysis?.second
                imageId = id
                mismatch = if (id != null && id.ok)
                    BootImageIdentifier.deviceMismatchWarning(id, Build.DEVICE ?: "", Build.PRODUCT ?: "")
                else null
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
                exportMsg = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(dest)?.use { out ->
                            src.inputStream().use { it.copyTo(out) }
                        }
                        "Saved. Flash ONLY init_boot with this file from a PC."
                    } catch (e: Exception) {
                        "Export failed: ${e.message}"
                    }
                }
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

        TabHeader("🛠️", "Patch Boot Image", "Build a rooted init_boot on-device")

        InfoCard(stringResource(R.string.lbl_1_select_stock_init_boot)) {
            Text(
                stringResource(R.string.pick_the_stock_init_boot_img_for_your_exact_buil) +
                    "factory image for your current build — never a random file.",
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { picker.launch("application/octet-stream") },
                enabled = !patching,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) { Text(stringResource(R.string.choose_init_boot_img), color = PATCH_ORANGE, fontWeight = FontWeight.Bold) }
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
                if (!info.isValid) StatusRow(stringResource(R.string.lbl_warning), "Not a recognized boot image", false)
            }
        }

        imageId?.let { id ->
            InfoCard(stringResource(R.string.lbl_what_this_image_is)) {
                if (!id.ok) {
                    StatusRow(stringResource(R.string.lbl_readable), "No — ${id.error}", false)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.this_file_doesn_t_parse_as_an_android_boot_image) +
                            "the raw init_boot.img (or boot.img), not a zip or a factory archive.",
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
                        BootImageIdentifier.Confidence.HIGH -> "High"
                        BootImageIdentifier.Confidence.MEDIUM -> "Medium"
                        BootImageIdentifier.Confidence.LOW -> "Low — header only"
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
                            stringResource(R.string.heads_up_this_image_is_already_rooted_by_another) +
                                "($names). Stacking Sovereign on top of another root can " +
                                "conflict or bootloop — patch a clean STOCK init_boot instead.",
                            color = PATCH_ORANGE, fontSize = 12.sp
                        )
                    }
                    scan.sovereignPresent -> {
                        StatusRow(stringResource(R.string.lbl_detected), "Sovereign (already patched)", true)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.this_image_is_already_sovereign_patched_you_norm) +
                                "clean STOCK init_boot here, not an already-patched one.",
                            color = Color(0xFFB8B6B3), fontSize = 12.sp
                        )
                    }
                    else -> StatusRow(stringResource(R.string.lbl_detected), "Stock / no known root", true)
                }
            }
        }

        InfoCard(stringResource(R.string.lbl_2_choose_root_engine)) {
            Text(
                stringResource(R.string.magisk_is_the_proven_recommended_engine_sovereig) +
                    "init_boot with Magisk's own tool on-device, so the result is " +
                    "identical to Magisk — no separate Magisk app needed. The Sovereign " +
                    "engine is our own in-house patcher (experimental).",
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            EngineOption(
                "Magisk  ·  recommended",
                "Magisk v${MagiskPatcher.MAGISK_VERSION}, bundled · battle-tested",
                useMagiskEngine && !useKernelMethod, !patching
            ) { useMagiskEngine = true; useKernelMethod = false }
            Spacer(Modifier.height(8.dp))
            EngineOption(
                "Sovereign  ·  experimental",
                "Our own in-house patcher",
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
                    stringResource(R.string.based_on_magisk_gpl_3_0_by_topjohnwu_modified_by) +
                        "See NOTICE.txt + sovereign-fork.patch bundled in the app.",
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
                    "This file isn't a valid Android boot image. Pick the raw init_boot.img (or boot.img) for your build."
                mismatch != null ->
                    "This image is built for a DIFFERENT device than this phone. Patching and flashing it can hard-brick your phone."
                providerScan?.conflict == true ->
                    "This image is already rooted by another provider. Stacking Sovereign on top can conflict or bootloop — start from a clean stock image."
                // The kernel method patches the kernel, so the file must contain one:
                // an init_boot.img has none (kernel_size 0) and can't be kernel-patched.
                useKernelMethod && bootInfo?.isValid == true && bootInfo?.kernelSize == 0 ->
                    context.getString(R.string.kernel_method_needs_boot)
                else -> null
            }
            val blocked = blockReason != null
            val canPatch = selectedUri != null && bootInfo?.isValid == true && !patching && !blocked

            Text(
                if (useKernelMethod)
                    context.getString(R.string.kernel_method_patch_explain)
                else if (useMagiskEngine)
                    "Runs Magisk's own engine on-device to patch the ramdisk. Produces a " +
                        "new file only — nothing is flashed. The output is identical to a " +
                        "Magisk patch of the same image."
                else
                    "Injects Sovereign's payload into the ramdisk (stock /init is kept as " +
                        "/init.real). Produces a new file only — nothing is flashed.",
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
            ) { Text(if (patching) "Patching…" else "Patch image", fontWeight = FontWeight.Bold) }

            if (blocked && blockReason != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.fmt_block_reason_pick_correct, blockReason),
                    color = Color(0xFFFF8A80), fontSize = 12.sp
                )
            }

            if (pendingPatch) {
                ConfirmActionDialog(
                    title = "Patch boot image?",
                    message = "This builds a rooted boot image on-device — it doesn't flash anything. " +
                        "You flash it yourself from a PC, and flashing the wrong file (or one for a different phone or build) can brick your device. Continue?",
                    confirmText = "Patch",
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
                    StatusRow(stringResource(R.string.lbl_export), exportMsg!!, exportMsg!!.startsWith("Saved"))
                }
                Spacer(Modifier.height(10.dp))
                if (useKernelMethod) Text(
                    stringResource(R.string.kernel_method_flash_steps),
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                ) else Text(
                    stringResource(R.string.flash_from_a_pc_with_the_bootloader_unlocked) +
                        "  fastboot flash init_boot sovereign_patched_init_boot.img\n\n" +
                        "Flash init_boot ONLY. Never flash vbmeta, and never disable " +
                        "verification — on a Pixel that can lock you out of your data. " +
                        "Keep your stock init_boot: it's your one-command way back.",
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                )
            }
        }
    }
}

/** Runs the real patch off the main thread. Returns (success, log, outputFile?). */
private fun runPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_init_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, "Could not read the selected file.", null)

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
        Triple(false, "Patch error: ${e.message}", null)
    }
}

/** Runs the bundled KernelPatch engine on a boot.img. Returns (success, log, outputFile?). */
private fun runKernelPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, "Could not read the selected file.", null)

        val r = ApatchPatcher.patch(context, stock)
        stock.delete()
        Triple(r.success, r.log, r.outputFile)
    } catch (e: Throwable) {
        Triple(false, "Kernel patch error: ${e.message}", null)
    }
}

/** Runs the bundled Magisk engine off the main thread. Returns (success, log, outputFile?). */
private fun runMagiskPatch(context: android.content.Context, uri: Uri): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_init_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, "Could not read the selected file.", null)

        val r = MagiskPatcher.patch(context, stock)
        stock.delete()
        Triple(r.success, r.log, r.outputFile)
    } catch (e: Throwable) {
        Triple(false, "Magisk patch error: ${e.message}", null)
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
