package com.sovereign.app

import android.animation.ValueAnimator
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** How Sage holds his head: [x] and [y] in parts of his size, [turn] in degrees. */
internal data class SagePose(val scale: Float, val turn: Float, val x: Float, val y: Float) {
    fun toward(o: SagePose, k: Float) =
        SagePose(scale + (o.scale - scale) * k, turn + (o.turn - turn) * k, x + (o.x - x) * k, y + (o.y - y) * k)
}

internal object SageMoves {
    /** Seconds one face takes to become the next. */
    const val CHANGE = 0.35f

    /** The pose [t] seconds after this face came up; [busy] while Sage works on an answer. */
    fun pose(face: SageFace, t: Float, busy: Boolean): SagePose {
        val breath = 1f + 0.018f * sin(t * 2.4f)
        return when (face) {
            SageFace.THINKING ->
                if (busy) SagePose(breath, 5f * sin(t * 1.9f), 0f, -0.015f * sin(t * 2f))
                else SagePose(breath, 1.5f * sin(t * 1.3f), 0f, 0f)
            SageFace.SECRETIVE -> {
                val k = min(1f, t / 0.6f)
                SagePose(breath + 0.10f * k, -6f * k + 2f * sin(t * 1.5f), 0.045f * sin(t * 1.3f), 0.02f * k)
            }
            SageFace.WARNING -> SagePose(breath + 0.04f, 0f, 0.055f * exp(-1.6f * t) * sin(t * 38f), 0f)
            SageFace.PLEASED -> SagePose(breath + 0.03f, 3f * exp(-0.3f * t) * sin(t * 5f), 0f, -0.07f * exp(-0.5f * t) * abs(sin(t * 4.2f)))
            SageFace.SLEEPY -> {
                val k = min(1f, t / 1.8f)
                SagePose(breath - 0.02f, 7f * k + 1.5f * sin(t * 1.2f), 0f, 0.05f * k)
            }
            SageFace.DEFAULT -> SagePose(breath, 1.5f * sin(t * 1.3f), 0f, -0.02f * sin(t * 2f))
        }
    }
}

/** Seconds since this came on screen, about 30 times a second; stays 0 when the phone's animations are off. */
@Composable
internal fun rememberSageClock(): () -> Float {
    var now by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val first = withFrameNanos { it }
        while (true) {
            withFrameNanos { now = (it - first) / 1_000_000_000f }
            delay(24)
        }
    }
    return { now }
}

/** The one Sage above the chat: always the same Sage, moving and changing his face with what the user says. */
@Composable
internal fun LivingSage(face: SageFace, busy: Boolean, size: Dp, named: Boolean, modifier: Modifier = Modifier) {
    val clock = rememberSageClock()
    // The face before this one and when each came up, so that one pose flows into the next.
    var now by remember { mutableStateOf(face to busy) }
    var before by remember { mutableStateOf(face to busy) }
    var nowAt by remember { mutableFloatStateOf(0f) }
    var beforeAt by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(face, busy) {
        if (now != face to busy) {
            before = now; beforeAt = nowAt
            now = face to busy; nowAt = clock()
        }
    }
    fun pose(): SagePose {
        val t = clock()
        val to = SageMoves.pose(now.first, t - nowAt, now.second)
        val k = (t - nowAt) / SageMoves.CHANGE
        return if (k >= 1f || before == now) to else SageMoves.pose(before.first, t - beforeAt, before.second).toward(to, k)
    }

    val glow by animateColorAsState(face.glow, tween(350), label = "sage glow")
    val measurer = rememberTextMeasurer()
    Box(modifier.width(size * 1.8f).height(size + 14.dp), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier.size(size)
                // Moved while drawing, not as a layer: a moving layer tells every accessibility
                // service 30 times a second that the screen changed.
                .drawWithContent {
                    val p = pose()
                    val r = this.size.width / 2 * (1.34f + 0.05f * sin(clock() * 3f))
                    withTransform({
                        translate(p.x * this@drawWithContent.size.width, p.y * this@drawWithContent.size.height)
                        rotate(p.turn)
                        scale(p.scale)
                    }) {
                        drawCircle(Brush.radialGradient(0.70f to glow.copy(alpha = 0.75f), 1f to Color.Transparent, center = center, radius = r), r)
                        this@drawWithContent.drawContent()
                    }
                }
                .clip(CircleShape).background(Color(0xFF101014)).border(2.dp, glow, CircleShape)
        ) {
            Crossfade(face, animationSpec = tween(350), label = "sage face") {
                Image(painterResource(it.resId), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        if (face == SageFace.SLEEPY) Canvas(Modifier.size(size)) {
            val t = clock() - nowAt
            for (i in 0..2) {
                val p = (t * 0.6f + i / 3f) % 1f
                if (t > 0.5f) drawText(
                    measurer, "z",
                    topLeft = Offset(this.size.width * (0.88f + 0.18f * p), this.size.height * (0.30f - 0.38f * p)),
                    style = TextStyle(color = Color(0xFFBEC8FF).copy(alpha = 1f - p), fontSize = (12 + 3 * i).sp, fontWeight = FontWeight.Bold)
                )
            }
        }
        if (named) Text(
            "Sage", color = Color(0xFFF0F0F5), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.BottomCenter).clip(CircleShape).background(Color(0xFF1C1C26)).padding(horizontal = 12.dp, vertical = 3.dp)
        )
    }
}
