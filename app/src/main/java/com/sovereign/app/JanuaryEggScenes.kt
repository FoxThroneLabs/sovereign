package com.sovereign.app

import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * January 2027 — "The Turning Year" — the doors' scenes.
 *
 * December's decoys played code-drawn scenes around the fox logo.
 * January's doors carry their own art (the founder-approved pack:
 * a shell and an inside for every door), so a found decoy opens its
 * shell onto its inside scene and tells its lore fragment — the story
 * is the reward for knocking, win or lose. The real egg still gets
 * December's win scene and the claim flow; the worker's verdict
 * decides, here as everywhere.
 *
 * Door 8 is the exception, per the founder's approved scare spec: the
 * one haunted door, with the set's only sound and only vibration.
 * Every other scene in this file stays silent, like December's.
 */

private val JanBlack = Color(0xFF070505)
private val JanGold = Color(0xFFFBBF24)
private val JanCream = Color(0xFFF5E9D3)

private fun janPhase(p: Float, start: Float, end: Float): Float =
    ((p - start) / (end - start)).coerceIn(0f, 1f)

private fun janEaseOut(t: Float): Float = 1f - (1f - t).pow(3)

/** Full-screen stage: tap anywhere to leave, never a trap. */
@Composable
private fun JanuaryStage(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(JanBlack)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            content()
            Text(
                text = "✕",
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

/**
 * A January decoy, opened: the shell gives way to the inside scene,
 * the Court's fragment is read out, and the hollow stamp falls —
 * December's shape, with this set's own art and words.
 */
@Composable
fun JanuaryDoorScene(candidate: BetaEggCandidate, onDismiss: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(3400, easing = LinearEasing))
    }
    val p = progress.value
    val shellOut = janPhase(p, 0.10f, 0.42f)   // the shell opens
    val insideIn = janPhase(p, 0.30f, 0.62f)   // the inside scene lands
    val words = janPhase(p, 0.55f, 0.80f)      // the fragment is read
    val stamp = janPhase(p, 0.80f, 0.92f)      // the verdict falls
    val accent = Color(candidate.accent)
    val fragment = JanuaryEggs.fragments[candidate.id] ?: ""

    JanuaryStage(onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(64.dp))
            Text(
                text = candidate.title.uppercase(),
                color = Color.White.copy(alpha = 0.55f),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                letterSpacing = 3.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier.height(300.dp).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (insideIn < 1f) {
                    Image(
                        painter = painterResource(id = JanuaryEggs.shellRes(candidate.id)),
                        contentDescription = candidate.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(300.dp)
                            .scale(1f - 0.25f * janEaseOut(shellOut))
                            .alpha(1f - janEaseOut(shellOut))
                    )
                }
                if (insideIn > 0f) {
                    Image(
                        painter = painterResource(id = JanuaryEggs.insideRes(candidate.id)),
                        contentDescription = candidate.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(300.dp)
                            .scale(0.80f + 0.20f * janEaseOut(insideIn))
                            .alpha(janEaseOut(insideIn))
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    )
                }
                if (stamp > 0f) {
                    Text(
                        text = "HOLLOW DOOR",
                        color = accent,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = (-6).dp)
                            .rotate(-5f)
                            .scale(1.9f - 0.9f * janEaseOut(stamp))
                            .alpha(janEaseOut(stamp))
                            .background(JanBlack.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                            .border(2.dp, accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = fragment,
                color = JanCream.copy(alpha = 0.92f * janEaseOut(words)),
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = autoTranslated(candidate.wrongLine),
                color = Color.White.copy(alpha = 0.60f * janEaseOut(stamp)),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "TAP ANYWHERE TO RETURN",
                color = Color.White.copy(alpha = 0.40f * janPhase(p, 0.88f, 1f)),
                fontSize = 11.sp,
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(36.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Door 8 — LAST YEAR'S GHOST. The one jump scare, built exactly to the
// founder's approved spec (2026-12-28): the menu dims like closing but
// doesn't — the fragment types, stops mid-word — ONE flicker — black
// silence — her face slams in with ONE low sound hit and ONE vibration
// — "HE WAS MINE FIRST." — the face cracks with golden fractures and
// breaks into light — the fragment completes — the door stamps found.
// Guardrails: no fake crash or error imagery, a single flicker (never
// a strobe), tap anywhere skips, and the full scare plays once per
// hunter; replays show the fragment only.
// ---------------------------------------------------------------------------

private object GhostPhases {
    const val REPLAY = -1
    const val DIM = 0
    const val TYPE_A = 1
    const val FLICKER = 2
    const val SILENCE = 3
    const val SLAM = 4
    const val LINE = 5
    const val CRACK = 6
    const val TYPE_B = 7
    const val FOUND = 8
}

@Composable
fun GhostScareScene(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var phase by remember {
        mutableIntStateOf(
            if (JanuaryGhost.scareSeen(context)) GhostPhases.REPLAY else GhostPhases.DIM
        )
    }
    var typedA by remember { mutableIntStateOf(0) }
    var typedB by remember { mutableIntStateOf(0) }
    val shake = remember { Animatable(0f) }
    val crack = remember { Animatable(0f) }

    fun skip() {
        if (phase == GhostPhases.FOUND || phase == GhostPhases.REPLAY) {
            onDismiss()
        } else {
            JanuaryGhost.markScareSeen(context)
            typedA = JanuaryEggs.GHOST_FRAGMENT_A.length
            typedB = JanuaryEggs.GHOST_FRAGMENT_B.length
            phase = GhostPhases.FOUND
        }
    }

    LaunchedEffect(phase) {
        when (phase) {
            GhostPhases.DIM -> {
                delay(700)
                phase = GhostPhases.TYPE_A
            }
            GhostPhases.TYPE_A -> {
                val n = JanuaryEggs.GHOST_FRAGMENT_A.length
                var i = 0
                while (i <= n) {
                    typedA = i
                    i++
                    delay(34)
                }
                delay(450) // the sentence hangs, unfinished
                phase = GhostPhases.FLICKER
            }
            GhostPhases.FLICKER -> {
                delay(110) // one flicker — a single frame of light, never a strobe
                phase = GhostPhases.SILENCE
            }
            GhostPhases.SILENCE -> {
                delay(1500) // black, and nothing at all
                phase = GhostPhases.SLAM
            }
            GhostPhases.SLAM -> {
                JanuaryGhost.markScareSeen(context)
                playScareHit(context)
                shake.snapTo(0f)
                shake.animateTo(1f, tween(280, easing = LinearEasing))
                phase = GhostPhases.LINE
            }
            GhostPhases.LINE -> {
                delay(1200)
                crack.snapTo(0f)
                phase = GhostPhases.CRACK
            }
            GhostPhases.CRACK -> {
                crack.animateTo(1f, tween(1100, easing = LinearEasing))
                phase = GhostPhases.TYPE_B
            }
            GhostPhases.TYPE_B -> {
                val n = JanuaryEggs.GHOST_FRAGMENT_B.length
                var i = 0
                while (i <= n) {
                    typedB = i
                    i++
                    delay(40)
                }
                delay(500)
                phase = GhostPhases.FOUND
            }
        }
    }

    Dialog(
        onDismissRequest = { skip() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { skip() }
                )
        ) {
            when {
                phase == GhostPhases.REPLAY -> {
                    // Replays: the fragment only. She does not come back.
                    Column(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = JanuaryEggs.GHOST_FRAGMENT_A + " " + JanuaryEggs.GHOST_FRAGMENT_B,
                            color = JanCream,
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "TAP ANYWHERE TO RETURN",
                            color = Color.White.copy(alpha = 0.40f),
                            fontSize = 11.sp,
                            letterSpacing = 2.sp
                        )
                        Spacer(Modifier.height(36.dp))
                    }
                }
                phase == GhostPhases.FLICKER -> {
                    Box(Modifier.fillMaxSize().background(Color(0xFFDDD6C8)))
                }
                phase >= GhostPhases.SLAM -> {
                    val crackP = crack.value
                    val shakeOff = if (phase == GhostPhases.SLAM || phase == GhostPhases.LINE) {
                        sin(shake.value * 44f) * 13f * (1f - shake.value)
                    } else 0f
                    // Her face, full-screen in one frame — no fade, no warning.
                    Image(
                        painter = painterResource(id = R.drawable.egg_ghost_portrait),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(x = shakeOff.dp, y = (shakeOff * 0.6f).dp)
                            .alpha(1f - janEaseOut(janPhase(crackP, 0.55f, 1f)))
                    )
                    // Golden fractures race out from her face as she breaks.
                    if (crackP > 0f) {
                        Canvas(Modifier.fillMaxSize()) {
                            val c = Offset(size.width * 0.5f, size.height * 0.42f)
                            val ends = listOf(
                                Offset(0f, 0f), Offset(size.width * 0.4f, 0f),
                                Offset(size.width, size.height * 0.1f), Offset(size.width, size.height * 0.7f),
                                Offset(size.width * 0.7f, size.height), Offset(size.width * 0.2f, size.height),
                                Offset(0f, size.height * 0.75f), Offset(0f, size.height * 0.2f)
                            )
                            ends.forEachIndexed { i, end ->
                                val t = janEaseOut(janPhase(crackP, i * 0.06f, 0.6f + i * 0.06f))
                                if (t <= 0f) return@forEachIndexed
                                drawLine(
                                    color = JanGold.copy(alpha = 0.9f),
                                    start = c,
                                    end = Offset(
                                        c.x + (end.x - c.x) * t,
                                        c.y + (end.y - c.y) * t
                                    ),
                                    strokeWidth = 2.5f
                                )
                            }
                        }
                        // …and breaks into light.
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        JanGold.copy(alpha = 0.55f * janPhase(crackP, 0.6f, 1f)),
                                        Color(0xFFF5E9D3).copy(alpha = 0.30f * janPhase(crackP, 0.6f, 1f)),
                                        Color.Transparent
                                    )
                                )
                            )
                        )
                    }
                    if (phase == GhostPhases.LINE || phase == GhostPhases.CRACK) {
                        Text(
                            text = JanuaryEggs.GHOST_LINE,
                            color = Color(0xFFFF2A6D),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 3.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 90.dp)
                                .background(JanBlack.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                                .border(2.dp, Color(0xFFFF2A6D), RoundedCornerShape(6.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    if (phase >= GhostPhases.TYPE_B) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = JanuaryEggs.GHOST_FRAGMENT_A + " " +
                                    JanuaryEggs.GHOST_FRAGMENT_B.take(typedB),
                                color = JanCream,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                textAlign = TextAlign.Center
                            )
                            if (phase == GhostPhases.FOUND) {
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = "FOUND",
                                    color = JanGold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 3.sp,
                                    modifier = Modifier
                                        .rotate(-5f)
                                        .background(JanBlack.copy(alpha = 0.88f), RoundedCornerShape(4.dp))
                                        .border(2.dp, JanGold, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = "TAP ANYWHERE TO RETURN",
                                    color = Color.White.copy(alpha = 0.40f),
                                    fontSize = 11.sp,
                                    letterSpacing = 2.sp
                                )
                            }
                        }
                    }
                }
                phase == GhostPhases.SILENCE -> {
                    // Black, and nothing at all.
                    Box(Modifier.fillMaxSize().background(Color.Black))
                }
                phase >= GhostPhases.TYPE_A -> {
                    // The fragment, typing itself out on black — until it stops.
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = JanuaryEggs.GHOST_FRAGMENT_A.take(typedA),
                            color = JanCream.copy(alpha = 0.92f),
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                else -> {
                    // DIM: the menu darkens like it is closing. It isn't.
                    Box(Modifier.fillMaxSize().background(Color.Black))
                }
            }
        }
    }
}

/** The scare's one sound and one vibration, fired together at the slam.
 *  The founder lifted December's visual-only rule for this door only. */
private fun playScareHit(context: Context) {
    try {
        val mp = MediaPlayer.create(context, R.raw.egg_scare_hit)
        mp?.setOnCompletionListener { it.release() }
        mp?.start()
    } catch (e: Exception) {
        // A silent scare is still a scare; never let audio break the door.
    }
    try {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager)
                .defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE))
    } catch (e: Exception) {
        // Same: the slam lands either way.
    }
}
