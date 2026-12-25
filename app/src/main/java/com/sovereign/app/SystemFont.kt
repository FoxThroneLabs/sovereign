package com.sovereign.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * System font and emoji changer, no module: the picked font file is laid over
 * the system's own font files by Sovereign's early-boot script (the same
 * bind-at-boot path as systemless hosts and the boot animation). Fonts are
 * loaded once at boot, so a change shows after a restart. Nothing on the system
 * partitions is changed; removing the file puts the stock fonts back.
 */
object FontCore {
    enum class Slot(val file: String) { SANS("sans.ttf"), EMOJI("emoji.ttf") }

    const val DIR = "/data/adb/sovereign/fonts"
    const val PFD_PATH = "/data/adb/post-fs-data.d/sovereign_fonts.sh"
    const val SCRIPT_TAG = "Sovereign System Fonts v1"
    private const val GUARD_TRIPPED = "/data/adb/sovereign/bootguard/tripped"
    const val MAX_BYTES = 40L * 1024 * 1024

    fun path(slot: Slot) = "$DIR/${slot.file}"

    /**
     * The files each slot covers. Roboto (stock "sans-serif") and Google Sans
     * (Pixel's system UI font) for text; Noto Color Emoji for emoji, including
     * the newer copy Google Play keeps in /data/fonts (a shell glob, expanded at
     * boot). Missing files are skipped by the bind.
     */
    fun targets(slot: Slot): List<String> = when (slot) {
        Slot.SANS -> listOf(
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/RobotoStatic-Regular.ttf",
            "/system/fonts/RobotoFlex-Regular.ttf",
            "/product/fonts/GoogleSans-Regular.ttf",
            "/product/fonts/GoogleSans-Italic.ttf",
            "/product/fonts/GoogleSansFlex-Regular.ttf",
            "/product/fonts/GoogleSansText-Regular.ttf",
            "/product/fonts/GoogleSansText-Italic.ttf",
        )
        Slot.EMOJI -> listOf(
            "/system/fonts/NotoColorEmoji.ttf",
            "/data/fonts/files/*/NotoColorEmoji.ttf",
        )
    }

    /** Each slot's bind runs in its own subshell: SovBind.body exits when its file is absent. */
    private fun binds(): String = Slot.values().joinToString("") { s ->
        "(\n" + SovBind.body(path(s), targets(s)) + ")\n"
    }

