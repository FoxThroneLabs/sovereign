package com.sovereign.app

// ─────────────────────────────────────────────────────────────────────────────
// Patch Boot Image — the on-phone, no-root-needed patcher.
//
// Two METHODS (the user picks up front):
//
//   • Boot image (ramdisk)  — RECOMMENDED, widest compatibility.
//       Patches the ramdisk inside init_boot.img. A userspace daemon (Magisk's,
//       or Sovereign's own) runs from it. This is the proven path (CF 7/7).
//
//   • Kernel patch (APatch) — ADVANCED.
//       Patches the KERNEL inside boot.img with the KernelPatch engine, giving
//       kernel-level root + KPM support. Needs a SuperKey and a kernel version
//       KernelPatch supports.
//
// Flow (no root required to patch; root arrives AFTER you flash):
//   1. Pick the STOCK image for your exact build (init_boot for ramdisk; boot
//      for kernel patch).
//   2. Sovereign injects the payload on-device, fully offline.
//   3. Export the patched image, then flash ONLY that partition from a PC.
//
// Safety: this NEVER flashes anything itself. It only produces a file. Flash the
// matching partition manually — never vbmeta, never with verification disabled.
// ─────────────────────────────────────────────────────────────────────────────

import android.net.Uri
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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val SOVEREIGN_INIT_ASSET = "sovereign_init.arm64"
private val PATCH_ORANGE = Color(0xFFF97316)

/** Which root-install method the user is patching for. */
private enum class PatchMethod { RAMDISK, KERNEL }

