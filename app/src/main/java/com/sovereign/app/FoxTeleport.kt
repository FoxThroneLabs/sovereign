package com.sovereign.app

import android.content.Context
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fox Teleport: Anon and Chloe stand at the bottom of the Foxgate, rise while they break
 * up into petals, cross as a ribbon of light, and step out inside the castle portal at
 * the top, where they stay. The art is cut from the animation it was approved as
 * (res/drawable-nodpi/fox_teleport_*); petals, ribbon and glow are drawn live.
 *
 * It only draws. It takes no touches, so every button works from the first moment.
 */
internal object FoxTeleport {
    // Seconds.
    const val RISE = 0.85f
    const val GONE = 2.35f
    const val RIBBON = 2.10f
    const val RIBBON_END = 3.35f
    const val ARRIVE = 3.10f
    const val THERE = 4.10f

    /** Where the burning ring sits in the last portal picture, in its own pixels. */
    val RING = Rect(64f, 41f, 604f, 596f)
    const val ART_WIDTH = 680f

    /** 0..1 across [from]..[to], eased at both ends. */
    fun ease(t: Float, from: Float, to: Float): Float {
        val x = ((t - from) / (to - from)).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    data class Room(val shift: Float, val centerY: Float, val ring: Float)

    /**
     * Makes room for the portal, in dp: how far the buttons move down from the middle
     * ([below] is the free space under them) and the portal's middle and width above them.
     */
    fun room(width: Float, height: Float, half: Float, bottomFree: Float): Room {
        val shift = (height / 2f - half - bottomFree).coerceAtLeast(0f)
        val top = 46f
        val space = height / 2f - half + shift - top
        val ring = min(space * 0.9f, width * 0.76f).coerceAtLeast(96f)
        return Room(shift, top + maxOf(space, ring) / 2f, ring)
    }

    /** The portal for an arranged layout: smaller, at the top, with the buttons fitted under it. */
    fun roomOnTop(width: Float, height: Float): Room {
        val ring = min(width * 0.52f, height * 0.25f)
        return Room(0f, 40f + ring / 2f, ring)
    }
}

private class TeleportArt(val pair: ImageBitmap?, val portal: List<ImageBitmap>)

private val portalFrames = intArrayOf(
    R.drawable.fox_teleport_portal00, R.drawable.fox_teleport_portal01, R.drawable.fox_teleport_portal02,
    R.drawable.fox_teleport_portal03, R.drawable.fox_teleport_portal04, R.drawable.fox_teleport_portal05,
    R.drawable.fox_teleport_portal06, R.drawable.fox_teleport_portal07, R.drawable.fox_teleport_portal08,
    R.drawable.fox_teleport_portal09, R.drawable.fox_teleport_portal10
)

private fun loadArt(c: Context): TeleportArt? = try {
    fun load(id: Int) = BitmapFactory.decodeResource(c.resources, id).also { it.prepareToDraw() }.asImageBitmap()
    TeleportArt(load(R.drawable.fox_teleport_pair), portalFrames.map { load(it) })
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null   // the Foxgate itself must still open
}

/**
 * [alpha] follows the Foxgate opening and closing. [seatY] is the middle of the fox in
 * the buttons, which lights up as the two pass it.
 */
@Composable
internal fun FoxTeleportLayer(portalY: Dp, ringSize: Dp, seatY: Dp, alpha: () -> Float) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var art by remember { mutableStateOf<TeleportArt?>(null) }
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        art = withContext(Dispatchers.IO) { loadArt(context) } ?: return@LaunchedEffect
        // Animations turned off in Android: go straight to the end.
        val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val start = withFrameNanos { it }
        if (still) time.floatValue = FoxTeleport.THERE + 3f
        else while (true) {
            withFrameNanos { time.floatValue = (it - start) / 1_000_000_000f }
            // They have arrived: only the last picture is still needed.
            val a = art
            if (a != null && a.portal.size > 1 && time.floatValue > FoxTeleport.THERE + 0.2f) {
                art = TeleportArt(null, a.portal.takeLast(1))
            }
        }
    }
    val seeds = remember {
        val r = java.util.Random(9L)
        List(260) { FloatArray(6) { r.nextFloat() } }
    }
    val petal = remember {
        Path().apply {
            moveTo(0f, -1f)
            cubicTo(0.75f, -0.55f, 0.6f, 0.55f, 0f, 1f)
            cubicTo(-0.6f, 0.55f, -0.75f, -0.55f, 0f, -1f)
            close()
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val a = art ?: return@Canvas
        val fade = alpha().coerceIn(0f, 1f)
        if (fade <= 0f) return@Canvas
        val t = time.floatValue
        val portal = Offset(size.width / 2f, portalY.toPx())
        val ring = ringSize.toPx()
        seatGlow(t, Offset(size.width / 2f, seatY.toPx()), fade)
        portal(t, a.portal, portal, ring, fade)
        if (a.pair != null && t < FoxTeleport.GONE + 1.4f) pair(t, a.pair, portal, ring, seeds, petal, fade)
        if (t > FoxTeleport.RIBBON && t < FoxTeleport.RIBBON_END + 1.3f) ribbon(t, portal, ring, seeds, petal, fade)
        embers(t, portal, ring, seeds, fade)
    }
}

