package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * PowerMenuLayouts — the shape of the Foxgate menu, chosen separately from the
 * colour design (PowerMenuDesigns.kt). Seventeen layouts in eight families,
 * picked in the Designs tab and stored in sovereign_prefs ("power_menu_layout").
 *
 * "radial" renders through FoxgateWheel and "list" through the classic column in
 * FoxgatePortalOverlay — both unchanged. Every other layout renders through
 * FoxgateArranged below: [positions] gives the shape, FoxgateFit puts it on the screen,
 * a light guide drawing traces the shape, and the fox sits at the layout's
 * anchor. With no pick, the design's own shape rules (a wheel design -> radial,
 * anything else -> list), so existing users see no change.
 */
data class PowerMenuLayout(
    val id: String,
    val name: String,
    val family: String
)

/** A button's centre as fractions of the free space (0..1 across, 0..1 down), plus its size scale. */
data class FoxgateBtnPos(val x: Float, val y: Float, val s: Float = 1f)

object PowerMenuLayouts {
    val FAMILIES: List<String> = listOf("Wheel", "Arc", "Cross", "Column", "Path", "Sky", "Hang", "Frame")

    val ALL: List<PowerMenuLayout> = listOf(
        PowerMenuLayout("radial", "Radial Wheel", "Wheel"),
        PowerMenuLayout("dual_ring", "Dual Ring", "Wheel"),
        PowerMenuLayout("lotus", "Lotus Bloom", "Wheel"),
        PowerMenuLayout("arc_fan", "Arc Fan", "Arc"),
        PowerMenuLayout("crown_arc", "Crown Arc", "Arc"),
        PowerMenuLayout("carousel", "Carousel Dial", "Arc"),
        PowerMenuLayout("compass", "Compass Cross", "Cross"),
        PowerMenuLayout("diamond", "Diamond", "Cross"),
        PowerMenuLayout("list", "Vertical List", "Column"),
        PowerMenuLayout("side_rail", "Side Rail", "Column"),
        PowerMenuLayout("twin_pillars", "Twin Pillars", "Column"),
        PowerMenuLayout("cascade", "Cascade", "Path"),
        PowerMenuLayout("spiral", "Spiral", "Path"),
        PowerMenuLayout("infinity", "Infinity Loop", "Path"),
        PowerMenuLayout("constellation", "Constellation", "Sky"),
        PowerMenuLayout("chandelier", "Chandelier", "Hang"),
        PowerMenuLayout("corner_frame", "Corner Frame", "Frame")
    )

    fun byId(id: String?): PowerMenuLayout? = ALL.firstOrNull { it.id == id }

    /** The layout in force: the user's pick, else the design's own shape. */
    fun chosen(context: Context, design: PowerMenuPreset?): PowerMenuLayout {
        val id = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .getString("power_menu_layout", null)
        byId(id)?.let { return it }
        return byId(if (design?.wheel == true) "radial" else "list")!!
    }

    /** Where the fox sits for a layout, in the same 0..1 space as [positions]. */
    fun foxAnchor(id: String): Pair<Float, Float> = when (id) {
        "crown_arc" -> 0.5f to 0.86f
        "carousel" -> 0.5f to 0.5f
        "chandelier" -> 0.5f to 0.92f
        "cascade" -> 0.92f to 0.2f
        "side_rail" -> 0.30f to 0.5f
        "infinity" -> 0.5f to 0.95f
        "constellation" -> 0.5f to 0.48f
        "arc_fan" -> 0.12f to 0.86f
        else -> 0.5f to 0.5f
    }

    /** The fox's size for a layout, in dp. */
    fun foxSize(id: String): Float = when (id) {
        "infinity", "spiral" -> 62f
        "cascade" -> 68f
        "dual_ring" -> 70f
        "diamond" -> 80f
        "arc_fan", "constellation", "chandelier" -> 84f
        "carousel" -> 92f
        "twin_pillars" -> 96f
        "side_rail", "corner_frame" -> 104f
        else -> 88f
    }

    private fun ring(count: Int, rx: Float = 0.5f, ry: Float = 0.5f, startDeg: Double = -90.0): List<FoxgateBtnPos> =
        (0 until count).map { FoxgateFit.oval(startDeg + it * 360.0 / count, rx, ry) }

    private fun spread(count: Int): List<Float> =
        if (count <= 1) listOf(0.5f) else (0 until count).map { it.toFloat() / (count - 1) }

