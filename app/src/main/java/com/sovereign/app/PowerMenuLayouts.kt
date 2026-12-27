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
 * FoxgateArranged below: one position engine ([positions]) places the buttons,
 * a light guide drawing traces the shape, and the fox sits at the layout's
 * anchor. With no pick, the design's own shape rules (a wheel design -> radial,
 * anything else -> list), so existing users see no change.
 */
data class PowerMenuLayout(
    val id: String,
    val name: String,
    val family: String
)

/** A button's centre in stage fractions (0..1 across, 0..1 down), plus its size scale. */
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

    /** Where the fox sits for a layout (stage fractions), and how big it is. */
    fun foxAnchor(id: String): Pair<Float, Float> = when (id) {
        "crown_arc" -> 0.5f to 0.55f
        "carousel" -> 0.5f to 0.32f
        "chandelier" -> 0.5f to 0.65f
        "cascade" -> 0.87f to 0.42f
        "side_rail" -> 0.40f to 0.47f
        "corner_frame" -> 0.5f to 0.57f
        "infinity" -> 0.5f to 0.86f
        "constellation" -> 0.5f to 0.42f
        "arc_fan" -> 0.76f to 0.18f
        "side_rail" -> 0.40f to 0.47f
        else -> 0.5f to 0.47f
    }

    fun foxSize(id: String): Dp = when (id) {
        "cascade", "arc_fan" -> 64.dp
        "infinity" -> 58.dp
        "corner_frame" -> 118.dp
        "constellation" -> 88.dp
        else -> 96.dp
    }

    private fun ring(count: Int, cx: Float, cy: Float, rx: Float, ry: Float, startDeg: Double = -90.0): List<FoxgateBtnPos> =
        (0 until count).map { i ->
            val a = Math.toRadians(startDeg + i * 360.0 / count)
            FoxgateBtnPos(cx + rx * cos(a).toFloat(), cy + ry * sin(a).toFloat())
        }

    private fun spread(count: Int): List<Float> =
        if (count <= 1) listOf(0.5f) else (0 until count).map { it.toFloat() / (count - 1) }

    /** Button centres for a layout. Any count works; fixed-point layouts add a small inner ring past their named points. */
    fun positions(id: String, count: Int): List<FoxgateBtnPos> {
        if (count <= 0) return emptyList()
        val fixed: List<FoxgateBtnPos> = when (id) {
            "compass" -> listOf(
                FoxgateBtnPos(0.5f, 0.15f), FoxgateBtnPos(0.85f, 0.47f),
                FoxgateBtnPos(0.5f, 0.79f), FoxgateBtnPos(0.15f, 0.47f),
                FoxgateBtnPos(0.75f, 0.24f, 0.85f), FoxgateBtnPos(0.75f, 0.70f, 0.85f),
                FoxgateBtnPos(0.25f, 0.70f, 0.85f), FoxgateBtnPos(0.25f, 0.24f, 0.85f)
            )
            "diamond" -> listOf(
                FoxgateBtnPos(0.5f, 0.11f), FoxgateBtnPos(0.89f, 0.47f),
                FoxgateBtnPos(0.5f, 0.83f), FoxgateBtnPos(0.11f, 0.47f),
                FoxgateBtnPos(0.70f, 0.29f, 0.85f), FoxgateBtnPos(0.30f, 0.29f, 0.85f),
                FoxgateBtnPos(0.70f, 0.65f, 0.85f), FoxgateBtnPos(0.30f, 0.65f, 0.85f)
            )
            "corner_frame" -> listOf(
                FoxgateBtnPos(0.12f, 0.11f), FoxgateBtnPos(0.88f, 0.11f),
                FoxgateBtnPos(0.88f, 0.84f), FoxgateBtnPos(0.12f, 0.84f),
                FoxgateBtnPos(0.5f, 0.08f), FoxgateBtnPos(0.92f, 0.47f),
                FoxgateBtnPos(0.5f, 0.87f), FoxgateBtnPos(0.08f, 0.47f)
            )
            "constellation" -> listOf(
                FoxgateBtnPos(0.24f, 0.16f), FoxgateBtnPos(0.78f, 0.22f),
                FoxgateBtnPos(0.14f, 0.44f), FoxgateBtnPos(0.86f, 0.52f),
                FoxgateBtnPos(0.34f, 0.68f), FoxgateBtnPos(0.67f, 0.80f),
                FoxgateBtnPos(0.52f, 0.13f, 0.9f), FoxgateBtnPos(0.26f, 0.86f, 0.9f)
            )
            else -> emptyList()
        }
        if (id == "compass" && count != 8) {
            return ring(count, 0.5f, 0.47f, 0.36f, 0.32f)
        }
        if (fixed.isNotEmpty()) {
            if (count <= fixed.size) return fixed.take(count)
            val extra = ring(count - fixed.size, 0.5f, 0.47f, 0.30f, 0.25f)
                .map { it.copy(s = 0.8f) }
            return fixed + extra
        }
        return when (id) {
            "dual_ring" -> {
                val inner = minOf(4, count)
                ring(inner, 0.5f, 0.47f, 0.30f, 0.25f) +
                    ring(count - inner, 0.5f, 0.47f, 0.44f, 0.37f, -45.0).map { it.copy(s = 0.85f) }
            }
            "lotus" -> (0 until count).map { i ->
                val a = Math.toRadians(-90.0 + i * 360.0 / count)
                val r = if (i % 2 == 0) 1f else 0.85f
                FoxgateBtnPos(0.5f + 0.37f * r * cos(a).toFloat(), 0.47f + 0.31f * r * sin(a).toFloat())
            }
            "arc_fan" -> spread(count).map { t ->
                val th = Math.toRadians(10.0 + 70.0 * t)
                FoxgateBtnPos(0.04f + 0.88f * sin(th).toFloat(), 0.99f - 0.88f * cos(th).toFloat())
            }
            "crown_arc" -> spread(count).mapIndexed { i, t ->
                FoxgateBtnPos(0.08f + 0.84f * t, if (i % 2 == 0) 0.14f else 0.31f, if (i % 2 == 0) 1f else 0.92f)
            }
            "carousel" -> (0 until count).map { i ->
                val f = if (count <= 1) 0.5 else i.toDouble() / (count - 1)
                val a = Math.toRadians(180.0 - 180.0 * f)
                val d = kotlin.math.abs(2f * f.toFloat() - 1f)
                FoxgateBtnPos(0.5f + 0.44f * cos(a).toFloat(), 0.28f + 0.42f * sin(a).toFloat(), 1.12f - 0.17f * d)
            }
            "side_rail" -> spread(count).map { t ->
                FoxgateBtnPos(0.85f, 0.08f + 0.82f * t)
            }
            "twin_pillars" -> (0 until count).map { i ->
                val rows = (count + 1) / 2
                val row = i / 2
                val y = if (rows <= 1) 0.47f else 0.18f + 0.58f * row / (rows - 1)
                FoxgateBtnPos(if (i % 2 == 0) 0.13f else 0.87f, y)
            }
            "cascade" -> spread(count).map { t ->
                FoxgateBtnPos(0.5f + 0.34f * sin((t - 0.5f) * Math.PI).toFloat(), 0.13f + 0.70f * t)
            }
            "spiral" -> (0 until count).map { i ->
                val f = if (count <= 1) 0.5f else i.toFloat() / (count - 1)
                val a = Math.toRadians(-90.0 + f * 330.0)
                val r = 0.19f + 0.24f * f
                FoxgateBtnPos(0.5f + r * cos(a).toFloat(), 0.47f + r * 0.84f * sin(a).toFloat(), 0.8f + 0.35f * f)
            }
            "infinity" -> (0 until count).map { i ->
                val t = (i + 0.5) * 2.0 * Math.PI / count
                val d = 1.0 + sin(t) * sin(t)
                val px = 0.5f + (0.45 * cos(t) / d).toFloat()
                val py = 0.47f + (0.36 * sin(t) * cos(t) / d).toFloat()
                val dc = kotlin.math.hypot((px - 0.5f) * 0.443f, py - 0.47f)
                FoxgateBtnPos(px, py, if (dc < 0.09f) 0.85f else 0.95f)
            }
            "chandelier" -> {
                val topCount = (count + 1) / 2
                (0 until count).map { i ->
                    if (i < topCount) {
                        val t = if (topCount <= 1) 0.5f else i.toFloat() / (topCount - 1)
                        FoxgateBtnPos(0.09f + 0.82f * t, 0.17f)
                    } else {
                        val botCount = count - topCount
                        val j = i - topCount
                        val t = if (botCount <= 1) 0.5f else j.toFloat() / (botCount - 1)
                        FoxgateBtnPos(0.20f + 0.6f * t, 0.44f, 0.92f)
                    }
                }
            }
            else -> ring(count, 0.5f, 0.47f, 0.38f, 0.32f)
        }
    }
}

