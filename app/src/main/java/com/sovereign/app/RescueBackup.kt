package com.sovereign.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Rescue backup (root): one zip with copies of the partitions that can't be
 * downloaded again (identity, signal and sensor calibration) and the boot parts of
 * the slot in use. It only ever reads the partitions. Putting one back is left to
 * someone who knows how: the wrong one can break a phone for good.
 */
object RescueCore {
    /** Different on every single phone. Names differ by maker; a phone has only some of them. */
    val UNIQUE = listOf(
        "persist", "persistbak", "efs", "efs_backup", "modem_userdata", "devinfo", "mfg_data", "pinfo",   // Google, Samsung
        "sec_efs", "cpefs", "param",                                                                      // Samsung
        "modemst1", "modemst2", "fsg", "fsc", "oppodycnvbk", "oppostanvbk", "op1", "op2",                 // Qualcomm phones
        "nvram", "nvdata", "nvcfg", "protect1", "protect2", "proinfo", "seccfg",                          // MediaTek phones
    )
    val BOOT = listOf("boot", "init_boot", "vendor_boot", "vendor_kernel_boot", "recovery", "dtbo", "vbmeta", "vbmeta_system", "vbmeta_vendor")

    /** No single part is this big; anything bigger is a wrong name. */
    const val MAX_PART = 512L * 1024 * 1024

    data class Part(val name: String, val path: String, val size: Long, val unique: Boolean)

    fun listCommand(): String =
        "s=$(getprop ro.boot.slot_suffix); for d in /dev/block/by-name /dev/block/bootdevice/by-name; do [ -d \$d ] && break; done; " +
            "one() { [ -e \$d/\$1 ] || return 0; p=$(readlink -f \$d/\$1); case \"\$p\" in /dev/block/*) echo \"@@P|\$1|\$p|$(blockdev --getsize64 \$p)|\$2\" ;; esac; }; " +
            "for n in ${UNIQUE.joinToString(" ")}; do one \$n 1; done; " +
            "for n in ${BOOT.joinToString(" ")}; do if [ -n \"\$s\" ]; then one \$n\$s 0; else one \$n 0; fi; done; true"

    private val NAME = Regex("^[a-z0-9_]+$")
    private val PATH = Regex("^/dev/block/[A-Za-z0-9_/.-]+$")

    fun parseList(out: String): List<Part> = out.lines().filter { it.startsWith("@@P|") }.mapNotNull { l ->
        val p = l.trim().split('|')
        val size = p.getOrNull(3)?.toLongOrNull() ?: return@mapNotNull null
        if (p.size != 5 || !NAME.matches(p[1]) || !PATH.matches(p[2]) || ".." in p[2] || size !in 1..MAX_PART) null
        else Part(p[1], p[2], size, p[4] == "1")
    }.distinctBy { it.name }

    /** Copies one part into the app's own folder and prints the copy's checksum. */
    fun copyCommand(part: Part, to: String, uid: Int): String {
        val f = SovBind.q(to)
        return "sync; dd if=${part.path} of=$f bs=4194304 2>/dev/null && [ \"$(stat -c %s $f)\" = ${part.size} ] && " +
            "chown $uid:$uid $f && chmod 0600 $f && echo \"@@SHA $(sha256sum $f | cut -d' ' -f1)\""
    }

    fun parseSha(out: String): String? =
        out.lines().firstOrNull { it.startsWith("@@SHA ") }?.removePrefix("@@SHA ")?.trim()?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) }

    fun readme(model: String, build: String, date: String, parts: List<Part>): String = buildString {
        append("Sovereign rescue backup\n\nPhone: $model\nBuild: $build\nMade:  $date\n\n")
        append("KEEP THIS PRIVATE. The first group identifies your phone (serial numbers, IMEI,\nsignal and sensor calibration). Never share it, and never write it to another phone.\n\n")
        append("Only for this phone, can't be downloaded again:\n")
        parts.filter { it.unique }.ifEmpty { append("  none known for this phone\n"); emptyList() }.forEach { append("  ${it.name}.img  (${it.path})\n") }
        append("\nBoot parts of the slot that was in use (they fit only the build above):\n")
        parts.filter { !it.unique }.forEach { append("  ${it.name}.img  (${it.path})\n") }
        append("\nsha256sums.txt holds the checksum of every file.\n\n")
        append("Putting a part back is a last resort. If the phone lost its IMEI, signal or a\nsensor, show this file to someone who repairs phones or knows your model well.\n")
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Copies and returns the SHA-256 of what went through. */
    fun pump(from: InputStream, to: OutputStream?, moved: (Int) -> Unit = {}): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 18)
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            md.update(buf, 0, n); to?.write(buf, 0, n); moved(n)
        }
        return hex(md.digest())
    }

    /** True when [zip] holds exactly [sums] (file name to checksum) and the bytes match. */
    fun verify(zip: InputStream, sums: Map<String, String>): Boolean {
        val seen = HashMap<String, String>()
        ZipInputStream(zip.buffered()).use { z ->
            while (true) { val e = z.nextEntry ?: break; if (e.name.endsWith(".img")) seen[e.name] = pump(z, null) }
        }
        return seen == sums
    }
}

object RescueBackup {
    sealed class Result {
        data class Done(val parts: Int, val unique: Int, val size: Long) : Result()
        data object NoRoot : Result()
        data object NoSpace : Result()
        data class Failed(val part: String) : Result()
    }

