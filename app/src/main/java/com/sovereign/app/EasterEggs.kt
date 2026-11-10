package com.sovereign.app

import android.speech.tts.TextToSpeech
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Sovereign easter eggs — decided 2026-10-21, built the same night.
 *
 * EGG 1 — The Winking Fox: drop [WinkingFoxEgg] into the Settings tab's
 * About card. Seven taps wake the fox (toast + the line). Seven more
 * (14 total) and the fox speaks the line out loud. Nobody finds it unless
 * they go tapping the mascot like it owes them money.
 *
 * EGG 2 — Sage's Secret: [sovereignEggReply] intercepts one exact question
 * before any provider is called. Hook (one line, top of SageAI.askSage's
 * withContext block):
 *     sovereignEggReply(prompt)?.let { return@withContext it }
 * Asking Sage "who is Anon?" answers locally with the lore — no API key,
 * no network, works in airplane mode, which is exactly how a secret
 * should behave.
 */

// ---------------------------------------------------------------------------
// Egg 2 — Sage's Secret
// ---------------------------------------------------------------------------

private const val ANON_LORE =
    "Anon? That's the fox behind this whole app — Sovereign's co-founder. " +
    "Legend (his legend, he wrote it himself) says Prince Anon is a " +
    "World-Sovereign whose soul houses an entire Divine Court — but " +
    "around here he's just the one who got tired of phones telling " +
    "their owners what to do, and built this toolkit instead. Every " +
    "\"your phone, your rules\" in this app? That's him talking. " +
    "You found his secret. 🦊"

fun sovereignEggReply(prompt: String): String? {
    val normalized = prompt.lowercase().trim().trimEnd('?', '!', '.')
    return when (normalized) {
        "who is anon", "who's anon", "whos anon", "who is prince anon" -> ANON_LORE
        else -> null
    }
}

// ---------------------------------------------------------------------------
// Egg 1 — The Winking Fox
// ---------------------------------------------------------------------------

private const val FOX_LINE = "Your phone, your rules. — A."

@Composable
fun WinkingFoxEgg(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var taps by remember { mutableIntStateOf(0) }
    var awakened by remember { mutableStateOf(false) }

    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
            }
        }
        tts = engine
        onDispose { engine.shutdown() }
    }

    val scale by animateFloatAsState(
        targetValue = if (awakened) 1.3f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "foxScale"
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (awakened) "😉🦊" else "🦊",
            fontSize = 64.sp,
            modifier = Modifier
                .scale(scale)
                .clickable {
                    taps++
                    when {
                        taps == 7 -> {
                            awakened = true
                            Toast.makeText(context, FOX_LINE, Toast.LENGTH_LONG).show()
                        }
                        taps > 7 && taps % 7 == 0 -> {
                            tts?.speak(FOX_LINE, TextToSpeech.QUEUE_FLUSH, null, "fox-egg")
                            Toast.makeText(context, "The fox speaks.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
        )
        if (awakened) {
            Text(
                text = FOX_LINE,
                fontStyle = FontStyle.Italic
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// EASTER EGGS TRIO — decided 2026-10-24
//   Egg A: Court Summons — 9 taps on the Home mascot
//   Egg B: Lineage Erasure — long-press the Home mascot
//   Egg C: Sleeping Fox — Idle View, 3 AM hour only
// (Imports merged into the file header 2026-10-24 — Kotlin imports are
// only legal at the top of the file.)
// ═══════════════════════════════════════════════════════════════════════════

// ---------------------------------------------------------------------------
// Eggs A + B — The Mascot: Court Summons (9 taps) & Lineage Erasure (long-press)
// Hook: the Home header fox Image becomes MascotEggs(rooted = rootGood).
// Taps decay after 3 s idle so the count means "nine deliberate taps".
// ---------------------------------------------------------------------------

private const val COURT_VERDICT_ROOTED =
    "The Divine Court has reviewed this device and finds it SOVEREINED — " +
    "ruled by its owner, as is right and proper. The Court approves. ⚖️🦊"

private const val COURT_VERDICT_UNROOTED =
    "The Divine Court has reviewed this device and finds it RULED BY OTHERS. " +
    "The fox is disappointed. The Court adjourns in disgust. ⚖️"

private const val ERASURE_LINE = "Target held no legacies worth erasing."

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MascotEggs(rooted: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    var taps by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableStateOf(0L) }
    var courtInSession by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.combinedClickable(
            onClick = {
                val now = System.currentTimeMillis()
                taps = if (now - lastTapMs > 3000L) 1 else taps + 1
                lastTapMs = now
                if (taps >= 9) {
                    taps = 0
                    courtInSession = true
                }
            },
            onLongClick = {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                erasing = true
            }
        ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.fox_logo),
            contentDescription = "Sovereign Fox Logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }

    if (courtInSession) {
        AlertDialog(
            onDismissRequest = { courtInSession = false },
            title = { Text("⚖️ THE DIVINE COURT CONVENES") },
            text = { Text(if (rooted) COURT_VERDICT_ROOTED else COURT_VERDICT_UNROOTED) },
            confirmButton = {
                TextButton(onClick = { courtInSession = false }) { Text("Adjourn") }
            }
        )
    }

    if (erasing) {
        Dialog(
            onDismissRequest = { },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            LaunchedEffect(Unit) {
                delay(1700)
                erasing = false
                Toast.makeText(context, ERASURE_LINE, Toast.LENGTH_LONG).show()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "LINEAGE ERASURE",
                    color = Color(0xFFFF2A6D),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Egg C — The Sleeping Fox: shows only while Idle View has hidden the UI
// AND the local hour is 3 AM. Hook: rendered before the main scaffold's
// AnimatedVisibility under `if (!uiVisible)`.
// ---------------------------------------------------------------------------

@Composable
fun SleepingFoxIdleEgg() {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    if (hour != 3) return
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        Toast.makeText(
            context,
            "Even sovereigns rest. The Court reconvenes at dawn.",
            Toast.LENGTH_LONG
        ).show()
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "🦊💤", fontSize = 72.sp)
            Text(
                text = "The Court is in recess.",
                color = Color.White.copy(alpha = 0.75f),
                fontStyle = FontStyle.Italic,
                fontSize = 15.sp
            )
        }
    }
}