    /**
     * Button centres for a layout, as fractions of the free space the buttons get
     * (0 = its first row or column, 1 = its last). [FoxgateFit] puts them on the screen
     * and moves apart any that would touch, so any count works. [loop] is the Infinity
     * Loop's height.
     */
    fun positions(id: String, count: Int, loop: Float = 0.5f): List<FoxgateBtnPos> {
        if (count <= 0) return emptyList()
        val corners = 0.88f
        val fixed: List<FoxgateBtnPos> = when (id) {
            "compass" -> if (count != 8) emptyList() else listOf(
                FoxgateBtnPos(0.5f, 0f), FoxgateBtnPos(1f, 0.5f), FoxgateBtnPos(0.5f, 1f), FoxgateBtnPos(0f, 0.5f),
                FoxgateBtnPos(0.92f, 0.08f, corners), FoxgateBtnPos(0.92f, 0.92f, corners),
                FoxgateBtnPos(0.08f, 0.92f, corners), FoxgateBtnPos(0.08f, 0.08f, corners)
            )
            "diamond" -> listOf(
                FoxgateBtnPos(0.5f, 0f), FoxgateBtnPos(1f, 0.5f), FoxgateBtnPos(0.5f, 1f), FoxgateBtnPos(0f, 0.5f),
                FoxgateBtnPos(0.80f, 0.22f, corners), FoxgateBtnPos(0.20f, 0.22f, corners),
                FoxgateBtnPos(0.80f, 0.78f, corners), FoxgateBtnPos(0.20f, 0.78f, corners)
            )
            "corner_frame" -> listOf(
                FoxgateBtnPos(0f, 0f), FoxgateBtnPos(1f, 0f), FoxgateBtnPos(1f, 1f), FoxgateBtnPos(0f, 1f),
                FoxgateBtnPos(0.5f, 0f), FoxgateBtnPos(1f, 0.5f), FoxgateBtnPos(0.5f, 1f), FoxgateBtnPos(0f, 0.5f)
            )
            "constellation" -> listOf(
                FoxgateBtnPos(0.14f, 0.06f), FoxgateBtnPos(0.90f, 0.14f),
                FoxgateBtnPos(0f, 0.50f), FoxgateBtnPos(1f, 0.60f),
                FoxgateBtnPos(0.26f, 0.92f), FoxgateBtnPos(0.80f, 1f),
                FoxgateBtnPos(0.52f, 0f, 0.9f), FoxgateBtnPos(0.52f, 0.98f, 0.9f)
            )
            else -> emptyList()
        }
        if (fixed.isNotEmpty()) return fixed.take(count) + ring((count - fixed.size).coerceAtLeast(0), 0.3f, 0.3f)
        return when (id) {
            "dual_ring" ->
                if (count <= 4) ring(count)
                else ring(4, 0.32f, 0.36f, -45.0) + ring(count - 4)
            "lotus" -> (0 until count).map {
                val r = if (it % 2 == 0) 0.5f else 0.42f
                FoxgateFit.oval(-90.0 + it * 360.0 / count, r, r)
            }
            "arc_fan" -> spread(count).map { t ->
                val a = Math.toRadians(4.0 + 86.0 * t)
                FoxgateBtnPos(sin(a).toFloat(), 1f - cos(a).toFloat())
            }
            "crown_arc" -> spread(count).mapIndexed { i, t -> FoxgateBtnPos(t, if (i % 2 == 0) 0.12f else 0.42f) }
            "carousel" -> spread(count).map { t ->
                val a = Math.toRadians(180.0 - 180.0 * t)
                FoxgateBtnPos(0.5f + 0.5f * cos(a).toFloat(), 0.12f + 0.88f * sin(a).toFloat(), 1.08f - 0.14f * FoxgateFit.fromMiddle(t))
            }
            "side_rail" -> spread(count).map { FoxgateBtnPos(1f, it) }
            "twin_pillars" -> {
                val rows = (count + 1) / 2
                (0 until count).map { FoxgateBtnPos(if (it % 2 == 0) 0f else 1f, if (rows <= 1) 0.5f else (it / 2).toFloat() / (rows - 1)) }
            }
            "cascade" -> spread(count).map { FoxgateBtnPos(0.5f + 0.42f * sin((it - 0.5f) * Math.PI).toFloat(), it) }
            "spiral" -> spread(count).map {
                val r = 0.27f + 0.23f * it
                FoxgateFit.oval(-90.0 + it * 330.0, r, r, 0.82f + 0.26f * it)
            }
            "infinity" -> FoxgateFit.loopTurns(count).map {
                val p = FoxgateFit.infinity(it, loop)
                FoxgateBtnPos(p.first, p.second)
            }
            "chandelier" -> {
                val top = (count + 1) / 2
                spread(top).map { FoxgateBtnPos(it, 0.08f) } +
                    if (count > top) spread(count - top).map { FoxgateBtnPos(0.15f + 0.7f * it, 0.52f, 0.94f) } else emptyList()
            }
            else -> ring(count)
        }
    }
}

