package com.sovereign.app

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Animated scenes for the Dec 10 beta hunt (15 doors, one real egg; see BetaEggHunt.kt). V1 was plain AlertDialogs and
 * the founder rejected it the same day ("we should add some animations
 * too"), so each egg is now a short full-screen scene built around the
 * real nine-tailed fox art ([R.drawable.fox_logo]).
 *
 * House rules for every scene: roughly three seconds of choreography,
 * tap anywhere (or the X, or Back) to leave at any moment, no sound, no
 * strobe, no jump scare, and nothing touches the network, a shell, or
 * app state. When the choreography ends the scene settles into a still
 * reward card with a slow ember drift instead of kicking the player out.
 */

private val EggBlack = Color(0xFF070505)
private val EggEmber = Color(0xFFF97316)
private val EggGold = Color(0xFFFBBF24)
private val EggCream = Color(0xFFF5E9D3)
private val EggTerminalGreen = Color(0xFF4ADE80)

/** 0..1 progress of the slice [start]..[end] of a master timeline. */
private fun phase(p: Float, start: Float, end: Float): Float =
    ((p - start) / (end - start)).coerceIn(0f, 1f)

private fun easeOut(t: Float): Float = 1f - (1f - t).pow(3)

/** Ease-out that overshoots past 1 and settles, for pops and landings. */
private fun overshoot(t: Float): Float {
    val c = 1.70158f
    val u = t - 1f
    return 1f + (c + 1f) * u * u * u + c * u * u
}

/** Master timeline for one scene, plus a slow forever-loop for embers. */
@Composable
private fun rememberEggTimeline(durationMs: Int): Pair<Float, Float> {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMs, easing = LinearEasing))
    }
    val loop = rememberInfiniteTransition(label = "eggEmbers")
    val drift by loop.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart),
        label = "emberDrift"
    )
    return progress.value to drift
}

