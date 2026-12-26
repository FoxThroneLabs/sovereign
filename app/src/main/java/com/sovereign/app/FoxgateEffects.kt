package com.sovereign.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Each Foxgate design's own moving background, drawn behind the buttons (full screen)
 * and, small, in its Designs tab preview. One effect per design, so no two look alike:
 *
 *  SAKURA   Kitsune       five-petal blossoms falling and turning, torii-red flares
 *  SPARKLE  Vulpine Pink  twinkling four-point sparkles and a glossy glint sweeping past
 *  EMBERS   Throne Room   gold embers rising and a slow crown pulse from the centre
 *  SMOKE    Midnight Den  slow smoke wisps drifting up over glowing coals
 *  RAYS     First Light   soft light rays from the top corner and warm floating dust
 *  AURORA   Aurora        northern-lights ribbons waving, faint stars behind
 *
 * [particleScale] shrinks the particles for the small preview; [alpha] fades the whole
 * effect in and out with the Foxgate's opening animation.
 */
enum class FoxgateEffect { SAKURA, SPARKLE, EMBERS, SMOKE, RAYS, AURORA }

@Composable
internal fun FoxgateAmbient(
    effect: FoxgateEffect,
    accent: Color,
    secondary: Color,
    ring: Color,
    alpha: Float = 1f,
    particleScale: Float = 1f,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    // Seconds since shown, from the frame clock: smooth and never jumps back.
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { time.floatValue = (it - start) / 1_000_000_000f }
    }
    // Fixed random values per particle, so each keeps its own lane, speed and size.
    val seeds = remember(effect) {
        val r = java.util.Random(effect.ordinal * 31L + 7L)
        List(48) { FloatArray(6) { r.nextFloat() } }
    }
    Canvas(modifier = modifier) {
        val t = time.floatValue
        val a = alpha.coerceIn(0f, 1f)
        val u = density * particleScale
        when (effect) {
            FoxgateEffect.SAKURA -> sakura(t, seeds, accent, secondary, a, u)
            FoxgateEffect.SPARKLE -> sparkle(t, seeds, accent, secondary, a, u)
            FoxgateEffect.EMBERS -> embers(t, seeds, accent, ring, a, u)
            FoxgateEffect.SMOKE -> smoke(t, seeds, accent, secondary, a, u)
            FoxgateEffect.RAYS -> rays(t, seeds, secondary, ring, a, u)
            FoxgateEffect.AURORA -> aurora(t, seeds, accent, secondary, a, u)
        }
    }
}

private const val TAU = (2 * PI).toFloat()

/** 0..1 position along a looping lane, [speed] lanes per second plus a per-particle offset. */
private fun loop(t: Float, speed: Float, offset: Float): Float = ((t * speed + offset) % 1f + 1f) % 1f

private fun DrawScope.sakura(t: Float, s: List<FloatArray>, accent: Color, petal: Color, a: Float, u: Float) {
    // Torii-red flares: soft glows that swell and fade at fixed spots.
    for (i in 0 until 4) {
        val k = s[40 + i]
        val glow = max(0f, sin(t * (0.35f + k[2] * 0.3f) + k[3] * TAU)).let { it * it * it }
        if (glow <= 0.01f) continue
        val c = Offset(k[0] * size.width, (0.15f + k[1] * 0.7f) * size.height)
        val r = (90f + k[4] * 70f) * u
        drawCircle(
            brush = Brush.radialGradient(listOf(accent.copy(alpha = 0.38f * glow * a), Color.Transparent), c, r),
            radius = r, center = c
        )
    }
    // Five-petal blossoms falling, swaying and turning.
    for (i in 0 until 14) {
        val k = s[i]
        val p = loop(t, 0.045f + k[1] * 0.05f, k[2])
        val w = (7f + k[3] * 7f) * u
        val y = -w * 3 + p * (size.height + w * 6)
        val x = k[0] * size.width + sin(p * TAU * (1 + k[4])) * 30f * u
        val turn = t * (40f + k[5] * 60f) * (if (k[4] > 0.5f) 1f else -1f)
        val alpha = (0.55f + 0.35f * k[3]) * a
        rotate(turn, pivot = Offset(x, y)) {
            for (j in 0 until 5) {
                rotate(j * 72f, pivot = Offset(x, y)) {
                    drawOval(petal.copy(alpha = alpha), Offset(x - w * 0.32f, y - w), Size(w * 0.64f, w))
                }
            }
            drawCircle(accent.copy(alpha = alpha), radius = w * 0.22f, center = Offset(x, y))
        }
    }
}