    val PFD_SCRIPT: String
        get() = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Lays the fonts you picked in Sovereign ($DIR) over the system's
        |# own font files for this boot. Nothing on the system partitions is
        |# changed. Delete this file and $DIR to go back to the stock fonts.
        |# Skipped while Sovereign's Bootloop Guard has turned modules off.
        |[ -f $GUARD_TRIPPED ] && exit 0
        |""".trimMargin() + "\n" + binds() + "exit 0\n"

    /** Copy [src] (a file Sovereign already checked) into [slot] and write the boot script. "@@OK" at the end. */
    fun installCommand(src: String, slot: Slot): String =
        "set -e; mkdir -p $DIR; chmod 0755 $DIR; cat ${SovBind.q(src)} > ${path(slot)}.new; " +
            "mv -f ${path(slot)}.new ${path(slot)}; chown 0:0 ${path(slot)}; chmod 0644 ${path(slot)}; " +
            "chcon u:object_r:system_file:s0 ${path(slot)}; " +
            "mkdir -p /data/adb/post-fs-data.d; echo ${SovBind.b64(PFD_SCRIPT)} | base64 -d > $PFD_PATH; chmod 0755 $PFD_PATH; " +
            "sync; echo @@OK"

    /** Drop [slot]'s font; with none left the boot script goes too. "@@OK" at the end. */
    fun removeCommand(slot: Slot): String {
        val others = Slot.values().filter { it != slot }.joinToString(" ") { path(it) }
        return "rm -f ${path(slot)}; " +
            "keep=0; for f in $others; do [ -f \"${'$'}f\" ] && keep=1; done; " +
            "if [ ${'$'}keep = 0 ]; then rm -f $PFD_PATH; rm -rf $DIR; fi; sync; echo @@OK"
    }

    /** Lines: "sans", "emoji" (picked), "live-sans", "live-emoji" (laid over now). */
    fun statusCommand(): String = Slot.values().joinToString("; ") { s ->
        val name = s.name.lowercase()
        "[ -f ${path(s)} ] && grep -q '$SCRIPT_TAG' $PFD_PATH 2>/dev/null && echo $name; " +
            "grep -qF ' ${targets(s).first()} ' /proc/1/mountinfo 2>/dev/null && echo live-$name"
    } + "; true"

    data class Status(val sans: Boolean, val emoji: Boolean, val liveSans: Boolean, val liveEmoji: Boolean)

    fun parseStatus(out: String): Status {
        val l = out.lines().map { it.trim() }.toSet()
        return Status("sans" in l, "emoji" in l, "live-sans" in l, "live-emoji" in l)
    }

    /** TrueType / OpenType single-font magic. Collections (ttcf) and web fonts are refused. */
    fun looksLikeFont(head: ByteArray): Boolean {
        if (head.size < 4) return false
        val m = head.copyOfRange(0, 4)
        return m.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
            m.contentEquals("OTTO".toByteArray()) ||
            m.contentEquals("true".toByteArray())
    }
}

object SystemFont {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(val lane: Lane, val status: FontCore.Status)

    sealed class Prep {
        data class Ok(val file: File, val name: String) : Prep()
        data class Bad(val reason: Int) : Prep()
    }

    private fun ok(out: String?) = out?.trim()?.endsWith("@@OK") == true

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val none = FontCore.Status(false, false, false, false)
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, none)
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        val st = FontCore.parseStatus(ForeignRoot.execute(FontCore.statusCommand())?.output.orEmpty())
        State(if (runner == "yes") Lane.READY else Lane.NO_BOOT_SCRIPTS, st)
    }

    fun displayName(context: Context, uri: Uri): String =
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null } ?: "font.ttf"

    /**
     * Copy the picked file into the app's cache and make sure Android itself can
     * load it as a font. A broken font laid over the system font could stop the
     * phone starting, so anything Android can't read is refused here.
     */
    suspend fun prepare(context: Context, uri: Uri): Prep = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "fonts").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "picked.ttf")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return@withContext Prep.Bad(R.string.sf_bad_read)
            input.use { i ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > FontCore.MAX_BYTES) return@withContext Prep.Bad(R.string.sf_bad_size)
                        o.write(buf, 0, n)
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext Prep.Bad(R.string.sf_bad_read)
        }
        val head = out.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
        if (!FontCore.looksLikeFont(head)) return@withContext Prep.Bad(R.string.sf_bad_type)
        val loads = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.graphics.fonts.Font.Builder(out).build()
            } else {
                android.graphics.Typeface.createFromFile(out)
            }
            true
        } catch (_: Exception) {
            false
        }
        if (!loads) return@withContext Prep.Bad(R.string.sf_bad_type)
        Prep.Ok(out, displayName(context, uri))
    }

    suspend fun install(file: File, slot: FontCore.Slot): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(FontCore.installCommand(file.absolutePath, slot))?.output)
    }

    suspend fun remove(slot: FontCore.Slot): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(FontCore.removeCommand(slot))?.output)
    }

    suspend fun restart() {
        withContext(Dispatchers.IO) { ForeignRoot.execute("svc power reboot || reboot") }
    }
}

private const val SF_PREFS = "sovereign_fonts"

/** Tweaks tab: pick a system font and an emoji font. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SystemFontCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val prefs = remember { context.getSharedPreferences(SF_PREFS, Context.MODE_PRIVATE) }
    var state by remember { mutableStateOf<SystemFont.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(FontCore.Slot.SANS) }
    var confirmRestart by remember { mutableStateOf(false) }

    suspend fun reload() { state = SystemFont.state() }
    LaunchedEffect(Unit) { reload() }

    fun toast(id: Int) = Toast.makeText(context, context.getString(id), Toast.LENGTH_LONG).show()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        val slot = picking
        scope.launch {
            when (val p = SystemFont.prepare(context, uri)) {
                is SystemFont.Prep.Bad -> toast(p.reason)
                is SystemFont.Prep.Ok -> {
                    if (SystemFont.install(p.file, slot)) {
                        prefs.edit().putString(slot.name, p.name).apply()
                        changed = true
                        toast(R.string.sf_saved)
                    } else {
                        toast(R.string.sf_failed)
                    }
                    p.file.delete()
                }
            }
            reload()
            busy = false
        }
    }

    fun remove(slot: FontCore.Slot) {
        if (busy) return
        busy = true
        scope.launch {
            if (SystemFont.remove(slot)) {
                prefs.edit().remove(slot.name).apply()
                changed = true
                toast(R.string.sf_removed)
            } else {
                toast(R.string.sf_failed)
            }
            reload()
            busy = false
        }
    }

    InfoCard(tr(R.string.sf_title)) {
        Text(tr(R.string.sf_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == SystemFont.Lane.NO_ROOT -> Text(tr(R.string.sf_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.lane == SystemFont.Lane.NO_BOOT_SCRIPTS -> Text(tr(R.string.bs_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                for (slot in FontCore.Slot.values()) {
                    val picked = if (slot == FontCore.Slot.SANS) s.status.sans else s.status.emoji
                    val label = tr(if (slot == FontCore.Slot.SANS) R.string.sf_text_font else R.string.sf_emoji_font)
                    val now = if (picked) {
                        prefs.getString(slot.name, null) ?: slot.file
                    } else {
                        tr(R.string.sf_stock)
                    }
                    Text("$label: $now", color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                picking = slot
                                picker.launch(arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*"))
                            },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                        ) { Text(tr(R.string.sf_pick), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                        if (picked) {
                            Button(
                                onClick = { remove(slot) },
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                            ) { Text(tr(R.string.sf_back_to_stock), color = theme.bodyText) }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Text(tr(R.string.sf_rom_note), color = theme.mutedText, fontSize = 12.sp)
                if (changed) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(tr(R.string.sf_restart_needed), color = theme.bodyText, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = { confirmRestart = true },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                    ) { Text(tr(R.string.sf_restart_now), color = theme.bodyText) }
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }

    if (confirmRestart) {
        ConfirmActionDialog(
            title = tr(R.string.sf_restart_now),
            message = tr(R.string.sf_restart_confirm),
            onConfirm = {
                confirmRestart = false
                scope.launch { SystemFont.restart() }
            },
            onDismiss = { confirmRestart = false },
        )
    }
}