/** One style for measuring and drawing a button's name, so what fits is what shows. */
private val foxgateNameStyle = androidx.compose.ui.text.TextStyle(
    fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
)

/** The layout placed on this screen, with the names measured in the phone's language and text size. */
@Composable
internal fun rememberFoxgateFit(layoutId: String, spells: List<FoxgateSpellData>, width: Dp, height: Dp, teleport: Boolean): FoxgateFit.Result {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val style = androidx.compose.material3.LocalTextStyle.current.merge(foxgateNameStyle)
    return androidx.compose.runtime.remember(layoutId, spells, width, height, teleport, density, style) {
        val names = with(density) {
            spells.map {
                val m = measurer.measure(
                    it.label, style, overflow = TextOverflow.Ellipsis, maxLines = 2,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = 82.dp.roundToPx())
                )
                // The widest line, the pill's padding, and a hair so rounding never wraps a word.
                val wide = (0 until m.lineCount).maxOfOrNull { l -> m.getLineRight(l) - m.getLineLeft(l) } ?: 0f
                wide.toDp().value + 14f to m.size.height.toDp().value + 4.5f
            }
        }
        FoxgateFit.fit(layoutId, names, width.value, height.value, teleport)
    }
}

/**
 * The arranged Foxgate: buttons placed by [FoxgateFit] over the
 * full screen, a light guide tracing the layout's shape, the fox at its anchor,
 * and the Safe Mode Ward bar near the bottom — the same furniture as the wheel,
 * rearranged. Tap a button to cast it; tap the fox to close.
 */
