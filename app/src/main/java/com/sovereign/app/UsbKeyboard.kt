package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Types a Vault entry on a computer over the USB cable (root). The phone is a USB keyboard
 * for as long as the dialog is open; assets/usb/keyboard.sh does the USB side.
 *
 * What is typed goes to the root process on its standard input, never in a command: root
 * managers and the system log keep commands.
 */
object UsbKeysCore {
    /** Characters by key position ([USAGES]): plain, with Shift, with AltGr. A space is "nothing here". */
    class Layout(val id: String, val label: String, val plain: String, val shift: String, val altGr: String, val dead: String)

    class Key(val usage: Int, val mod: Int, val dead: Boolean)

    const val SHIFT = 0x02
    const val ALT_GR = 0x40
    private const val ENTER = 0x28
    private const val TAB = 0x2b
    private const val SPACE = 0x2c

    /** USB key numbers: number row, the three letter rows (with the ISO and Brazilian extra keys). */
    val USAGES = intArrayOf(
        0x1e, 0x1f, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x2d, 0x2e,
        0x14, 0x1a, 0x08, 0x15, 0x17, 0x1c, 0x18, 0x0c, 0x12, 0x13, 0x2f, 0x30, 0x31,
        0x04, 0x16, 0x07, 0x09, 0x0a, 0x0b, 0x0d, 0x0e, 0x0f, 0x33, 0x34, 0x35,
        0x64, 0x1d, 0x1b, 0x06, 0x19, 0x05, 0x11, 0x10, 0x36, 0x37, 0x38, 0x87,
    )

    /**
     * Made from the xkeyboard-config tables. A character that Windows and Linux put on
     * different keys is left out: not typing it is better than typing a wrong password.
     */
    val LAYOUTS = listOf(
        Layout("us", "English (US)",
            "1234567890-=qwertyuiop[]\\asdfghjkl;'` zxcvbnm,./",
            "!@#\$%^&*()_+QWERTYUIOP{}|ASDFGHJKL:\"~ ZXCVBNM<>?",
            "", ""),
        Layout("gb", "English (UK)",
            "1234567890-=qwertyuiop[]#asdfghjkl;'`\\zxcvbnm,./",
            "!\"£\$%^&*()_+QWERTYUIOP{}~ASDFGHJKL:@ |ZXCVBNM<>?",
            "   €", ""),
        Layout("de", "Deutsch",
            "1234567890ß qwertzuiopü+#asdfghjklöä^<yxcvbnm,.-",
            "!\"§\$%&/()=?`QWERTZUIOPÜ*'ASDFGHJKLÖÄ°>YXCVBNM;:_",
            "      {[]}\\ @ €        ~             |", "`^"),
        Layout("fr", "Français",
            "&é\"'(-è_çà)=azertyuiop \$*qsdfghjklmù <wxcvbn,;:!",
            "1234567890°+AZERTYUIOP £µQSDFGHJKLM% >WXCVBN?./§",
            "  #{[| \\^@]}  €", ""),
        Layout("es", "Español",
            "1234567890' qwertyuiop`+çasdfghjklñ  <zxcvbnm,.-",
            "!\" \$%&/()=? QWERTYUIOP^*ÇASDFGHJKLÑ ª>ZXCVBNM;:_",
            "|@#   {[]}\\   €", "`^"),
        Layout("br", "Português (Brasil)",
            "1234567890-=qwertyuiop []asdfghjklç~'\\zxcvbnm,.;/",
            "!@#\$% &*()_+QWERTYUIOP`{}ASDFGHJKLÇ^\"|ZXCVBNM<>:?",
            "", "`~^"),
        Layout("tr", "Türkçe Q",
            "1234567890*-qwertyuıopğü,asdfghjklşi\"<zxcvbnmöç.",
            "!' +%&/()=?_QWERTYUIOPĞÜ;ASDFGHJKLŞİé>ZXCVBNMÖÇ:",
            "  #\$  {[]}\\|@ €", ""),
    )

    fun layout(id: String?): Layout = LAYOUTS.firstOrNull { it.id == id } ?: LAYOUTS[0]

