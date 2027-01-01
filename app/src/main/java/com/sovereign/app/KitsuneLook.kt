package com.sovereign.app

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app side of Kitsune, the first matched set: one look for the phone's colors, quick
 * settings, fingerprint reader, lock screen, notifications, back swipe, swipe pill and
 * the screen turning off.
 *
 * Sovereign's System UI module draws it (Kitsune.java and the Kit*.java files) while KEY
 * holds VALUE. The module also keeps the phone's old colors and puts them back when this
 * is switched off.
 */
object KitsuneLook {
    const val KEY = "sovereign_look"
    const val VALUE = "kitsune"
    /** Parts switched off, separated by commas; missing: none. */
    const val KEY_WITHOUT = "sovereign_look_without"
    /** "part:number" plays that part once; the number only makes it a change. */
    const val KEY_PLAY = "sovereign_look_play"
    /** First module version that has it. */
    const val MODULE_VERSION = 9

    /** [playable]: it is over in a moment, so there is a button that shows it. */
    enum class Part(val id: String, val title: Int, val playable: Boolean) {
        COLORS("colors", R.string.auto_kit_colors, false),
        TILES("tiles", R.string.auto_kit_tiles, false),
        FINGERPRINT("fingerprint", R.string.auto_kit_fingerprint, true),
        LOCK("lock", R.string.auto_kit_lock, true),
        NOTIFICATIONS("notifications", R.string.auto_kit_notifications, true),
        BACK("back", R.string.auto_kit_back, true),
        PILL("pill", R.string.auto_kit_pill, true),
        SCREEN_OFF("screenoff", R.string.auto_kit_screen_off, true)
    }

    fun parts(value: String?): Set<Part> = value.orEmpty().split(',').mapNotNull { id -> Part.entries.find { it.id == id } }.toSet()

    fun on(context: Context): Boolean = read(context, KEY) == VALUE

    fun without(context: Context): Set<Part> = parts(read(context, KEY_WITHOUT))

    private fun read(context: Context, key: String): String? = try {
        Settings.Global.getString(context.contentResolver, key)
    } catch (e: SecurityException) { null }

    /** Uses root. True when it took. */
    suspend fun set(context: Context, want: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (RootShell.isRooted()) RootShell.execute(
            if (want) "settings put global $KEY $VALUE" else "settings delete global $KEY; settings delete global $KEY_PLAY; $RESTORE")
        on(context) == want
    }

    /** Shows or leaves out [part]. Uses root. True when it took. */
    suspend fun setPart(context: Context, part: Part, show: Boolean): Boolean = withContext(Dispatchers.IO) {
        val want = if (show) without(context) - part else without(context) + part
        if (RootShell.isRooted()) RootShell.execute(
            if (want.isEmpty()) "settings delete global $KEY_WITHOUT" else "settings put global $KEY_WITHOUT '${want.sorted().joinToString(",") { it.id }}'")
        without(context) == want
    }

    /** Plays [part] once. Uses root. */
    suspend fun play(part: Part) = withContext(Dispatchers.IO) {
        if (part.playable && RootShell.isRooted()) RootShell.execute("settings put global $KEY_PLAY '${part.id}:${System.currentTimeMillis()}'")
    }

    /**
     * The module puts the phone's colors back as soon as KEY is gone. If it isn't running
     * (disabled, or stopped by its crash guard), its own script does it.
     */
    private const val RESTORE = "i=0; while [ \$i -lt 8 ] && [ \"\$(settings get global sovereign_look_before)\" != null ]; do sleep 1; i=\$((i+1)); done; " +
        "R=${MagiskModuleEngine.MODULES_DIR}/${PowerMenuIntegration.MODULE_ID}/restore.sh; [ \$i -ge 8 ] && [ -f \$R ] && sh \$R"

    /** Clears everything this wrote and puts the phone's colors back. */
    const val CLEAR = "settings delete global $KEY; settings delete global $KEY_WITHOUT; settings delete global $KEY_PLAY; $RESTORE"
}

