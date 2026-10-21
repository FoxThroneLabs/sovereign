package com.sovereign.app

import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.sp
import java.util.Locale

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
    "Anon? That's the fox behind this whole app — Sovereign's creator. " +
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
