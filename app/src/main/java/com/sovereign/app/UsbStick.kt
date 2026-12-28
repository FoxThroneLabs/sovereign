package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone as a USB stick (root): the computer sees a disk image from the phone's storage as
 * a read-only USB stick or CD drive and can start from it. assets/usb/disk.sh does the
 * work and stays on after Sovereign is closed.
 */
object StickCore {
    /** How the computer is shown the image. */
    enum class Kind {
        /** Made for USB sticks; a computer can start from it. */
        STICK,
        /** A disc image a computer can only start from as a CD drive. */
        DISC,
        /** A disc image with files on it, but nothing to start from. */
        FILES,
    }

    data class Image(val path: String, val size: Long, val kind: Kind, val label: String) {
        val name get() = path.substringAfterLast('/')
        val mode get() = if (kind == Kind.STICK) "disk" else "cd"
        /** Windows discs, mostly: the computer would find the end of the disc missing. */
        val tooBig get() = kind != Kind.STICK && size > DISC_LIMIT
    }

    /** Android's kernel shows a CD drive as 256 minutes of disc at most and leaves the rest out. */
    const val DISC_LIMIT = (256L * 60 * 75 - 1) * 2048

    /** Enough of the start of an image to tell what it is: the disc's boot record is sector 17. */
    const val HEAD = 36864

    private fun ByteArray.has(at: Int, text: String) =
        size >= at + text.length && text.indices.all { this[at + it] == text[it].code.toByte() }

    /** Null when it is neither a disc nor a disk with partitions (a boot.img, for example). */
    fun kind(head: ByteArray): Kind? {
        val disc = head.has(0x8001, "CD001")
        val mark = head.size >= 512 && head[510] == 0x55.toByte() && head[511] == 0xAA.toByte()
        // Four 16-byte partition entries from 446; the fifth byte of each is its type.
        val parts = mark && (0..3).any { head[446 + it * 16 + 4] != 0.toByte() }
        return when {
            parts -> Kind.STICK
            disc && head.has(0x8807, "EL TORITO SPECIFICATION") -> Kind.DISC
            disc -> Kind.FILES
            else -> null
        }
    }

    fun label(head: ByteArray): String =
        if (!head.has(0x8001, "CD001") || head.size < 0x8048) "" else String(head, 0x8028, 32, Charsets.ISO_8859_1).trim { it <= ' ' }

    /** The kernel opens the file itself, so it needs the real path and not the app view of storage. */
    const val STORAGE = "/data/media/0"

    val LIST_COMMAND = "find $STORAGE -path $STORAGE/Android -prune -o -type f \\( -iname '*.iso' -o -iname '*.img' \\) -size +1024k -print 2>/dev/null | head -n 60 | while IFS= read -r f; do " +
        "echo \"@@f \$(stat -c %s \"\$f\") \$(printf %s \"\$f\" | base64 | tr -d '\\n') \$(head -c $HEAD \"\$f\" | base64 | tr -d '\\n')\"; done; echo @@end"

    /** Null when the listing did not finish. */
    fun parseList(out: String): List<Image>? {
        if (!out.contains("@@end")) return null
        val b64 = java.util.Base64.getDecoder()
        return out.lineSequence().filter { it.startsWith("@@f ") }.mapNotNull { line ->
            val p = line.split(' ')
            if (p.size != 4) return@mapNotNull null
            try {
                val head = b64.decode(p[3])
                Image(String(b64.decode(p[2])), p[1].toLong(), kind(head) ?: return@mapNotNull null, label(head))
            } catch (_: IllegalArgumentException) { null }
        }.sortedBy { it.name.lowercase() }.toList()
    }

    const val DIR = "/dev/.sov_stick"

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** The script is swapped in whole: the watcher may be reading it at that moment. */
    fun command(script: String, args: String) =
        "mkdir -p $DIR && chmod 0700 $DIR && echo ${SovBind.b64(script)} | base64 -d > $DIR/run.$$ && mv -f $DIR/run.$$ $DIR/run.sh && sh $DIR/run.sh $args"

    fun startArgs(i: Image) = "start ${i.mode} ${quote(i.path)}"

    enum class Link { WAITING, SEEN, EJECTED }

    data class Status(val path: String, val link: Link)

    /** Null when the phone is not a stick right now. */
    fun parseStatus(out: String): Status? {
        val lines = out.lines().map { it.trim() }
        val path = lines.firstOrNull { it.startsWith("@@on ") }?.removePrefix("@@on ") ?: return null
        return Status(path, when {
            "@@ejected" in lines -> Link.EJECTED
            "@@state configured" in lines -> Link.SEEN
            else -> Link.WAITING
        })
    }

    fun size(bytes: Long): String =
        if (bytes >= 1_000_000_000) String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"
}

object UsbStick {
    private suspend fun run(context: Context, args: String): String = withContext(Dispatchers.IO) {
        val script = context.assets.open("usb/disk.sh").use { String(it.readBytes()) }
        ForeignRoot.execute(StickCore.command(script, args))?.output.orEmpty()
    }

