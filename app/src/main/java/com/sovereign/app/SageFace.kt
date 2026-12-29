package com.sovereign.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Sage's face. Sage is a fixed character: every user gets the same Sage and the
 * avatar never changes (no picker, no upload, no theme swap). Only the expression
 * moves, and it is driven by what the user just said to Sage — Sage's face reacts
 * to the user's message (founder's rule, Dec 28, 2026; design by Anon).
 */
internal enum class SageFace(val resId: Int) {
    DEFAULT(R.drawable.sage_default),
    THINKING(R.drawable.sage_thinking),
    PLEASED(R.drawable.sage_pleased),
    WARNING(R.drawable.sage_warning),
    SECRETIVE(R.drawable.sage_secretive),
    SLEEPY(R.drawable.sage_sleepy)
}

// Whole words, so that "show" is no "how" and a "backdoor" is no "door".
private fun words(vararg w: String) = Regex("\\b(?:" + w.joinToString("|") + ")\\b")
private val HUNT = words("eggs?", "hint(?:s|ed|ing)?", "riddles?", "clues?", "doors?", "hunt(?:s|er|ers|ing)?")
private val DANGER = words(
    "scam(?:s|mer|mers|med|ming)?", "phish\\w*", "malware", "virus(?:es)?", "delet(?:e|es|ed|ing)", "wip(?:e|es|ed|ing)",
    "(?:un)?brick(?:s|ed|ing)?", "dangerous", "unsafe"
)
private val GOOD = words("thank(?:s|you)?", "awesome", "great", "perfect", "it works", "it worked", "fixed it", "good news", "love it", "nice")
private val BED = words("good ?night", "bed", "bedtime", "sleepy", "tired")
private val QUESTION = words("what(?:'?s)?", "why", "how", "which", "when", "should i", "can you", "could you")

/** Pick Sage's expression from the user's own message. */
internal fun sageFaceFor(userText: String): SageFace {
    val t = userText.lowercase().replace('\u2019', '\'')
    return when {
        HUNT in t -> SageFace.SECRETIVE
        DANGER in t -> SageFace.WARNING
        GOOD in t -> SageFace.PLEASED
        BED in t -> SageFace.SLEEPY
        '?' in t || QUESTION in t -> SageFace.THINKING
        else -> SageFace.DEFAULT
    }
}

@Composable
internal fun SageFaceImage(face: SageFace, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(face.resId),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(CircleShape)
    )
}

/** The fixed Sage avatar (chat header): the same face for every user, never changeable. */
@Composable
internal fun SageAvatarImage(size: Dp = 32.dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.sage_avatar),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(CircleShape)
    )
}