private val petalColors = listOf(Color(0xFFFFB7C5), Color(0xFFFF8FA8), Color(0xFFFFD9DF), Color(0xFFF56F8F))
private val sparkColor = Color(0xFFFFC46B)
private val fireColor = Color(0xFFFF8A2A)

private fun DrawScope.drawPetal(petal: Path, at: Offset, r: Float, turn: Float, color: Color) {
    withTransform({
        translate(at.x, at.y)
        rotate(turn, Offset.Zero)
        scale(r * 0.8f, r, Offset.Zero)
    }) { drawPath(petal, color) }
}

private fun DrawScope.glow(at: Offset, r: Float, color: Color, strength: Float) {
    if (strength <= 0.01f || r <= 0f) return
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = strength.coerceAtMost(1f)), Color.Transparent), at, r),
        radius = r, center = at, blendMode = BlendMode.Plus
    )
}

/** The fox in the middle of the buttons lights up while the two are on their way. */
private fun DrawScope.seatGlow(t: Float, at: Offset, fade: Float) {
    val g = FoxTeleport.ease(t, 1.0f, 1.8f) * (1f - FoxTeleport.ease(t, 3.4f, 4.6f))
    glow(at, 95.dp.toPx(), fireColor, 0.42f * g * (0.85f + 0.15f * sin(t * 9f)) * fade)
}

private fun DrawScope.portal(t: Float, frames: List<ImageBitmap>, at: Offset, ring: Float, fade: Float) {
    val k = ring / FoxTeleport.RING.width
    val open = FoxTeleport.ease(t, 0f, 0.5f)
    val left = at.x - FoxTeleport.RING.center.x * k
    val top = at.y - FoxTeleport.RING.center.y * k
    fun draw(i: Int, alpha: Float) {
        if (alpha <= 0.004f) return
        val b = frames[i]
        drawImage(b, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize((b.width * k).roundToInt(), (b.height * k).roundToInt()),
            alpha = alpha.coerceAtMost(1f), filterQuality = FilterQuality.Medium)
    }
    val last = frames.size - 1
    val p = ((t - FoxTeleport.ARRIVE) / (FoxTeleport.THERE - FoxTeleport.ARRIVE)).coerceIn(0f, 1f) * last
    val i = p.toInt()
    // Each picture stays solid while the next fades in over it, so the ring never dims.
    draw(i, open * fade)
    if (i < last) draw(i + 1, (p - i) * open * fade)

    val r = ring / 2f
    val flash = FoxTeleport.ease(t, FoxTeleport.ARRIVE, 3.65f) * (1f - FoxTeleport.ease(t, 3.65f, 4.6f))
    val breathe = FoxTeleport.ease(t, FoxTeleport.THERE, FoxTeleport.THERE + 1f) * (0.5f + 0.5f * sin(t * 1.7f))
    glow(at, r * 1.45f, fireColor, (0.30f * flash + 0.10f * breathe) * fade)
}

