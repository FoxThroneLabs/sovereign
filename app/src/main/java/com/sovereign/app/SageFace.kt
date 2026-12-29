package com.sovereign.app

import androidx.compose.ui.graphics.Color

/**
 * Sage's face. Sage is a fixed character: every user gets the same Sage and the
 * avatar never changes (no picker, no upload, no theme swap). Only the expression
 * changes, and it is driven by what the user just said to Sage — Sage's face reacts
 * to the user's message (founder's rule, Dec 28, 2026; design by Anon).
 */
internal enum class SageFace(val resId: Int, val glow: Color) {
    DEFAULT(R.drawable.sage_default, Color(0xFFF97316)),
    THINKING(R.drawable.sage_thinking, Color(0xFF5096FF)),
    PLEASED(R.drawable.sage_pleased, Color(0xFF4ADE80)),
    WARNING(R.drawable.sage_warning, Color(0xFFEF4444)),
    SECRETIVE(R.drawable.sage_secretive, Color(0xFFA855F7)),
    SLEEPY(R.drawable.sage_sleepy, Color(0xFF6E78BE))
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