@Composable
fun BootPatchScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var method by remember { mutableStateOf(PatchMethod.RAMDISK) }
    val kernelEngineAvailable = remember { ApatchPatcher.isEngineAvailable(context) }

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var bootInfo by remember { mutableStateOf<BootImageParser.BootImageInfo?>(null) }
    var patching by remember { mutableStateOf(false) }
    var resultOk by remember { mutableStateOf<Boolean?>(null) }
    var resultLog by remember { mutableStateOf("") }
    var patchedFile by remember { mutableStateOf<File?>(null) }
    var exportMsg by remember { mutableStateOf<String?>(null) }
    var providerScan by remember { mutableStateOf<RootProviderScanner.ScanResult?>(null) }
    var useMagiskEngine by remember { mutableStateOf(true) }
    var superKey by remember { mutableStateOf("") }

    fun resetSelection() {
        selectedUri = null; selectedName = null; bootInfo = null
        resultOk = null; resultLog = ""; patchedFile = null; exportMsg = null; providerScan = null
    }

    // Pick the stock image.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedUri = uri
            selectedName = uri.lastPathSegment
            resultOk = null; resultLog = ""; patchedFile = null; exportMsg = null; providerScan = null
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val head = ByteArray(4096)
                    val n = input.read(head)
                    bootInfo = if (n > 0) BootImageParser.parse(head) else null
                }
            } catch (e: Exception) {
                bootInfo = null
            }
            // Identify which root provider (if any) already patched this image.
            // Informational only — this never blocks patching.
            scope.launch {
                providerScan = withContext(Dispatchers.IO) {
                    try {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        if (bytes != null) RootProviderScanner.scan(bytes, bytes) else null
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }
    }

    // Export the patched image wherever the user wants (Downloads, etc.).
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { dest ->
        val src = patchedFile
        if (dest != null && src != null) {
            val partition = if (method == PatchMethod.KERNEL) "boot" else "init_boot"
            scope.launch {
                exportMsg = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(dest)?.use { out ->
                            src.inputStream().use { it.copyTo(out) }
                        }
                        "Saved. Flash ONLY $partition with this file from a PC."
                    } catch (e: Exception) {
                        "Export failed: ${e.message}"
                    }
                }
            }
        }
    }

    val isKernel = method == PatchMethod.KERNEL
    val partitionName = if (isKernel) "boot" else "init_boot"
    val fileLabel = if (isKernel) "boot.img" else "init_boot.img"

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
            Text("← Back", color = PATCH_ORANGE, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }

        TabHeader("🛠️", "Patch Boot Image", "Build a rooted image on-device")

        // ── Step 1 · Method ─────────────────────────────────────────────────
        InfoCard("1 · Choose method") {
            Text(
                "Pick how root is installed. If you're not sure, use the ramdisk " +
                    "method — it's the proven, widest-compatibility path.",
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            MethodOption(
                "Boot image (ramdisk)  ·  recommended",
                "Patches init_boot · Magisk/Sovereign engine · widest support",
                selected = method == PatchMethod.RAMDISK,
                enabled = !patching,
                locked = false
            ) {
                if (method != PatchMethod.RAMDISK) { method = PatchMethod.RAMDISK; resetSelection() }
            }
            Spacer(Modifier.height(8.dp))
            MethodOption(
                "Kernel patch (APatch)  ·  advanced",
                if (kernelEngineAvailable)
                    "Patches boot.img kernel · KernelPatch $APATCH_VER · needs a SuperKey"
                else
                    "KernelPatch engine not bundled in this build yet",
                selected = method == PatchMethod.KERNEL,
                enabled = !patching && kernelEngineAvailable,
                locked = !kernelEngineAvailable
            ) {
                if (method != PatchMethod.KERNEL) { method = PatchMethod.KERNEL; resetSelection() }
            }
            if (isKernel) {
                Spacer(Modifier.height(10.dp))
                val kv = deviceKernelVersion()
                val supported = kv == null || (kv in ApatchPatcher.MIN_KERNEL_MAJOR_MINOR..ApatchPatcher.MAX_KERNEL_MAJOR_MINOR)
                StatusRow("Device kernel", kv?.toString() ?: "unknown", supported)
                if (!supported) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "This device's kernel ($kv) is outside the range KernelPatch is " +
                            "known to patch (${ApatchPatcher.MIN_KERNEL_MAJOR_MINOR}–" +
                            "${ApatchPatcher.MAX_KERNEL_MAJOR_MINOR}). Patching may fail or " +
                            "bootloop — the ramdisk method is safer here.",
                        color = PATCH_ORANGE, fontSize = 12.sp
                    )
                }
            }
        }

        // ── Step 2 · Select image ───────────────────────────────────────────
        InfoCard("2 · Select stock $fileLabel") {
            Text(
                "Pick the STOCK $fileLabel for YOUR exact build. Get it from the " +
                    "factory image for your current build — never a random file." +
                    if (isKernel) "\n\nKernel patching uses boot.img (it holds the kernel), " +
                        "NOT init_boot." else "",
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { picker.launch("application/octet-stream") },
                enabled = !patching,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) { Text("Choose $fileLabel", color = PATCH_ORANGE, fontWeight = FontWeight.Bold) }
            if (selectedName != null) {
                Spacer(Modifier.height(8.dp))
                StatusRow("Selected", selectedName!!, true)
            }
        }

        if (bootInfo != null) {
            InfoCard("Image info") {
                val info = bootInfo!!
                StatusRow("Magic", info.magic, info.isValid)
                StatusRow("Kernel size", "${info.kernelSize} bytes", true)
                StatusRow("Ramdisk size", "${info.ramdiskSize} bytes", info.ramdiskSize > 0)
                if (info.osVersion.isNotBlank()) StatusRow("Android version", info.osVersion, true)
                if (!info.isValid) StatusRow("Warning", "Not a recognized boot image", false)
                if (isKernel && info.kernelSize <= 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "No kernel in this image. Kernel patching needs boot.img — this " +
                            "looks like init_boot. Switch method or pick boot.img.",
                        color = PATCH_ORANGE, fontSize = 12.sp
                    )
                }
            }
        }

        providerScan?.let { scan ->
            InfoCard("Root provider check") {
                when {
                    scan.conflict -> {
                        val names = scan.foreignRoots.joinToString(", ") { it.provider.name }
                        StatusRow("Detected", names, false)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Heads-up: this image is already rooted by another provider " +
                                "($names). Stacking roots can conflict or bootloop — patch a " +
                                "clean STOCK $fileLabel instead.",
                            color = PATCH_ORANGE, fontSize = 12.sp
                        )
                    }
                    scan.sovereignPresent -> {
                        StatusRow("Detected", "Sovereign (already patched)", true)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "This image is already Sovereign-patched. You normally want a " +
                                "clean STOCK $fileLabel here, not an already-patched one.",
                            color = Color(0xFFB8B6B3), fontSize = 12.sp
                        )
                    }
                    else -> StatusRow("Detected", "Stock / no known root", true)
                }
            }
        }

        // ── Step 3 · Engine / SuperKey ──────────────────────────────────────
        if (!isKernel) {
            InfoCard("3 · Choose root engine") {
                Text(
                    "Magisk is the proven, recommended engine: Sovereign patches your " +
                        "init_boot with Magisk's own tool on-device, so the result is " +
                        "identical to Magisk — no separate Magisk app needed. The Sovereign " +
                        "engine is our own in-house patcher (experimental).",
                    color = Color(0xFFB8B6B3), fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                EngineOption(
                    "Magisk  ·  recommended",
                    "Magisk v${MagiskPatcher.MAGISK_VERSION}, bundled · battle-tested",
                    useMagiskEngine, !patching
                ) { useMagiskEngine = true }
                Spacer(Modifier.height(8.dp))
                EngineOption(
                    "Sovereign  ·  experimental",
                    "Our own in-house patcher",
                    !useMagiskEngine, !patching
                ) { useMagiskEngine = false }
                if (useMagiskEngine) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Based on Magisk (GPL-3.0) by topjohnwu, modified by Sovereign. " +
                            "See NOTICE.txt + sovereign-fork.patch bundled in the app.",
                        color = Color(0xFF6E6E6E), fontSize = 11.sp
                    )
                }
            }
        } else {
            InfoCard("3 · Set a SuperKey") {
                Text(
                    "KernelPatch needs a SuperKey — this is your root password for the " +
                        "kernel-patch method. Pick something you'll remember (8+ chars). " +
                        "It's used only to patch this image and is never saved or logged.",
                    color = Color(0xFFB8B6B3), fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = superKey,
                    onValueChange = { superKey = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !patching,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("SuperKey", color = Color(0xFF9A9A9A)) }
                )
                if (superKey.isNotEmpty() && superKey.length < 8) {
                    Spacer(Modifier.height(6.dp))
                    Text("At least 8 characters.", color = PATCH_ORANGE, fontSize = 12.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "KernelPatch & APatch are GPL-3.0 by bmax121. Sovereign bundles the " +
                        "upstream release unmodified. See assets/apatch/NOTICE.txt.",
                    color = Color(0xFF6E6E6E), fontSize = 11.sp
                )
            }
        }

        // ── Step 4 · Patch ──────────────────────────────────────────────────
        InfoCard("4 · Patch") {
            val canPatch = selectedUri != null && bootInfo?.isValid == true && !patching &&
                (!isKernel || superKey.length >= 8)
            Text(
                when {
                    isKernel ->
                        "Runs KernelPatch on-device: unpacks boot.img, patches the kernel " +
                            "with your SuperKey, and repacks. Produces a new file only — " +
                            "nothing is flashed."
                    useMagiskEngine ->
                        "Runs Magisk's own engine on-device to patch the ramdisk. Produces a " +
                            "new file only — nothing is flashed."
                    else ->
                        "Injects Sovereign's payload into the ramdisk (stock /init is kept as " +
                            "/init.real). Produces a new file only — nothing is flashed."
                },
                color = Color(0xFFB8B6B3), fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    val uri = selectedUri ?: return@Button
                    patching = true; resultOk = null; resultLog = ""; patchedFile = null; exportMsg = null
                    val m = method; val magisk = useMagiskEngine; val skey = superKey
                    scope.launch {
                        val (ok, log, out) = withContext(Dispatchers.IO) {
                            when {
                                m == PatchMethod.KERNEL -> runApatchPatch(context, uri, skey)
                                magisk -> runMagiskPatch(context, uri)
                                else -> runPatch(context, uri)
                            }
                        }
                        resultOk = ok; resultLog = log; patchedFile = out; patching = false
                    }
                },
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

            if (resultOk != null) {
                Spacer(Modifier.height(8.dp))
                StatusRow("Result", if (resultOk == true) "Patched & verified" else "Failed", resultOk == true)
            }
            if (resultLog.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(resultLog, color = Color(0xFF9A9A9A), fontSize = 11.sp)
            }
        }

        if (resultOk == true && patchedFile != null) {
            InfoCard("5 · Export & flash") {
                Button(
                    onClick = {
                        exporter.launch(
                            when {
                                isKernel -> "apatch_patched_boot.img"
                                useMagiskEngine -> "magisk_patched_init_boot.img"
                                else -> "sovereign_patched_init_boot.img"
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("Save patched image", color = PATCH_ORANGE, fontWeight = FontWeight.Bold) }
                if (exportMsg != null) {
                    Spacer(Modifier.height(8.dp))
                    StatusRow("Export", exportMsg!!, exportMsg!!.startsWith("Saved"))
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Flash from a PC with the bootloader unlocked:\n" +
                        "  fastboot flash $partitionName ${if (isKernel) "apatch_patched_boot.img" else "sovereign_patched_init_boot.img"}\n\n" +
                        "Flash $partitionName ONLY. Never flash vbmeta, and never disable " +
                        "verification — on a Pixel that can lock you out of your data. " +
                        "Keep your stock $fileLabel: it's your one-command way back.",
                    color = Color(0xFFB8B6B3), fontSize = 12.sp
                )
            }
        }
    }
}

private val APATCH_VER = ApatchPatcher.APATCH_VERSION

/** Best-effort read of the running kernel's major.minor (e.g. 5.10). Null if unknown. */
private fun deviceKernelVersion(): Double? = try {
    val v = System.getProperty("os.version") ?: ""
    val m = Regex("""(\d+)\.(\d+)""").find(v)
    m?.let { "${it.groupValues[1]}.${it.groupValues[2]}".toDoubleOrNull() }
} catch (_: Exception) { null }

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

/** Runs the bundled KernelPatch (APatch) engine off the main thread. */
private fun runApatchPatch(context: android.content.Context, uri: Uri, superKey: String): Triple<Boolean, String, File?> {
    return try {
        val stock = File(context.cacheDir, "stock_boot.img")
        context.contentResolver.openInputStream(uri)?.use { input ->
            stock.outputStream().use { input.copyTo(it) }
        } ?: return Triple(false, "Could not read the selected file.", null)

        val r = ApatchPatcher.patch(context, stock, superKey)
        stock.delete()
        Triple(r.success, r.log, r.outputFile)
    } catch (e: Throwable) {
        Triple(false, "KernelPatch error: ${e.message}", null)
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

/** One selectable method row for the Patch screen. Shows a lock when disabled. */
@Composable
private fun MethodOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    locked: Boolean,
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
            when {
                locked -> "🔒"
                selected -> "●"
                else -> "○"
            },
            color = if (selected) PATCH_ORANGE else Color.Gray,
            fontSize = 16.sp
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                title,
                color = if (enabled || selected) Color.White else Color(0xFF6E6E6E),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Text(subtitle, color = Color(0xFF9A9A9A), fontSize = 11.sp)
        }
    }
}