/** Kitsune's place in the System UI card. [onFailed] is told when a switch didn't take. */
@Composable
internal fun KitsuneSection(enabled: Boolean, onFailed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(KitsuneLook.on(context)) }
    var without by remember { mutableStateOf(KitsuneLook.without(context)) }
    var open by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun work(block: suspend () -> Boolean) {
        busy = true
        onFailed(false)
        scope.launch {
            if (!block()) onFailed(true)
            on = KitsuneLook.on(context)
            without = KitsuneLook.without(context)
            busy = false
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(R.string.auto_kit_title), color = Color.White, fontSize = 14.sp)
            Text(stringResource(R.string.auto_kit_desc), color = Color.Gray, fontSize = 12.sp)
        }
        Switch(checked = on, enabled = enabled && !busy, onCheckedChange = { want -> work { KitsuneLook.set(context, want) } })
    }
    KitsunePicture()
    if (!on) return
    TextButton(onClick = { open = !open }) {
        Text(stringResource(if (open) R.string.auto_kit_hide_parts else R.string.auto_kit_show_parts), color = currentTheme().accent, fontSize = 13.sp)
    }
    if (open) for (part in KitsuneLook.Part.entries) {
        val shown = part !in without
        Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(part.title), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
            if (part.playable) TextButton(onClick = { scope.launch { KitsuneLook.play(part) } }, enabled = enabled && !busy && shown) {
                Text(stringResource(R.string.auto_kit_try), color = if (shown) currentTheme().accent else Color.Gray, fontSize = 13.sp)
            }
            Switch(checked = shown, enabled = enabled && !busy, onCheckedChange = { want -> work { KitsuneLook.setPart(context, part, want) } })
        }
    }
}

/** A still picture of the set: two tiles, the ring with its petals, the gold pill. */
@Composable
private fun KitsunePicture() {
    val red = Color(0xFFD92338)
    val pink = Color(0xFFF2A7C3)
    val gold = Color(0xFFE8B34B)
    Canvas(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(92.dp)) {
        val u = 1.dp.toPx()
        val round = CornerRadius(16 * u)
        drawRoundRect(Color(0xFF0B0B10), cornerRadius = round)
        val tile = Size(size.width * 0.27f, 30 * u)
        for (i in 0..1) {
            val at = Offset(14 * u, (12 + 38 * i) * u)
            drawRoundRect(if (i == 0) red else Color(0xFF3A3842), at, tile, CornerRadius(15 * u))
            if (i == 0) drawRoundRect(gold, at, tile, CornerRadius(15 * u), style = Stroke(1.2f * u))
            drawCircle(Color.White, 4 * u, at + Offset(15 * u, 15 * u))
            drawRoundRect(Color.White.copy(alpha = 0.75f), at + Offset(25 * u, 13 * u), Size(tile.width - 40 * u, 4 * u), CornerRadius(2 * u))
        }
        val c = Offset(size.width * 0.56f, size.height / 2)
        drawCircle(Brush.radialGradient(listOf(red.copy(alpha = 0.55f), Color.Transparent), c, 44 * u), 44 * u, c)
        drawCircle(gold, 22 * u, c, style = Stroke(2.4f * u))
        drawCircle(gold.copy(alpha = 0.5f), 26 * u, c, style = Stroke(0.8f * u))
        val petal = Path().apply {
            moveTo(c.x, c.y - 39 * u)
            quadraticTo(c.x + 5 * u, c.y - 34 * u, c.x, c.y - 29 * u)
            quadraticTo(c.x - 5 * u, c.y - 34 * u, c.x, c.y - 39 * u)
            close()
        }
        for (i in 0 until 7) rotate(i * 360f / 7 + 12, c) { drawPath(petal, if (i % 2 == 0) pink else red) }
        val x = size.width * 0.76f
        drawRoundRect(Color.White, Offset(x, 30 * u), Size(size.width * 0.17f, 7 * u), CornerRadius(3.5f * u))
        drawRoundRect(gold, Offset(x, 44 * u), Size(size.width * 0.17f, 1.6f * u), CornerRadius(u))
        drawRoundRect(gold, Offset(x, 64 * u), Size(size.width * 0.17f, 4 * u), CornerRadius(2 * u))
    }
}