    /** Can this phone's kernel be a USB stick? */
    suspend fun supported(context: Context) = run(context, "probe").contains("@@ok")

    suspend fun images(): List<StickCore.Image>? = withContext(Dispatchers.IO) {
        ForeignRoot.execute(StickCore.LIST_COMMAND)?.output?.let(StickCore::parseList)
    }

    suspend fun status(context: Context) = StickCore.parseStatus(run(context, "status"))

    /** Null when it worked, else the text that says why not. */
    suspend fun start(context: Context, image: StickCore.Image): Int? {
        val out = run(context, StickCore.startArgs(image))
        return when {
            out.contains("@@ok") -> null
            out.contains("@@badfile") -> R.string.auto_stick_bad_file
            out.contains("@@none") || out.contains("@@nodisk") -> R.string.auto_stick_unsupported
            else -> R.string.auto_usb_failed
        }
    }

    suspend fun stop(context: Context): Boolean = run(context, "stop").contains("@@ok")
}

/** Tweaks tab: start a computer from an ISO file on the phone. */
@Composable
fun UsbStickCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var can by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<StickCore.Status?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) return@LaunchedEffect
        val r = ForeignRoot.isRooted()
        if (r) {
            can = UsbStick.supported(context)
            status = UsbStick.status(context)
        }
        rooted = r
    }

    InfoCard(tr(R.string.auto_stick_title)) {
        Text(tr(R.string.auto_stick_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when {
            rooted == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            rooted == false -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            !can -> Text(tr(R.string.auto_stick_unsupported), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                status?.let {
                    Text(tr(R.string.auto_stick_on, it.path.substringAfterLast('/')), color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                StickButton(if (status == null) R.string.auto_stick_choose else R.string.open_2, true) { open = true }
            }
        }
    }
    if (open) UsbStickDialog { open = false }
}

@Composable
private fun UsbStickDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var images by remember { mutableStateOf<List<StickCore.Image>?>(null) }
    var status by remember { mutableStateOf<StickCore.Status?>(null) }
    var busy by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        status = UsbStick.status(context)
        images = UsbStick.images().orEmpty()
        busy = false
    }
    // While it is in, follow what the computer does with it.
    LaunchedEffect(status != null, busy) {
        while (status != null && !busy) {
            delay(2000)
            val now = UsbStick.status(context)
            if (!busy) status = now
        }
    }

    /** Runs to its end even if the dialog is closed meanwhile. */
    fun change(work: suspend () -> Int?) {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            withContext(NonCancellable) {
                note = work()?.let(context::getString)
                status = UsbStick.status(context)
                busy = false
            }
        }
    }

    ScriptDialog(tr(R.string.auto_stick_title), onDismiss) { Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        val on = status
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        note?.let { Text(it, color = Color(0xFFFCA5A5), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        if (on != null) {
            Text(on.path.substringAfterLast('/'), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                tr(when (on.link) {
                    StickCore.Link.SEEN -> R.string.auto_stick_seen
                    StickCore.Link.WAITING -> R.string.auto_usb_waiting
                    StickCore.Link.EJECTED -> R.string.auto_stick_ejected
                }),
                color = if (on.link == StickCore.Link.SEEN) Color(0xFF4ADE80) else Color(0xFFFBBF24), fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(tr(R.string.auto_stick_steps), color = Color(0xFFD4D4D8), fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(tr(R.string.auto_stick_warning), color = Color(0xFFFBBF24), fontSize = 13.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(tr(R.string.auto_stick_stays), color = Color.Gray, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(10.dp))
            StickButton(R.string.auto_stick_stop, !busy) { change { if (UsbStick.stop(context)) null else R.string.auto_usb_failed } }
        } else {
            Text(tr(R.string.auto_stick_how), color = Color(0xFFD4D4D8), fontSize = 13.sp)
            Spacer(modifier = Modifier.height(10.dp))
            val list = images
            if (list == null) Text(tr(R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
            else if (list.isEmpty()) Text(tr(R.string.auto_stick_none), color = Color.Gray, fontSize = 13.sp)
            for (i in list.orEmpty()) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(i.name, color = Color.White, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOf(StickCore.size(i.size), i.label).filter { it.isNotEmpty() }.joinToString(" · "), color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (i.tooBig) Text(tr(R.string.auto_stick_too_big), color = Color(0xFFFBBF24), fontSize = 11.sp)
                    else when (i.kind) {
                        StickCore.Kind.STICK -> Unit
                        StickCore.Kind.DISC -> Text(tr(R.string.auto_stick_disc), color = Color(0xFFFBBF24), fontSize = 11.sp)
                        StickCore.Kind.FILES -> Text(tr(R.string.auto_stick_files), color = Color(0xFFFBBF24), fontSize = 11.sp)
                    }
                }
                StickButton(R.string.auto_stick_use, !busy && !i.tooBig) { change { UsbStick.start(context, i) } }
            }
        }
    } }
}

@Composable
private fun StickButton(label: Int, enabled: Boolean, onClick: () -> Unit) {
    val theme = currentTheme()
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
    ) { Text(tr(label), fontWeight = FontWeight.Bold) }
}