    /** The likely layout for a language: en-GB, de, fr, ... Russian and Indonesian users type Latin on US. */
    fun guess(language: String, country: String): String = when {
        language == "en" -> if (country in setOf("GB", "IE")) "gb" else "us"
        language == "pt" -> if (country == "BR") "br" else "us"
        LAYOUTS.any { it.id == language } -> language
        else -> "us"
    }

    fun key(layout: Layout, c: Char): Key? {
        when (c) {
            ' ' -> return Key(SPACE, 0, false)
            '\n' -> return Key(ENTER, 0, false)
            '\t' -> return Key(TAB, 0, false)
        }
        for ((row, mod) in listOf(layout.plain to 0, layout.shift to SHIFT, layout.altGr to ALT_GR)) {
            val at = row.indexOf(c)
            if (at >= 0) return Key(USAGES[at], mod, c in layout.dead)
        }
        return null
    }

    /** What can't be typed on this layout. */
    fun missing(layout: Layout, text: String): List<Char> = text.filter { key(layout, it) == null }.toList().distinct()

    /** Each key as a press and a release, 8 bytes each. Null when a character is missing. */
    fun reports(layout: Layout, text: String): List<ByteArray>? {
        val out = ArrayList<ByteArray>(text.length * 2)
        fun tap(usage: Int, mod: Int) {
            out += byteArrayOf(mod.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
            out += ByteArray(8)
        }
        for (c in text) {
            val k = key(layout, c) ?: return null
            tap(k.usage, k.mod)
            // An accent key waits for the next one; a space gives the bare accent.
            if (k.dead) tap(SPACE, 0)
        }
        return out
    }

    /** Every character of the layout that a password is likely to have, to compare on the computer. */
    const val TEST = "abc XYZ 0123456789 !\"#%&/()=?*+-_.,;:'<>@[]{}|\\\$^~`"

    fun testLine(layout: Layout): String = TEST.filter { key(layout, it) != null }
}

/** One time of being a keyboard. */
class UsbKeyboard {
    enum class State { STARTING, WAITING, READY, UNSUPPORTED, FAILED, STICK, CLOSED }

    private val _state = MutableStateFlow(State.STARTING)
    val state: StateFlow<State> = _state
    private val typing = Mutex()
    @Volatile private var process: Process? = null
    @Volatile private var closed = false

    fun open(context: Context) {
        val app = context.applicationContext
        SCOPE.launch {
            // The last keyboard gives the USB port back first.
            PORT.withLock {
                if (closed) return@withLock
                val script = app.assets.open("usb/keyboard.sh").use { String(it.readBytes()) }
                val p = ForeignRoot.start(script)
                if (p == null) { _state.value = State.FAILED; return@withLock }
                process = p
                if (closed) shut(p)
                try {
                    p.inputStream.bufferedReader().forEachLine { line -> heard(line.trim()) }
                    p.waitFor()
                } catch (_: Exception) { }
                if (_state.value !in setOf(State.UNSUPPORTED, State.FAILED, State.STICK)) _state.value = State.CLOSED
            }
        }
    }

    private fun heard(line: String) {
        when {
            line == "@@none" || line == "@@nohid" -> _state.value = State.UNSUPPORTED
            line == "@@stick" -> _state.value = State.STICK
            line == "@@busy" -> _state.value = State.FAILED
            line == "@@ready" -> _state.value = State.WAITING
            line.startsWith("@@state ") -> _state.value = if (line == "@@state configured") State.READY else State.WAITING
        }
    }