private fun DrawScope.sparkle(t: Float, s: List<FloatArray>, accent: Color, soft: Color, a: Float, u: Float) {
    // Glossy glint: a pale band sweeping corner to corner every few seconds.
    val sweep = loop(t, 1f / 5.5f, 0f)
    if (sweep < 0.45f) {
        val g = sweep / 0.45f
        val cx = -size.width * 0.5f + g * size.width * 2f
        val band = 70f * u
        rotate(-28f, pivot = Offset(cx, size.height / 2f)) {
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.14f * a), Color.Transparent),
                    startX = cx - band, endX = cx + band
                ),
                topLeft = Offset(cx - band, -size.height), size = Size(band * 2, size.height * 3)
            )
        }
    }
    // Four-point sparkles twinkling on and off in place.
    for (i in 0 until 26) {
        val k = s[i]
        val tw = max(0f, sin(t * (1.6f + k[1] * 2.2f) + k[2] * TAU))
        if (tw <= 0.02f) continue
        val c = Offset(k[0] * size.width, k[3] * size.height)
        val r = (5f + k[4] * 9f) * u * tw
        val col = (if (k[5] > 0.5f) soft else Color.White).copy(alpha = 0.85f * tw * a)
        val star = Path().apply {
            moveTo(c.x, c.y - r); lineTo(c.x + r * 0.22f, c.y - r * 0.22f)
            lineTo(c.x + r, c.y); lineTo(c.x + r * 0.22f, c.y + r * 0.22f)
            lineTo(c.x, c.y + r); lineTo(c.x - r * 0.22f, c.y + r * 0.22f)
            lineTo(c.x - r, c.y); lineTo(c.x - r * 0.22f, c.y - r * 0.22f); close()
        }
        drawPath(star, col)
        drawCircle(accent.copy(alpha = 0.25f * tw * a), radius = r * 0.9f, center = c)
    }
}

private fun DrawScope.embers(t: Float, s: List<FloatArray>, accent: Color, gold: Color, a: Float, u: Float) {
    // Crown pulse: two slow rings widening out from the centre and fading.
    val centre = Offset(size.width / 2f, size.height / 2f)
    for (j in 0 until 2) {
        val p = loop(t, 1f / 4.5f, j * 0.5f)
        val r = (60f + p * 190f) * u
        drawCircle(gold.copy(alpha = (1f - p) * 0.35f * a), radius = r, center = centre,
            style = Stroke(width = (3f - 2f * p) * u))
    }
    // Gold embers rising from the bottom, flickering.
    for (i in 0 until 32) {
        val k = s[i]
        val p = loop(t, 0.05f + k[1] * 0.07f, k[2])
        val y = size.height + 10f * u - p * (size.height + 20f * u)
        val x = k[0] * size.width + sin(t * (0.8f + k[4]) + k[3] * TAU) * 14f * u
        val flick = 0.55f + 0.45f * sin(t * (6f + k[5] * 6f) + k[3] * TAU)
        val fade = if (p > 0.8f) (1f - p) / 0.2f else 1f
        val r = (1.6f + k[3] * 2.4f) * u
        val col = if (k[5] > 0.65f) accent else gold
        drawCircle(col.copy(alpha = 0.25f * flick * fade * a), radius = r * 3f, center = Offset(x, y))
        drawCircle(col.copy(alpha = 0.9f * flick * fade * a), radius = r, center = Offset(x, y))
    }
}

private fun DrawScope.smoke(t: Float, s: List<FloatArray>, coal: Color, haze: Color, a: Float, u: Float) {
    // Glowing coals along the bottom, breathing slowly.
    for (i in 0 until 10) {
        val k = s[30 + i]
        val glow = 0.45f + 0.55f * sin(t * (0.6f + k[1] * 0.8f) + k[2] * TAU)
        val c = Offset(k[0] * size.width, size.height * (0.84f + k[3] * 0.14f))
        val r = (2.2f + k[4] * 2.5f) * u
        drawCircle(
            brush = Brush.radialGradient(listOf(coal.copy(alpha = 0.45f * glow * a), Color.Transparent), c, r * 7f),
            radius = r * 7f, center = c
        )
        drawCircle(coal.copy(alpha = 0.95f * glow * a), radius = r, center = c)
    }
    // Smoke wisps: big soft puffs drifting up and sideways, thinning out as they rise.
    for (i in 0 until 8) {
        val k = s[i]
        val p = loop(t, 0.018f + k[1] * 0.02f, k[2])
        val r = (70f + k[3] * 90f) * u * (0.7f + p * 0.6f)
        val y = size.height * 1.05f - p * size.height * 1.3f
        val x = k[0] * size.width + sin(t * 0.25f + k[4] * TAU) * 50f * u
        val fade = sin(p * PI.toFloat())
        drawCircle(
            brush = Brush.radialGradient(listOf(haze.copy(alpha = 0.22f * fade * a), Color.Transparent), Offset(x, y), r),
            radius = r, center = Offset(x, y)
        )
    }
}