    /** Kept here, so leaving the tab doesn't stop a backup half way. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var result by mutableStateOf<Result?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun fileName(): String =
        "sovereign-rescue-${Build.DEVICE.replace(Regex("[^A-Za-z0-9_-]"), "")}-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip"

    suspend fun parts(): List<RescueCore.Part> = withContext(Dispatchers.IO) {
        RescueCore.parseList(ForeignRoot.execute(RescueCore.listCommand())?.output.orEmpty())
    }

    fun start(context: Context, uri: Uri) {
        if (progress != null) return
        progress = 0f
        result = null
        val app = context.applicationContext
        scope.launch {
            val r = try { make(app, uri) } catch (e: Exception) { Result.Failed(e.message ?: e.javaClass.simpleName) }
            // Never leave half a backup that looks like a whole one.
            if (r !is Result.Done) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
            result = r
            progress = null
        }
    }

    private suspend fun make(app: Context, uri: Uri): Result {
        val parts = parts()
        if (parts.isEmpty()) return Result.NoRoot
        val dir = File(app.cacheDir, "rescue").apply { deleteRecursively(); mkdirs() }
        try {
            if (dir.usableSpace < parts.maxOf { it.size } + 200L * 1024 * 1024) return Result.NoSpace
            val total = parts.sumOf { it.size } * 2f   // written, then read back
            var done = 0L
            val moved = { n: Int -> done += n; progress = (done / total).coerceAtMost(1f) }
            val sums = LinkedHashMap<String, String>()
            val out = app.contentResolver.openOutputStream(uri, "wt") ?: return Result.Failed("file")
            ZipOutputStream(out.buffered(1 shl 18)).use { zip ->
                zip.setLevel(1)
                for (p in parts) {
                    val f = File(dir, "${p.name}.img")
                    val sha = RescueCore.parseSha(ForeignRoot.execute(RescueCore.copyCommand(p, f.absolutePath, app.applicationInfo.uid))?.output.orEmpty())
                        ?: return Result.Failed(p.name)
                    zip.putNextEntry(ZipEntry(f.name))
                    val read = f.inputStream().use { RescueCore.pump(it, zip, moved) }
                    zip.closeEntry()
                    f.delete()
                    if (read != sha) return Result.Failed(p.name)
                    sums[f.name] = sha
                }
                zip.putNextEntry(ZipEntry("sha256sums.txt"))
                zip.write(sums.entries.joinToString("") { "${it.value}  ${it.key}\n" }.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("README.txt"))
                zip.write(RescueCore.readme("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})", Build.DISPLAY, Date().toString(), parts).toByteArray())
                zip.closeEntry()
            }
            // Read the saved file back: only a backup that checks out counts.
            var size = 0L
            val back = app.contentResolver.openInputStream(uri) ?: return Result.Failed("file")
            val counting = object : java.io.FilterInputStream(back) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) size += it }
            }
            progress = 0.5f
            if (!RescueCore.verify(counting, sums)) return Result.Failed("file")
            return Result.Done(parts.size, parts.count { it.unique }, size)
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** Tweaks tab: copies of what can't be downloaded again. */
@Composable
fun RescueBackupCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    var parts by remember { mutableStateOf<List<RescueCore.Part>?>(null) }
    var rooted by remember { mutableStateOf(true) }
    val progress = RescueBackup.progress
    val result = RescueBackup.result

    LaunchedEffect(Unit) {
        rooted = ForeignRoot.isRooted()
        parts = if (rooted) RescueBackup.parts() else emptyList()
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) RescueBackup.start(context, uri)
    }

    InfoCard(tr(R.string.auto_resc_title)) {
        Text(tr(R.string.auto_resc_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val p = parts
        when {
            p == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            !rooted -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            p.isEmpty() -> Text(tr(R.string.auto_resc_no_parts), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val unique = p.filter { it.unique }
                Text(
                    if (unique.isEmpty()) tr(R.string.auto_resc_boot_only) else tr(R.string.auto_resc_found, unique.joinToString { it.name }),
                    color = theme.bodyText, fontSize = 13.sp,
                )
                Text(tr(R.string.auto_resc_private), color = theme.mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { saver.launch(RescueBackup.fileName()) }, enabled = progress == null,
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                ) { Text(tr(R.string.auto_resc_make), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                if (progress != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = theme.accent)
                    Text(tr(if (progress < 0.5f) R.string.auto_resc_saving else R.string.auto_resc_checking), color = theme.mutedText, fontSize = 12.sp)
                }
                when (result) {
                    null -> {}
                    is RescueBackup.Result.Done -> Text(
                        tr(R.string.auto_resc_done, result.parts, Formatter.formatShortFileSize(context, result.size)),
                        color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    )
                    RescueBackup.Result.NoRoot -> Text(tr(R.string.auto_root_tool_needs_root), color = Color(0xFFF87171), fontSize = 13.sp)
                    RescueBackup.Result.NoSpace -> Text(tr(R.string.auto_resc_no_space), color = Color(0xFFF87171), fontSize = 13.sp)
                    is RescueBackup.Result.Failed -> Text(tr(R.string.auto_resc_failed, result.part), color = Color(0xFFF87171), fontSize = 13.sp)
                }
            }
        }
    }
}