/** How much of the two has turned to petals, from the hem up. Most of it only near the portal. */
private fun dissolved(t: Float): Float {
    val x = ((t - FoxTeleport.RISE + 0.15f) / (FoxTeleport.GONE - FoxTeleport.RISE)).coerceIn(0f, 1f)
    return 0.30f * min(1f, x * 3f) + 0.60f * x * x * x
}

private fun DrawScope.pair(
    t: Float, pic: ImageBitmap, portal: Offset, ring: Float, s: List<FloatArray>, petal: Path, fade: Float
) {
    val w0 = min(size.width * 0.80f, size.height * 0.46f)
    val up = FoxTeleport.ease(t, FoxTeleport.RISE, FoxTeleport.GONE)
    val w = w0 + (ring * 0.80f - w0) * up
    val h = w * pic.height / pic.width
    val h0 = w0 * pic.height / pic.width
    val bottom0 = size.height + h0 * 0.02f
    val y0 = bottom0 - h0 / 2f + (1f - FoxTeleport.ease(t, 0f, 0.45f)) * 26.dp.toPx()
    val cy = y0 + (portal.y - y0) * up + sin(t * 2.2f) * 1.5.dp.toPx()
    val left = portal.x - w / 2f
    val top = cy - h / 2f
    val shown = FoxTeleport.ease(t, 0f, 0.4f) * (1f - FoxTeleport.ease(t, FoxTeleport.GONE - 0.40f, FoxTeleport.GONE))
    // From the hem up they turn into petals: everything under this line is already gone.
    val gone = dissolved(t)

    if (shown > 0f) {
        val area = Rect(left, top, left + w, top + h)
        drawIntoCanvas { it.saveLayer(area, Paint().apply { alpha = shown * fade }) }
        drawImage(pic, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium)
        if (gone > 0f) {
            val edge = top + h * (1f - gone)
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = edge - h * 0.16f, endY = edge + h * 0.10f),
                topLeft = area.topLeft, size = area.size, blendMode = BlendMode.DstIn
            )
        }
        drawIntoCanvas { it.restore() }
    }

    // Petals and sparks leave from where that line was at their own moment, then fall behind.
    val span = FoxTeleport.GONE - FoxTeleport.RISE
    for (i in s.indices) {
        val k = s[i]
        val born = FoxTeleport.RISE - 0.05f + k[0] * span
        val age = t - born
        val life = 0.9f + k[1] * 0.7f
        if (age < 0f || age > life) continue
        val u = FoxTeleport.ease(born, FoxTeleport.RISE, FoxTeleport.GONE)
        val bw = w0 + (ring * 0.80f - w0) * u
        val bh = bw * pic.height / pic.width
        val line = y0 + (portal.y - y0) * u + bh / 2f - bh * dissolved(born)
        val x = portal.x + (k[2] - 0.5f) * bw * 0.92f + (k[3] - 0.5f) * 70.dp.toPx() * age + sin(age * 5f + k[4] * 6f) * 5.dp.toPx()
        val y = line + (k[5] - 0.45f) * bh * 0.26f + (-55f * age + 95f * age * age).dp.toPx()
        val al = min(1f, age * 8f) * (1f - age / life) * fade
        if (i % 4 == 0) {
            glow(Offset(x, y), (5f + k[4] * 7f).dp.toPx(), sparkColor, 0.9f * al)
        } else {
            drawPetal(petal, Offset(x, y), (5f + k[4] * 7f).dp.toPx(), k[3] * 360f + age * (90f + 160f * k[5]), petalColors[i % 4].copy(alpha = 0.95f * al))
        }
    }
}

