package com.sovereign.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Sage's side of the egg hunt — the founder's design, written on the
 * Events page long before it was built: "Sage trades in riddles: one
 * hint a day if you ask her, plainer as the month ages. She never
 * confirms a guess, and she never says real or decoy."
 *
 * How the trade works:
 *  - Ask Sage for a hunt hint (or a clue) and she serves ONE hint for
 *    the whole day: the Riddlebook entry for the day, read at the
 *    depth the month has earned — Whispers in the first stretch of
 *    the hunt month, Riddles in the middle, Nudges near the end.
 *  - The day's door is the same for every hunter (the day of the
 *    month picks it), so the trade can't be farmed by asking twice,
 *    and a second ask the same day is politely refused.
 *  - Ask her to confirm a guess — which door, real or decoy — and she
 *    refuses, in those words, every time. Refusals are free; they
 *    never spend the day's hint.
 *  - Everything she serves already lives in the Riddlebook (the beta
 *    pack on the hunt channel, the bundled pack elsewhere). She adds
 *    nothing the book doesn't say, so she can never leak which door
 *    is real — she doesn't know, and neither does this file.
 *
 * Hook (one line, top of SageAI.askSage's withContext block, right
 * after the Sage's Secret intercept):
 *     sageHuntReply(context, prompt)?.let { return@withContext it }
 */
object SageHuntHints {

    private const val PREF_LAST_DAY = "sage_hunt_hint_last_day"

    /** Depth by day of the hunt month: plainer as the month ages. */
    fun tierForDay(dayOfMonth: Int): HintTier = when {
        dayOfMonth <= 10 -> HintTier.WHISPER
        dayOfMonth <= 20 -> HintTier.RIDDLE
        else -> HintTier.NUDGE
    }

    private val CONFIRM_ASKS = listOf(
        "is the egg", "is it the real", "real or decoy", "real egg or",
        "did i find", "which door is", "is that door", "is door",
        "the real egg in", "is it behind", "am i right"
    )

    private val HINT_ASKS = listOf("hint", "clue", "stuck")

    private val HUNT_WORDS = listOf("egg", "door", "hunt", "riddle")

    fun reply(context: Context, prompt: String): String? {
        val p = prompt.lowercase().trim()
        if (HUNT_WORDS.none { it in p }) return null

        // Guess-confirmation asks: refused in her own words, always,
        // and never at the cost of the day's trade.
        if (CONFIRM_ASKS.any { it in p }) {
            return tr(R.string.sage_hunt_never_confirm)
        }
        if (HINT_ASKS.none { it in p }) return null

        val cal = Calendar.getInstance()
        val inHuntMonth =
            cal.get(Calendar.YEAR) == BetaEggBoardRules.HUNT_YEAR &&
                (cal.get(Calendar.MONTH) + 1) == BetaEggBoardRules.HUNT_MONTH
        if (!inHuntMonth) return tr(R.string.sage_hunt_closed)

        val pack = if (isBetaHuntChannel()) {
            RiddlebookPacks.betaBundled()
        } else {
            RiddlebookPacks.bundled()
        }
        if (pack == null || pack.entries.isEmpty()) return null

        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        if (prefs.getString(PREF_LAST_DAY, "") == today) {
            return tr(R.string.sage_hunt_already_traded)
        }

        val day = cal.get(Calendar.DAY_OF_MONTH)
        val entry = pack.entries[(day - 1) % pack.entries.size]
        val tier = tierForDay(day)
        prefs.edit().putString(PREF_LAST_DAY, today).apply()
        return tr(
            R.string.sage_hunt_serve,
            tier.label,
            entry.eggName,
            entry.textFor(tier)
        )
    }
}

/** The askSage hook; see [SageHuntHints]. */
fun sageHuntReply(context: Context, prompt: String): String? =
    SageHuntHints.reply(context, prompt)