/**
 * The arranged Foxgate: buttons placed by [PowerMenuLayouts.positions] over the
 * full screen, a light guide tracing the layout's shape, the fox at its anchor,
 * and the Safe Mode Ward bar near the bottom — the same furniture as the wheel,
 * rearranged. Tap a button to cast it; tap the fox to close.
 */
@Composable
internal fun FoxgateArranged(
    layoutId: String,
    scale: Float,
    spells: List<FoxgateSpellData>,
    accentColor: Color,
    secondaryColor: Color,
    fxRunes: Boolean,
    fxOrbs: Boolean,
    fxEyeFlare: Boolean,
    shift: Dp,
    isSafeModeChecked: Boolean,
    onSafeModeToggle: (Boolean) -> Unit,
    onPick: (FoxgateSpellData) -> Unit,
    onClose: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val stageW = maxWidth
        val stageH = maxHeight
        val buttonSize = if (spells.size >= 7) 60.dp else 66.dp
        // Safe band: buttons land below the Fox Teleport portal (the stage is
        // shifted down when it shows) and above the Safe Mode Ward bar, with
        // room at the sides for the name pills. Positions are fractions of it.
        val topInset = if (shift > 0.dp) 108.dp else 28.dp
        val bottomInset = 150.dp
        val sideInset = 46.dp
        fun mapX(f: Float): Dp = sideInset + (stageW - sideInset * 2) * f
        fun mapY(f: Float): Dp = topInset + (stageH - topInset - bottomInset) * f
        val labelWidth = 92.dp
        val labelHeight = 48.dp
        val spots = PowerMenuLayouts.positions(layoutId, spells.size)
        val foxSpot = PowerMenuLayouts.foxAnchor(layoutId)
        val foxSize = PowerMenuLayouts.foxSize(layoutId)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset(y = shift)
                .graphicsLayer(scaleX = scale, scaleY = scale, alpha = scale.coerceIn(0f, 1f))
                .pointerInput(Unit) { detectTapGestures { } }
        ) {
            PortalRings(
                accentColor = accentColor,
                secondaryColor = secondaryColor,
                holdProgress = 0f,
                fxRunes = fxRunes,
                fxOrbs = fxOrbs
            )

            // The guide: a light trace of the layout's own shape.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val sx = sideInset.toPx()
                val st = topInset.toPx()
                val sw = size.width - 2 * sx
                val sh = size.height - st - bottomInset.toPx()
                val pts = spots.map { Offset(sx + it.x * sw, st + it.y * sh) }
                val line = accentColor.copy(alpha = 0.38f)
                val w = 1.5.dp.toPx()
                fun pathThrough(list: List<Offset>, close: Boolean = false) {
                    if (list.size < 2) return
                    val p = Path()
                    p.moveTo(list[0].x, list[0].y)
                    for (pt in list.drop(1)) p.lineTo(pt.x, pt.y)
                    if (close) p.close()
                    drawPath(p, line, style = Stroke(width = w))
                }
                when (layoutId) {
                    "dual_ring", "lotus" -> {
                        val inner = if (layoutId == "dual_ring") minOf(4, pts.size) else 0
                        if (inner > 0) {
                            pathThrough(pts.take(inner), close = true)
                            pathThrough(pts.drop(inner), close = true)
                        } else pathThrough(pts, close = true)
                    }
                    "diamond" -> pathThrough(pts.take(4), close = true)
                    "constellation" -> {
                        pathThrough(pts)
                        val c = Offset(sx + foxSpot.first * sw, st + foxSpot.second * sh)
                        pts.forEach { drawLine(line.copy(alpha = 0.18f), c, it, strokeWidth = w) }
                    }
                    "chandelier" -> pts.forEach {
                        drawLine(line, Offset(it.x, 0f), it, strokeWidth = w)
                    }
                    "infinity" -> {
                        val curve = (0..72).map { k ->
                            val t = k * 2.0 * Math.PI / 72
                            val d = 1.0 + sin(t) * sin(t)
                            Offset(
                                sx + (0.5f + (0.45 * cos(t) / d).toFloat()) * sw,
                                st + (0.47f + (0.36 * sin(t) * cos(t) / d).toFloat()) * sh
                            )
                        }
                        val ip = Path()
                        ip.moveTo(curve[0].x, curve[0].y)
                        for (pt in curve.drop(1)) ip.lineTo(pt.x, pt.y)
                        ip.close()
                        drawPath(ip, accentColor.copy(alpha = 0.55f), style = Stroke(width = 3.dp.toPx()))
                    }
                    "corner_frame" -> {
                        drawRoundRect(
                            color = line,
                            topLeft = Offset(sx, st),
                            size = androidx.compose.ui.geometry.Size(sw, sh),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
                            style = Stroke(width = w)
                        )
                    }
                    "compass" -> {
                        val c = Offset(sx + foxSpot.first * sw, st + foxSpot.second * sh)
                        val rx = pts.maxOfOrNull { kotlin.math.abs(it.x - c.x) } ?: (size.width * 0.3f)
                        val ry = pts.maxOfOrNull { kotlin.math.abs(it.y - c.y) } ?: (size.width * 0.3f)
                        drawOval(line, topLeft = Offset(c.x - rx, c.y - ry), size = androidx.compose.ui.geometry.Size(rx * 2f, ry * 2f), style = Stroke(width = w))
                        drawLine(line, Offset(c.x - rx, c.y), Offset(c.x + rx, c.y), strokeWidth = w)
                        drawLine(line, Offset(c.x, c.y - ry), Offset(c.x, c.y + ry), strokeWidth = w)
                    }
                    else -> pathThrough(pts)
                }
            }

            // The fox at the layout's anchor. Tap it to close.
            Box(
                modifier = Modifier
                    .offset(
                        x = mapX(foxSpot.first) - foxSize / 2,
                        y = mapY(foxSpot.second) - foxSize / 2
                    )
                    .size(foxSize)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) },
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
                val spot = spots.getOrElse(i) { FoxgateBtnPos(0.5f, 0.47f) }
                val cx = mapX(spot.x)
                val cy = mapY(spot.y)
                Box(
                    modifier = Modifier
                        .offset(x = cx - buttonSize / 2, y = cy - buttonSize / 2)
                        .size(buttonSize)
                        .graphicsLayer(scaleX = spot.s, scaleY = spot.s)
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
                        Text(spell.icon, fontSize = 24.sp)
                    }
                }
                val labelAbove = (layoutId == "carousel" && i % 2 == 1 && i != spots.size / 2) || (layoutId == "crown_arc" && i % 2 == 0) || (layoutId == "infinity" && spot.y < 0.47f)
                Box(
                    modifier = Modifier
                        .offset(
                            x = cx - labelWidth / 2,
                            y = if (labelAbove) cy - buttonSize / 2 - labelHeight else cy + buttonSize / 2
                        )
                        .size(width = labelWidth, height = labelHeight),
                    contentAlignment = if (labelAbove) Alignment.BottomCenter else Alignment.TopCenter
                ) {
                    Text(
                        spell.label,
                        color = Color.White,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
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
                .padding(bottom = 56.dp)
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