/** From the bottom, right past the buttons, back left, and curling into the portal. */
private fun DrawScope.ribbonPoint(u: Float, portal: Offset, ring: Float): Offset {
    val from = size.height - 30.dp.toPx()
    val to = portal.y - ring * 0.12f
    val side = size.width * 0.33f * (1f - u) + ring * 0.24f * u
    return Offset(portal.x + side * sin(u * 2.5f * PI.toFloat()), from + (to - from) * u)
}

private fun DrawScope.ribbon(t: Float, portal: Offset, ring: Float, s: List<FloatArray>, petal: Path, fade: Float) {
    val run = FoxTeleport.RIBBON_END - FoxTeleport.RIBBON
    val head = (t - FoxTeleport.RIBBON) / run
    val tail = 0.62f
    val n = 46
    var before: Offset? = null
    for (i in 0..n) {
        val u = head - tail * (1f - i / n.toFloat())
        if (u < 0f || u > 1f) { before = null; continue }
        val here = ribbonPoint(u, portal, ring)
        val b = before
        if (b != null) {
            val f = i / n.toFloat()            // 0 at the tail's end, 1 at the head
            val taper = f * f * min(1f, (1f - f) * 9f + 0.25f)
            val al = f * f * fade
            drawLine(fireColor.copy(alpha = 0.22f * al), b, here, (52f * taper).dp.toPx(), StrokeCap.Round, blendMode = BlendMode.Plus)
            drawLine(petalColors[1].copy(alpha = 0.45f * al), b, here, (26f * taper).dp.toPx(), StrokeCap.Round, blendMode = BlendMode.Plus)
            drawLine(Color(0xFFFFF1E6).copy(alpha = 0.95f * al), b, here, (8f * taper).dp.toPx(), StrokeCap.Round)
        }
        before = here
    }
    if (head in 0f..1f) glow(ribbonPoint(head, portal, ring), 34.dp.toPx(), Color(0xFFFFE3C4), 0.9f * fade)

    // Petals and sparks shed along the way.
    for (i in s.indices) {
        val k = s[i]
        val u = k[0]
        val age = t - (FoxTeleport.RIBBON + u * run)
        val life = 0.55f + k[1] * 0.7f
        if (age < 0f || age > life) continue
        val at = ribbonPoint(u, portal, ring)
        val spread = (9f + 40f * age).dp.toPx()
        val x = at.x + (k[2] - 0.5f) * 2f * spread
        val y = at.y + (k[3] - 0.5f) * 2f * spread + (28f * age * age).dp.toPx()
        val al = (1f - age / life) * min(1f, age * 12f) * fade
        if (i % 3 == 0) glow(Offset(x, y), (3f + k[4] * 5f).dp.toPx(), sparkColor, 0.95f * al)
        else drawPetal(petal, Offset(x, y), (4.5f + k[4] * 6f).dp.toPx(), k[5] * 360f + age * 200f, petalColors[i % 4].copy(alpha = al))
    }
}

/** Sparks drifting off the ring for as long as it is open. */
private fun DrawScope.embers(t: Float, at: Offset, ring: Float, s: List<FloatArray>, fade: Float) {
    val open = FoxTeleport.ease(t, 0.2f, 0.9f) * fade
    for (i in 0 until 16) {
        val k = s[i]
        val p = (t * (0.18f + k[1] * 0.2f) + k[2]) % 1f
        val ang = (k[3] * 2f * PI + t * 0.12f).toFloat()
        val r = ring / 2f * (1f + p * 0.34f)
        val x = at.x + r * kotlin.math.cos(ang)
        val y = at.y + r * sin(ang) - p * 14.dp.toPx()
        glow(Offset(x, y), (2.5f + k[4] * 3f).dp.toPx(), sparkColor, sin(p * PI.toFloat()) * 0.9f * open)
    }
}