@Composable
internal fun FoxgateArranged(
    layoutId: String,
    fit: FoxgateFit.Result,
    scale: Float,
    spells: List<FoxgateSpellData>,
    accentColor: Color,
    secondaryColor: Color,
    fxRunes: Boolean,
    fxOrbs: Boolean,
    fxEyeFlare: Boolean,
    isSafeModeChecked: Boolean,
    onSafeModeToggle: (Boolean) -> Unit,
    onPick: (FoxgateSpellData) -> Unit,
    onClose: () -> Unit,
    // Holding the fox (a tap still closes): the January ghost door's knock.
    onFoxLongPress: () -> Unit = {}
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val ringsDown = ((fit.top + fit.bottom) / 2f).dp - maxHeight / 2
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(scaleX = scale, scaleY = scale, alpha = scale.coerceIn(0f, 1f))
                .pointerInput(Unit) { detectTapGestures { } }
        ) {
            Box(modifier = Modifier.fillMaxSize().offset(y = ringsDown)) {
                PortalRings(
                    accentColor = accentColor,
                    secondaryColor = secondaryColor,
                    holdProgress = 0f,
                    fxRunes = fxRunes,
                    fxOrbs = fxOrbs
                )
            }

            // The guide: a light trace of the layout's own shape, through the real buttons.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pts = fit.buttons.map { Offset(it.x.dp.toPx(), it.y.dp.toPx()) }
                val c = Offset(fit.fox.x.dp.toPx(), fit.fox.y.dp.toPx())
                val line = accentColor.copy(alpha = 0.38f)
                val w = 1.5.dp.toPx()
                fun pathThrough(list: List<Offset>, close: Boolean = false, color: Color = line, width: Float = w) {
                    if (list.size < 2) return
                    val p = Path()
                    p.moveTo(list[0].x, list[0].y)
                    for (pt in list.drop(1)) p.lineTo(pt.x, pt.y)
                    if (close) p.close()
                    drawPath(p, color, style = Stroke(width = width))
                }
                when (layoutId) {
                    "dual_ring" -> {
                        pathThrough(pts.take(4), close = true)
                        pathThrough(pts.drop(4), close = true)
                    }
                    "lotus" -> pathThrough(pts, close = true)
                    "diamond" -> pathThrough(pts.take(4), close = true)
                    "twin_pillars" -> {
                        pathThrough(pts.filterIndexed { i, _ -> i % 2 == 0 })
                        pathThrough(pts.filterIndexed { i, _ -> i % 2 == 1 })
                    }
                    "constellation" -> {
                        pathThrough(pts)
                        pts.forEach { drawLine(line.copy(alpha = 0.18f), c, it, strokeWidth = w) }
                    }
                    "chandelier" -> {
                        // Hung from just under the portal, or from the top without one.
                        val from = fit.portal?.let { (fit.top - fit.buttons[0].r).dp.toPx() } ?: 0f
                        pts.forEach { drawLine(line, Offset(it.x, from), it, strokeWidth = w) }
                    }
                    "infinity" -> pathThrough(
                        (0..72).map { k ->
                            val p = FoxgateFit.infinity(k * 2.0 * Math.PI / 72, fit.loop)
                            Offset(
                                (fit.left + p.first * (fit.right - fit.left)).dp.toPx(),
                                (fit.top + p.second * (fit.bottom - fit.top)).dp.toPx()
                            )
                        }, close = true, color = accentColor.copy(alpha = 0.55f), width = 3.dp.toPx()
                    )
                    "corner_frame" -> if (pts.isNotEmpty()) {
                        val from = Offset(pts.minOf { it.x }, pts.minOf { it.y })
                        val to = Offset(pts.maxOf { it.x }, pts.maxOf { it.y })
                        drawRoundRect(
                            color = line,
                            topLeft = from,
                            size = androidx.compose.ui.geometry.Size(to.x - from.x, to.y - from.y),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
                            style = Stroke(width = w)
                        )
                    }
                    "compass" -> {
                        val rx = pts.maxOfOrNull { kotlin.math.abs(it.x - c.x) } ?: 0f
                        val ry = pts.maxOfOrNull { kotlin.math.abs(it.y - c.y) } ?: 0f
                        drawOval(line, topLeft = Offset(c.x - rx, c.y - ry), size = androidx.compose.ui.geometry.Size(rx * 2f, ry * 2f), style = Stroke(width = w))
                        drawLine(line, Offset(c.x - rx, c.y), Offset(c.x + rx, c.y), strokeWidth = w)
                        drawLine(line, Offset(c.x, c.y - ry), Offset(c.x, c.y + ry), strokeWidth = w)
                    }
                    else -> pathThrough(pts)
                }
            }

            // The fox at the layout's anchor. Tap it to close; hold it for the ghost.
            val foxSize = (fit.fox.r * 2f).dp
            Box(
                modifier = Modifier
                    .offset(x = (fit.fox.x - fit.fox.r).dp, y = (fit.fox.y - fit.fox.r).dp)
                    .size(foxSize)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onClose() },
                            onLongPress = { onFoxLongPress() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(foxSize * 1.35f)) {
                    for (k in 4 downTo 1) {
                        drawCircle(accentColor.copy(alpha = 0.07f * k), radius = size.minDimension / 2f * (0.75f + 0.06f * k))
                    }
                }
                Image(
                    painter = painterResource(id = R.drawable.fox_logo),
                    contentDescription = tr(R.string.sv_close_foxgate),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(foxSize)
                        .clip(CircleShape)
                        .border(2.dp, accentColor, CircleShape)
                )
                if (fxEyeFlare && scale > 0.8f) {
                    Canvas(modifier = Modifier.size(foxSize)) { drawEyeFlareGlints(this, size, 0.8f, secondaryColor) }
                }
            }

            spells.forEachIndexed { i, spell ->
                val at = fit.buttons[i]
                val buttonSize = (at.r * 2f).dp
                Box(
                    modifier = Modifier
                        .offset(x = (at.x - at.r).dp, y = (at.y - at.r).dp)
                        .size(buttonSize)
                        .pointerInput(spell.command) {
                            detectTapGestures(onTap = { onPick(spell) })
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(spell.color.copy(alpha = 0.22f), radius = size.minDimension / 2f)
                    }
                    Box(
                        modifier = Modifier
                            .size(buttonSize - 8.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC12080E))
                            .border(2.dp, accentColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(spell.icon, fontSize = (at.r * 0.76f).sp)
                    }
                }
                val name = fit.names[i]
                Box(
                    modifier = Modifier
                        .offset(x = name.l.dp, y = name.t.dp)
                        .size(width = (name.r - name.l).dp, height = (name.b - name.t).dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        spell.label,
                        color = Color.White,
                        style = foxgateNameStyle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Safe Mode Ward bar near the bottom.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = FoxgateFit.WARD_BOTTOM.dp)
                .fillMaxWidth(0.8f)
                .graphicsLayer(alpha = scale.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x9912080E))
                .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🛡️", fontSize = 20.sp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    tr(R.string.sv_safe_mode_ward),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = isSafeModeChecked,
                    onCheckedChange = onSafeModeToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = accentColor
                    )
                )
            }
        }
    }
}