/** Full-screen stage: tap anywhere or the X to dismiss, never a trap. */
@Composable
private fun EggStage(background: Color, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(background)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            content()
            Text(
                text = stringResource(R.string.str),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 36.dp, end = 20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun TapHint(alpha: Float, color: Color = Color.White) {
    Text(
        text = stringResource(R.string.tap_anywhere_to_return),
        color = color.copy(alpha = 0.45f * alpha),
        fontSize = 11.sp,
        letterSpacing = 2.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}

/** Deterministic rising embers; [drift] loops 0..1, [strength] fades them. */
private fun DrawScope.drawEmbers(drift: Float, strength: Float, count: Int = 34) {
    if (strength <= 0f) return
    for (i in 0 until count) {
        val seed = (i * 37 % 100) / 100f
        val seed2 = (i * 53 % 100) / 100f
        val cycle = (drift + seed) % 1f
        val x = size.width * (0.06f + 0.88f * seed2) +
            sin((cycle * 4f + seed * 6f) * PI.toFloat()) * 14f
        val y = size.height * (1.02f - cycle * 1.05f)
        val fade = sin(cycle * PI.toFloat()).coerceIn(0f, 1f)
        drawCircle(
            color = (if (i % 3 == 0) EggGold else EggEmber)
                .copy(alpha = 0.75f * fade * strength),
            radius = 2f + seed * 4f,
            center = Offset(x, y)
        )
    }
}

/** One burst of sparks flying out of [center] as [t] goes 0..1. */
private fun DrawScope.drawSparkBurst(center: Offset, t: Float, reach: Float) {
    if (t <= 0f || t >= 1f) return
    val e = easeOut(t)
    for (i in 0 until 28) {
        val angle = (i / 28f) * 2f * PI.toFloat() + (i % 5) * 0.11f
        val dist = reach * e * (0.55f + (i * 29 % 50) / 100f)
        val head = Offset(
            center.x + cos(angle) * dist,
            center.y + sin(angle) * dist + t * t * 60f
        )
        val tail = Offset(
            center.x + cos(angle) * dist * 0.82f,
            center.y + sin(angle) * dist * 0.82f + t * t * 48f
        )
        drawLine(
            color = (if (i % 3 == 0) EggGold else EggEmber).copy(alpha = 1f - t),
            start = tail,
            end = head,
            strokeWidth = 4f,
            cap = StrokeCap.Round
        )
    }
}

// ---------------------------------------------------------------------------
// 1. THE TERMINAL FOX — the shell refuses, the tails unfurl anyway.
// ---------------------------------------------------------------------------

@Composable
fun TerminalFoxEggScene(onDismiss: () -> Unit, claimNext: Boolean = true) {
    val (p, drift) = rememberEggTimeline(3400)

    // Typed boot sequence: characters land one by one over the first third.
    val script = listOf(
        "$ fox",
        tr(R.string.egg_shell_command_refused_this_one_is),
        tr(R.string.egg_unfurling_tails_9_9),
        tr(R.string.egg_sovereign_detected)
    )
    val totalChars = script.sumOf { it.length }
    var budget = (phase(p, 0.02f, 0.38f) * totalChars).toInt()
    val typed = script.map { line ->
        val shown = line.take(budget.coerceAtLeast(0))
        budget -= line.length
        shown
    }
    val cursorOn = (p * 14).toInt() % 2 == 0

    val reveal = phase(p, 0.30f, 0.62f)
    val settle = overshoot(reveal)
    // A brief signal glitch while he materializes — a few pixels, no strobe.
    val glitch = if (reveal in 0.05f..0.8f) sin(p * 90f) * 5f * (1f - reveal) else 0f
    val verdict = phase(p, 0.66f, 0.82f)

    EggStage(EggBlack, onDismiss) {
        Canvas(Modifier.fillMaxSize()) {
            // Scanlines.
            var y = 0f
            while (y < size.height) {
                drawLine(
                    Color.White.copy(alpha = 0.035f),
                    Offset(0f, y), Offset(size.width, y), strokeWidth = 2f
                )
                y += 9f
            }
            // Ember halo behind the fox, breathing slowly once he lands.
            val glow = easeOut(reveal) * (0.85f + 0.15f * sin(drift * 2f * PI.toFloat()))
            if (glow > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            EggEmber.copy(alpha = 0.38f * glow),
                            EggEmber.copy(alpha = 0.10f * glow),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height * 0.52f),
                        radius = size.width * 0.62f
                    ),
                    radius = size.width * 0.62f,
                    center = Offset(size.width / 2f, size.height * 0.52f)
                )
            }
            drawEmbers(drift, easeOut(reveal))
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(64.dp))
            Column(Modifier.fillMaxWidth().height(118.dp)) {
                val lastTyped = typed.indexOfLast { it.isNotEmpty() }
                typed.forEachIndexed { index, line ->
                    if (line.isNotEmpty()) {
                        Text(
                            text = line + if (index == lastTyped && cursorOn) "▋" else "",
                            color = if (index == 0) EggGold else EggTerminalGreen,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.fox_logo),
                    contentDescription = tr(R.string.egg_the_nine_tailed_terminal_fox),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(290.dp)
                        .offset(x = glitch.dp, y = ((1f - easeOut(reveal)) * 36f).dp)
                        .scale(0.72f + 0.28f * settle)
                        .alpha(easeOut(reveal))
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            1.dp,
                            EggEmber.copy(alpha = 0.55f * easeOut(reveal)),
                            RoundedCornerShape(18.dp)
                        )
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .alpha(easeOut(verdict))
                    .offset(y = ((1f - easeOut(verdict)) * 18f).dp)
            ) {
                Text(
                    text = " ${BetaEggBoardRules.REAL_EGG_HEADLINE} ",
                    color = EggGold,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .background(EggBlack.copy(alpha = 0.88f), RoundedCornerShape(6.dp))
                        .border(2.dp, EggGold, RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = BetaEggBoardRules.REAL_EGG_LINE,
                    color = EggCream,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.nine_tails_zero_backdoors),
                    color = EggCream,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (claimNext) BetaEggBoardRules.REAL_EGG_CLAIM_NEXT
                        else BetaEggBoardRules.REAL_EGG_ALREADY_FOUND,
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(16.dp))
                        Spacer(Modifier.height(36.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 2. THE MARGIN FOX — paw prints walk the page, then the author looks up.
// ---------------------------------------------------------------------------

/** A single ink paw: one pad, four toes. */
private fun DrawScope.drawPaw(center: Offset, scale: Float, angleDeg: Float, color: Color) {
    translate(center.x, center.y) {
        rotate(angleDeg, Offset.Zero) {
            drawOval(
                color = color,
                topLeft = Offset(-13f * scale, -4f * scale),
                size = Size(26f * scale, 20f * scale)
            )
            val toes = listOf(
                Offset(-19f, -14f), Offset(-7f, -21f),
                Offset(6f, -21f), Offset(18f, -14f)
            )
            toes.forEach { toe ->
                drawOval(
                    color = color,
                    topLeft = Offset((toe.x - 5f) * scale, (toe.y - 7f) * scale),
                    size = Size(10f * scale, 14f * scale)
                )
            }
        }
    }
}

@Composable
fun MarginFoxEggScene(onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3600)
    val parchment = Color(0xFFE9D8AE)
    val ink = Color(0xFF4A3220)

    val walk = phase(p, 0.04f, 0.52f)          // paws cross the page
    val peek = phase(p, 0.46f, 0.74f)          // the plate slides in
    val caption = phase(p, 0.76f, 0.90f)
    val pawCount = 9

    EggStage(Color(0xFF171009), onDismiss) {
        // The page itself, slightly crooked like it was left open.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 44.dp)
                .rotate(-1.2f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFF2E3BC), parchment, Color(0xFFDCC491))
                    )
                )
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // Ruled lines and a red margin the fox refuses to respect.
                var y = size.height * 0.10f
                while (y < size.height * 0.96f) {
                    drawLine(
                        ink.copy(alpha = 0.14f),
                        Offset(size.width * 0.05f, y),
                        Offset(size.width * 0.95f, y),
                        strokeWidth = 2f
                    )
                    y += size.height * 0.052f
                }
                drawLine(
                    Color(0xFFB8543F).copy(alpha = 0.5f),
                    Offset(size.width * 0.14f, 0f),
                    Offset(size.width * 0.14f, size.height),
                    strokeWidth = 3f
                )

                // Paw prints amble up the margin, alternating feet, each
                // one stamping in a touch larger than life before settling.
                for (i in 0 until pawCount) {
                    val stamp = phase(walk, i / pawCount.toFloat(), (i + 1.6f) / pawCount)
                    if (stamp <= 0f) continue
                    val t = i / (pawCount - 1f)
                    // Up the red margin only, so the trail never
                    // walks across the caption he is trying to read.
                    val x = size.width * 0.085f +
                        (if (i % 2 == 0) -18f else 18f)
                    val yPos = size.height * (0.90f - 0.62f * t)
                    drawPaw(
                        center = Offset(x, yPos),
                        scale = (1.5f - 0.5f * easeOut(stamp)) * 1.15f,
                        angleDeg = 4f + (if (i % 2 == 0) -9f else 9f),
                        color = ink.copy(alpha = 0.78f * easeOut(stamp))
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.the_riddlebook),
                    color = ink,
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.a_page_that_is_not_in_the_table_of_contents),
                    color = ink.copy(alpha = 0.65f),
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )

                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    // The illustration plate slides in from the page edge,
                    // tilts, and settles like it was pasted there by paw.
                    val e = overshoot(peek)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .offset(x = ((1f - easeOut(peek)) * 340f).dp)
                            .rotate(7f - 4.5f * e)
                            .alpha(if (peek > 0f) 1f else 0f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFFBF4DE))
                            .border(1.dp, ink.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .padding(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.fox_logo),
                            contentDescription = tr(R.string.egg_the_margin_fox_illustrated),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(252.dp).clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.fig_9_the_author_caught_in_his_own_margin),
                            color = ink.copy(alpha = 0.8f),
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.alpha(easeOut(caption))
                ) {
                    Text(
                        text = stringResource(R.string.a_hollow_door),
                        color = ink,
                        fontFamily = FontFamily.Serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.paw_prints_and_a_portrait_some_foxes_are_not_in),
                        color = ink.copy(alpha = 0.8f),
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(12.dp))
                TapHint(phase(p, 0.88f, 1f), color = ink)
            }
        }
        // A few embers drift over the desk the page is lying on.
        Canvas(Modifier.fillMaxSize()) { drawEmbers(drift, 0.35f, count = 16) }
    }
}