    /** False when the computer went away while typing. */
    suspend fun type(reports: List<ByteArray>): Boolean = withContext(Dispatchers.IO) {
        typing.withLock {
            val out = process?.outputStream ?: return@withContext false
            try {
                for (r in reports) {
                    if (_state.value != State.READY) return@withContext false
                    out.write(r)
                    out.flush()
                    delay(KEY_MS)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun shut(p: Process) { try { p.outputStream.close() } catch (_: Exception) { } }

    /** The end of the input makes the script give the USB port back. */
    fun close() {
        closed = true
        SCOPE.launch { process?.let(::shut) }
    }

    companion object {
        private const val KEY_MS = 12L
        private val SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val PORT = Mutex()

        /** Root and a kernel with USB gadget support; asked once per run of the app. */
        @Volatile private var can: Boolean? = null

        suspend fun available(): Boolean = can ?: withContext(Dispatchers.IO) {
            val yes = ForeignRoot.isRooted() &&
                ForeignRoot.execute("[ -d /config/usb_gadget ] && [ -n \"\$(ls /sys/class/udc 2>/dev/null)\" ] && echo @@OK")
                    ?.output?.contains("@@OK") == true
            yes.also { if (it) can = true }
        }
    }
}

private const val LAYOUT_PREF = "usb_keyboard_layout"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbTypeDialog(username: String, password: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var layout by remember {
        val l = context.resources.configuration.locales[0]
        mutableStateOf(UsbKeysCore.layout(prefs.getString(LAYOUT_PREF, null) ?: UsbKeysCore.guess(l.language, l.country)))
    }
    var tries by remember { mutableStateOf(0) }
    val keyboard = remember(tries) { UsbKeyboard() }
    val state by keyboard.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    DisposableEffect(keyboard) {
        keyboard.open(context)
        onDispose { keyboard.close() }
    }
    LaunchedEffect(layout) { note = null }

    fun type(text: String) {
        if (busy) return
        val reports = UsbKeysCore.reports(layout, text)
        if (reports == null) {
            // Which character it is would show a part of the password.
            note = context.getString(R.string.auto_usb_missing, layout.label)
            return
        }
        busy = true
        note = null
        scope.launch {
            note = context.getString(if (keyboard.type(reports)) R.string.auto_usb_typed else R.string.auto_usb_not_typed)
            busy = false
        }
    }

    ScriptDialog(tr(R.string.auto_usb_title), onDismiss) { Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(tr(R.string.auto_usb_how), color = Color(0xFFD4D4D8), fontSize = 13.sp)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            tr(when (state) {
                UsbKeyboard.State.STARTING -> R.string.auto_usb_starting
                UsbKeyboard.State.WAITING -> R.string.auto_usb_waiting
                UsbKeyboard.State.READY -> R.string.auto_usb_ready
                UsbKeyboard.State.UNSUPPORTED -> R.string.auto_usb_unsupported
                UsbKeyboard.State.FAILED -> R.string.auto_usb_failed
                UsbKeyboard.State.STICK -> R.string.auto_usb_stick
                UsbKeyboard.State.CLOSED -> R.string.auto_usb_closed
            }),
            color = if (state == UsbKeyboard.State.READY) Color(0xFF4ADE80) else Color(0xFFFBBF24), fontSize = 14.sp, fontWeight = FontWeight.Bold,
        )
        if (state == UsbKeyboard.State.CLOSED || state == UsbKeyboard.State.FAILED) TypeButton(R.string.auto_usb_again, true) { note = null; tries++ }
        Spacer(modifier = Modifier.height(10.dp))
        val can = state == UsbKeyboard.State.READY && !busy
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (password.isNotEmpty()) TypeButton(R.string.auto_usb_password, can) { type(password) }
            if (username.isNotEmpty()) TypeButton(R.string.auto_usb_username, can) { type(username) }
            if (username.isNotEmpty() && password.isNotEmpty()) TypeButton(R.string.auto_usb_both, can) { type(username + "\t" + password) }
            TypeButton(R.string.auto_usb_enter, can) { type("\n") }
        }
        note?.let { Text(it, color = theme.bodyText, fontSize = 13.sp) }
        Spacer(modifier = Modifier.height(12.dp))
        Text(tr(R.string.auto_usb_layout), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(tr(R.string.auto_usb_layout_desc), color = Color.Gray, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (l in UsbKeysCore.LAYOUTS) FilterChip(
                selected = l.id == layout.id,
                onClick = { layout = l; prefs.edit().putString(LAYOUT_PREF, l.id).apply() },
                label = { Text(l.label, color = Color.White, fontSize = 12.sp) },
            )
        }
        TypeButton(R.string.auto_usb_test, can) { type(UsbKeysCore.testLine(layout)) }
        Text(tr(R.string.auto_usb_test_desc), color = Color.Gray, fontSize = 12.sp)
        Text(UsbKeysCore.testLine(layout), color = Color(0xFFD4D4D8), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    } }
}

@Composable
private fun TypeButton(label: Int, enabled: Boolean, onClick: () -> Unit) {
    val theme = currentTheme()
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
    ) { Text(tr(label), fontWeight = FontWeight.Bold) }
}