private fun DrawScope.rays(t: Float, s: List<FloatArray>, peach: Color, amber: Color, a: Float, u: Float) {
    // Soft light rays fanning from the top-left corner, swaying a little.
    val origin = Offset(-size.width * 0.12f, -size.height * 0.08f)
    val len = size.width + size.height
    for (i in 0 until 6) {
        val k = s[i]
        val ang = (18f + i * 11f + sin(t * 0.3f + k[0] * TAU) * 3f) * (PI.toFloat() / 180f)
        val half = (2.2f + k[1] * 2.5f) * (PI.toFloat() / 180f)
        val path = Path().apply {
            moveTo(origin.x, origin.y)
            lineTo(origin.x + cos(ang - half) * len, origin.y + sin(ang - half) * len)
            lineTo(origin.x + cos(ang + half) * len, origin.y + sin(ang + half) * len)
            close()
        }
        val strength = 0.10f + 0.08f * (0.5f + 0.5f * sin(t * (0.4f + k[2] * 0.4f) + k[3] * TAU))
        drawPath(path, Brush.radialGradient(listOf(amber.copy(alpha = strength * a), Color.Transparent), origin, len * 0.9f))
    }
    // Warm dust floating lazily in the light.
    for (i in 0 until 30) {
        val k = s[10 + (i % 38)]
        val x = (k[0] * size.width + sin(t * (0.15f + k[1] * 0.2f) + k[2] * TAU) * 40f * u + size.width) % size.width
        val y = (k[3] * size.height + cos(t * (0.12f + k[4] * 0.2f) + k[5] * TAU) * 30f * u - t * 6f * u * (0.5f + k[1]) + size.height * 10f) % size.height
        val tw = 0.5f + 0.5f * sin(t * (1f + k[4]) + k[0] * TAU)
        drawCircle(peach.copy(alpha = (0.35f + 0.45f * tw) * a), radius = (1.3f + k[5] * 1.6f) * u, center = Offset(x, y))
    }
}

private fun DrawScope.aurora(t: Float, s: List<FloatArray>, teal: Color, green: Color, a: Float, u: Float) {
    // Faint stars behind.
    for (i in 0 until 36) {
        val k = s[i]
        val tw = 0.35f + 0.65f * max(0f, sin(t * (0.7f + k[1] * 1.3f) + k[2] * TAU))
        drawCircle(Color.White.copy(alpha = 0.35f * tw * a), radius = (0.8f + k[3] * 1.0f) * u,
            center = Offset(k[0] * size.width, k[4] * size.height * 0.85f))
    }
    // Three ribbons waving across the upper half, each a band that fades downward.
    val colours = listOf(teal, green, teal.copy(red = 0.35f))
    for (j in 0 until 3) {
        val k = s[44 + j]
        val baseY = size.height * (0.16f + j * 0.12f)
        val amp = (30f + k[0] * 30f) * u
        val thick = (60f + k[1] * 50f) * u
        val freq = (1.2f + k[2]) * TAU / size.width
        val speed = 0.35f + k[3] * 0.3f
        val top = Path()
        val steps = 40
        for (n in 0..steps) {
            val x = size.width * n / steps
            val y = baseY + sin(x * freq + t * speed + k[4] * TAU) * amp + sin(x * freq * 2.3f - t * speed * 0.7f) * amp * 0.3f
            if (n == 0) top.moveTo(x, y) else top.lineTo(x, y)
        }
        for (n in steps downTo 0) {
            val x = size.width * n / steps
            val y = baseY + thick + sin(x * freq + t * speed + k[4] * TAU + 0.6f) * amp * 0.8f
            top.lineTo(x, y)
        }
        top.close()
        val sway = 0.75f + 0.25f * sin(t * 0.5f + j)
        drawPath(
            top,
            Brush.verticalGradient(
                listOf(colours[j].copy(alpha = 0.30f * sway * a), colours[(j + 1) % 3].copy(alpha = 0.12f * sway * a), Color.Transparent),
                startY = baseY - amp, endY = baseY + thick + amp
            )
        )
    }
}