// ---------------------------------------------------------------------------
// 3. PACKAGE NOT FOUND — the catalog card cannot contain him.
// ---------------------------------------------------------------------------

@Composable
fun CatalogFoxEggScene(onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3400)

    val search = phase(p, 0.02f, 0.30f)   // card searches, then starts to shake
    val crack = phase(p, 0.30f, 0.46f)    // cracks race across it
    val burst = phase(p, 0.46f, 0.72f)    // he comes through
    val stamp = phase(p, 0.72f, 0.86f)    // the verdict stamps down

    // Shake grows while he is still inside, stops dead at the burst.
    val shakeAmp = if (burst > 0f) 0f else (search * 3f + crack * 9f)
    val shakeX = sin(p * 160f) * shakeAmp
    val shakeY = cos(p * 190f) * shakeAmp * 0.6f

    EggStage(EggBlack, onDismiss) {
        Canvas(Modifier.fillMaxSize()) {
            val glow = easeOut(burst) * (0.85f + 0.15f * sin(drift * 2f * PI.toFloat()))
            if (glow > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            EggEmber.copy(alpha = 0.36f * glow),
                            EggEmber.copy(alpha = 0.09f * glow),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height * 0.46f),
                        radius = size.width * 0.64f
                    ),
                    radius = size.width * 0.64f,
                    center = Offset(size.width / 2f, size.height * 0.46f)
                )
            }
            drawEmbers(drift, easeOut(burst))
            drawSparkBurst(
                center = Offset(size.width / 2f, size.height * 0.46f),
                t = phase(p, 0.46f, 0.78f),
                reach = size.width * 0.52f
            )
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(72.dp))
            Text(
                text = stringResource(R.string.searching_the_big_repos),
                color = Color.White.copy(alpha = 0.55f * (1f - burst)),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                letterSpacing = 3.sp
            )

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                // The fox, rising out of where the card used to be.
                if (burst > 0f) {
                    Image(
                        painter = painterResource(id = R.drawable.fox_logo),
                        contentDescription = tr(R.string.egg_the_nine_tailed_fox_unlisted),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(308.dp)
                            .offset(y = ((1f - easeOut(burst)) * 70f).dp)
                            .scale(0.35f + 0.65f * overshoot(burst))
                            .alpha(easeOut(phase(burst, 0f, 0.35f)))
                            .clip(RoundedCornerShape(18.dp))
                            .border(1.dp, EggEmber.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                    )
                }

                // The catalog card: searches, shakes, cracks, gives up.
                if (burst < 0.45f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(158.dp)
                            .offset(x = shakeX.dp, y = shakeY.dp)
                            .rotate(sin(p * 140f) * shakeAmp * 0.12f)
                            .scale(1f + 0.10f * easeOut(burst))
                            .alpha(1f - phase(burst, 0.05f, 0.45f))
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF1C1917))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                    ) {
                        Column(Modifier.padding(18.dp)) {
                            Text(
                                text = stringResource(R.string.nine_tails),
                                color = EggCream,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.v9_9_9_publisher_unknown_9_tails),
                                color = Color.White.copy(alpha = 0.5f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = when {
                                    crack > 0.4f -> tr(R.string.egg_f_droid_izzyondroid_containment)
                                    search > 0.6f -> tr(R.string.egg_f_droid_izzyondroid_wait)
                                    else -> tr(R.string.egg_checking_f_droid_izzyondroid_indexes)
                                },
                                color = if (crack > 0.4f) EggEmber
                                else Color.White.copy(alpha = 0.65f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                        // Cracks race out from the middle, glowing at the seams.
                        Canvas(Modifier.fillMaxSize()) {
                            if (crack <= 0f) return@Canvas
                            val c = Offset(size.width * 0.52f, size.height * 0.52f)
                            val ends = listOf(
                                Offset(0f, size.height * 0.08f),
                                Offset(size.width * 0.30f, 0f),
                                Offset(size.width * 0.72f, 0f),
                                Offset(size.width, size.height * 0.18f),
                                Offset(size.width, size.height * 0.86f),
                                Offset(size.width * 0.62f, size.height),
                                Offset(size.width * 0.18f, size.height),
                                Offset(0f, size.height * 0.78f)
                            )
                            ends.forEachIndexed { i, end ->
                                val t = easeOut(phase(crack, i * 0.05f, 0.55f + i * 0.05f))
                                if (t <= 0f) return@forEachIndexed
                                val path = Path().apply {
                                    moveTo(c.x, c.y)
                                    val steps = 5
                                    for (s in 1..steps) {
                                        val f = s / steps.toFloat() * t
                                        val wobble = if (s == steps) 0f
                                        else sin((i * 7 + s * 3).toFloat()) * 16f
                                        lineTo(
                                            c.x + (end.x - c.x) * f + wobble,
                                            c.y + (end.y - c.y) * f + wobble * 0.6f
                                        )
                                    }
                                }
                                drawPath(
                                    path,
                                    color = EggEmber.copy(alpha = 0.35f),
                                    style = Stroke(width = 7f, cap = StrokeCap.Round)
                                )
                                drawPath(
                                    path,
                                    color = EggGold,
                                    style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                                )
                            }
                        }
                    }
                }

                // The verdict, stamped crooked like every honest stamp.
                if (stamp > 0f) {
                    Text(
                        text = stringResource(R.string.package_not_found),
                        color = Color(0xFFEF4444),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = (-12).dp)
                            .rotate(-7f)
                            .scale(2.2f - 1.2f * easeOut(stamp))
                            .alpha(easeOut(stamp))
                            .background(EggBlack.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                            .border(2.dp, Color(0xFFEF4444), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.alpha(easeOut(phase(p, 0.78f, 0.92f)))
            ) {
                Text(
                    text = stringResource(R.string.hollow_door_this_one_installed_itself),
                    color = EggCream,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.nine_tails_is_not_in_f_droid_izzyondroid_or_anyo),
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(16.dp))
            TapHint(phase(p, 0.88f, 1f))
            Spacer(Modifier.height(36.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Shared decoy — the hollow door. Animated wrong feedback ONLY: no jump
// scare has been chosen yet (founder, 2026-12-10), so nothing lunges,
// strobes, screams, or vibrates. The door knocks, swings open, the fox
// peeks out and shakes his head, and the embers fizzle.
// ---------------------------------------------------------------------------

@Composable
fun DecoyEggScene(title: String, wrongLine: String, accent: Color, onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3000)
    val knock = phase(p, 0.02f, 0.26f)
    val swing = phase(p, 0.26f, 0.50f)
    val peek = phase(p, 0.42f, 0.66f)
    val verdict = phase(p, 0.70f, 0.86f)

    // Three polite knocks, then stillness. A door, not a haunted house.
    val doorShake = if (swing > 0f) 0f else sin(knock * 3f * 2f * PI.toFloat()) * 3f * (1f - knock * 0.4f)
    // The head-shake: slow, unmistakable "nope."
    val headShake = sin(phase(p, 0.58f, 0.86f) * 2.5f * 2f * PI.toFloat()) * 7f *
        (1f - phase(p, 0.78f, 0.92f))

    EggStage(EggBlack, onDismiss) {
        Canvas(Modifier.fillMaxSize()) {
            drawEmbers(drift, 0.45f * easeOut(peek), count = 18)
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(76.dp))
            Text(
                text = title.uppercase(),
                color = Color.White.copy(alpha = 0.55f),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                letterSpacing = 3.sp,
                textAlign = TextAlign.Center
            )
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                // Darkness behind the door, with the fox leaning into it.
                Box(
                    modifier = Modifier
                        .size(width = 218.dp, height = 330.dp)
                        .clip(RoundedCornerShape(topStart = 110.dp, topEnd = 110.dp))
                        .background(Color(0xFF0D0A08))
                        .border(
                            2.dp, accent.copy(alpha = 0.6f),
                            RoundedCornerShape(topStart = 110.dp, topEnd = 110.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (peek > 0f) {
                        Image(
                            painter = painterResource(id = R.drawable.fox_logo),
                            contentDescription = tr(R.string.egg_the_fox_shaking_his_head),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                // Taller/wider than the arch and
                                // cropped by the parent clip, so no
                                // empty black cap sits above a straight
                                // photo edge.
                                .size(width = 290.dp, height = 360.dp)
                                .offset(
                                    x = ((1f - easeOut(peek)) * 130f + headShake).dp
                                )
                                .alpha(easeOut(peek))
                        )
                    }
                }
                // The door itself: knocks in its frame, then swings inward
                // (foreshortened toward its hinge) and is gone.
                if (swing < 1f) {
                    Box(
                        modifier = Modifier
                            .size(width = 218.dp, height = 330.dp)
                            .offset(x = doorShake.dp)
                            .graphicsLayer {
                                scaleX = 1f - 0.94f * easeOut(swing)
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                alpha = 1f - phase(swing, 0.7f, 1f)
                            }
                            .clip(RoundedCornerShape(topStart = 110.dp, topEnd = 110.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFF3A2A1C), Color(0xFF54402A), Color(0xFF33251A))
                                )
                            )
                            .border(
                                2.dp, accent.copy(alpha = 0.75f),
                                RoundedCornerShape(topStart = 110.dp, topEnd = 110.dp)
                            )
                    ) {
                        // Planks and a ring handle.
                        Canvas(Modifier.fillMaxSize()) {
                            for (i in 1..3) {
                                val x = size.width * i / 4f
                                drawLine(
                                    Color.Black.copy(alpha = 0.45f),
                                    Offset(x, size.height * 0.06f),
                                    Offset(x, size.height),
                                    strokeWidth = 4f
                                )
                            }
                            drawCircle(
                                color = accent,
                                radius = 26f,
                                center = Offset(size.width * 0.82f, size.height * 0.54f),
                                style = Stroke(width = 7f)
                            )
                            drawCircle(
                                color = accent,
                                radius = 9f,
                                center = Offset(size.width * 0.82f, size.height * 0.47f)
                            )
                        }
                    }
                }
                if (verdict > 0f) {
                    Text(
                        text = stringResource(R.string.hollow_door),
                        color = accent,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = (-14).dp)
                            .rotate(-5f)
                            .scale(1.9f - 0.9f * easeOut(verdict))
                            .alpha(easeOut(verdict))
                            .background(EggBlack.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                            .border(2.dp, accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = wrongLine,
                color = Color.White.copy(alpha = 0.75f * easeOut(verdict)),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.s_14_hollow_doors_one_real_egg_keep_hunting),
                color = accent.copy(alpha = 0.85f * easeOut(verdict)),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            TapHint(phase(p, 0.88f, 1f))
            Spacer(Modifier.height(36.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Decoy scare families — founder picked the styles 2026-12-10, then cut
// fake error/crash the same hour ("ppl will actullt think something is
// wrong"), so there is NO crash, error screen, or meltdown anywhere in
// this build. Five families remain: over-tapped, peek-through
// (DecoyEggScene above + Margin), late-night, idle stare, and
// search/command (Catalog). Visual only: no audio, strobe, or vibration.
// ---------------------------------------------------------------------------

@Composable
private fun DecoyFrame(
    title: String, wrongLine: String, accent: Color, p: Float,
    onDismiss: () -> Unit, stage: @Composable () -> Unit
) {
    EggStage(EggBlack, onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(76.dp))
            Text(
                text = title.uppercase(), color = Color.White.copy(alpha = 0.55f),
                fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                letterSpacing = 3.sp, textAlign = TextAlign.Center
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { stage() }
            Text(
                text = wrongLine,
                color = Color.White.copy(alpha = 0.75f * easeOut(phase(p, 0.72f, 0.88f))),
                fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.s_14_hollow_doors_one_real_egg_keep_hunting),
                color = accent.copy(alpha = 0.85f * easeOut(phase(p, 0.72f, 0.88f))),
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            TapHint(phase(p, 0.88f, 1f))
            Spacer(Modifier.height(36.dp))
        }
    }
}

@Composable
private fun HollowStamp(accent: Color, t: Float, text: String = tr(R.string.hollow_door)) {
    if (t <= 0f) return
    Text(
        text = text, color = accent, fontFamily = FontFamily.Monospace,
        fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp,
        modifier = Modifier.rotate(-5f).scale(1.9f - 0.9f * easeOut(t))
            .alpha(easeOut(t)).background(EggBlack.copy(alpha = 0.88f), RoundedCornerShape(4.dp)).border(2.dp, accent, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

/** Over-tapped: the mascot wiggles harder and harder, then loses patience. */
@Composable
fun OverTappedEggScene(title: String, wrongLine: String, accent: Color, onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3200)
    val wiggle = phase(p, 0.02f, 0.44f)
    val snap = phase(p, 0.44f, 0.58f)
    DecoyFrame(title, wrongLine, accent, p, onDismiss) {
        Canvas(Modifier.fillMaxSize()) { drawEmbers(drift, easeOut(snap), count = 20) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (snap > 0f) tr(R.string.egg_taps_too_many) else "taps: ${(wiggle * 19).toInt() + 1}",
                color = accent, fontFamily = FontFamily.Monospace, fontSize = 13.sp
            )
            Spacer(Modifier.height(18.dp))
            Image(
                painter = painterResource(id = R.drawable.fox_logo),
                contentDescription = tr(R.string.egg_the_fox_out_of_patience),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(280.dp)
                    .offset(x = (sin(p * 70f) * 10f * wiggle * (1f - snap)).dp)
                    .rotate(sin(p * 55f) * 6f * wiggle * (1f - snap))
                    .scale(0.55f + 0.10f * wiggle + 0.45f * overshoot(snap))
                    .clip(RoundedCornerShape(18.dp))
                    .border(2.dp, accent.copy(alpha = 0.4f + 0.6f * snap), RoundedCornerShape(18.dp))
            )
            Spacer(Modifier.height(20.dp))
            if (snap > 0f) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.alpha(easeOut(phase(p, 0.52f, 0.68f)))
                        .clip(RoundedCornerShape(8.dp)).background(Color(0xFF1C1410))
                        .border(1.dp, accent, RoundedCornerShape(8.dp)).padding(14.dp)
                ) {
                    Text(stringResource(R.string.enough), color = accent,
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(stringResource(R.string.one_1_fox_tapped_past_reason_he_would_like_his_d),
                        color = Color.White.copy(alpha = 0.7f), fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(14.dp))
            HollowStamp(accent, phase(p, 0.74f, 0.88f))
        }
    }
}

/** Late-night: a shadow passes, eyes open, one of them winks. */
@Composable
fun LateNightEggScene(title: String, wrongLine: String, accent: Color, onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3600)
    val shadow = phase(p, 0.04f, 0.40f)
    val fox = phase(p, 0.40f, 0.68f)
    DecoyFrame(title, wrongLine, accent, p, onDismiss) {
        Canvas(Modifier.fillMaxSize()) {
            // Moon and a quiet field of stars.
            drawCircle(Color(0xFFF5E9D3).copy(alpha = 0.9f), radius = 44f,
                center = Offset(size.width * 0.82f, size.height * 0.10f))
            drawCircle(EggBlack, radius = 38f,
                center = Offset(size.width * 0.86f, size.height * 0.085f))
            for (i in 0 until 40) {
                val x = size.width * ((i * 37 % 100) / 100f)
                val y = size.height * ((i * 61 % 70) / 100f)
                val tw = 0.3f + 0.7f * (0.5f + 0.5f * sin(drift * 6f + i))
                drawCircle(Color.White.copy(alpha = 0.55f * tw), radius = 2.2f, center = Offset(x, y))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) {
                // His shadow crosses the moonlight before he does.
                Image(
                    painter = painterResource(id = R.drawable.fox_logo),
                    contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(280.dp)
                        .offset(x = (-190f + 380f * easeOut(shadow)).dp)
                        .alpha(0.28f * sin(shadow * PI.toFloat()).coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(18.dp))
                )
                if (fox > 0f) Image(
                    painter = painterResource(id = R.drawable.fox_logo),
                    contentDescription = tr(R.string.egg_the_fox_up_too_late),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(280.dp).alpha(easeOut(fox))
                        .scale(0.92f + 0.08f * easeOut(fox)).clip(RoundedCornerShape(18.dp))
                        .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                )
                // The wink: a dark eyelid line at the eye itself,
                // only while it closes. (Tour fix: the old gold oval
                // sat on his cheek and read as a blob, not a wink.)
                Canvas(Modifier.fillMaxSize()) {
                    val wink = phase(p, 0.72f, 0.88f)
                    val closed = sin(wink * PI.toFloat()).coerceIn(0f, 1f)
                    if (closed > 0.15f) {
                        val cx = size.width * 0.545f
                        val cy = size.height * 0.262f
                        val half = size.width * 0.028f
                        val lid = Path().apply {
                            moveTo(cx - half, cy)
                            quadraticTo(cx, cy + size.height * 0.014f * closed, cx + half, cy)
                        }
                        drawPath(
                            lid,
                            color = Color(0xFF1A1008).copy(alpha = 0.92f * closed),
                            style = Stroke(width = size.width * 0.012f, cap = StrokeCap.Round)
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.the_court_keeps_strange_hours),
                color = accent.copy(alpha = easeOut(fox)), fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic, fontSize = 14.sp)
            Spacer(Modifier.height(14.dp))
            HollowStamp(accent, phase(p, 0.80f, 0.92f))
        }
    }
}

/** Idle stare: he notices you stopped, blinks, turns, and pops forward. */
@Composable
fun IdleStareEggScene(title: String, wrongLine: String, accent: Color, onDismiss: () -> Unit) {
    val (p, drift) = rememberEggTimeline(3800)
    val notice = phase(p, 0.06f, 0.42f)
    val turn = phase(p, 0.42f, 0.64f)
    val pop = phase(p, 0.64f, 0.78f)
    DecoyFrame(title, wrongLine, accent, p, onDismiss) {
        Canvas(Modifier.fillMaxSize()) { drawEmbers(drift, easeOut(pop), count = 18) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when {
                    pop > 0f -> "…boo."
                    turn > 0f -> tr(R.string.egg_he_is_turning_around)
                    notice > 0.4f -> tr(R.string.egg_he_blinked)
                    else -> tr(R.string.egg_you_stopped_moving)
                },
                color = accent, fontFamily = FontFamily.Monospace, fontSize = 13.sp
            )
            Spacer(Modifier.height(20.dp))
            Image(
                painter = painterResource(id = R.drawable.fox_logo),
                contentDescription = tr(R.string.egg_the_fox_staring_back),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(290.dp)
                    .graphicsLayer {
                        // Slow turn toward the player, then the pop forward.
                        rotationY = -38f * (1f - easeOut(turn)) + 6f * sin(notice * 6f) * (1f - turn)
                        scaleX = 0.52f + 0.13f * easeOut(turn) + 0.40f * overshoot(pop)
                        scaleY = (0.52f + 0.13f * easeOut(turn) + 0.40f * overshoot(pop)) *
                            (if (phase(p, 0.30f, 0.38f) in 0.25f..0.75f) 0.96f else 1f)
                        cameraDistance = 14f * density
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .border(2.dp, accent.copy(alpha = 0.35f + 0.65f * pop), RoundedCornerShape(18.dp))
            )
            Spacer(Modifier.height(22.dp))
            HollowStamp(accent, phase(p, 0.80f, 0.92f))
        }
    }
}
