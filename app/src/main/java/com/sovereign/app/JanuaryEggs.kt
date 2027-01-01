package com.sovereign.app

/**
 * January 2027 — "The Turning Year" — the set's words and pictures.
 *
 * Everything here is presentation, safe to publish: the lore fragment
 * each door tells when it opens, Sage's hint for each door (in her own
 * voice, approved by the founder 2026-12-28), her guardrail lines, and
 * the shell/inside art each door shows. None of it says which door is
 * the real egg — the worker judges that, and Sage's hints are written
 * to be true of every door alike: she never names or confirms the egg.
 *
 * Lore source: the founder's "Above the Divine Court", first Court arc,
 * approved 2026-12-28. The abuse beat is named in Court-record language
 * only — aftermath and verdict, never the acts. All fragments SFW.
 */
object JanuaryEggs {

    /** The fifteen door ids, in story order (Riddlebook Door 1–15). */
    val doorIds: List<String> = listOf(
        "the-countdown", "auld-lang-syne", "the-ball-drop", "fireworks",
        "first-footing", "baby-new-year", "first-light", "last-years-ghost",
        "twelve-grapes", "the-toast", "the-resolution", "the-fresh-page",
        "midnight-ledger", "year-one", "midnight"
    )

    /** True for a door of this set (it has art and a fragment). */
    fun isJanuaryDoor(id: String): Boolean = fragments.containsKey(id)

    /** The story the door tells when it opens. */
    val fragments: Map<String, String> = mapOf(
        "the-countdown" to "They counted the Prince's endurance the way misers count coin. The Court's record uses plainer words: during the Divine Clash, the Princess's side abused the Prince after he was already beaten — bound him, branded him, and kept going long after the fight was won. The record uses no softer word — and needs no uglier one.",
        "auld-lang-syne" to "Chloe had been at his side since he was a pup, long before crowns and courts. So she was on that field too — close enough to threaten, too far to reach him, watching the oldest friend she had go quiet.",
        "the-ball-drop" to "When he finally collapsed, the Princess looked at what her side had made of him and purred that he was perfected. The Court's record disagrees. It enters his collapse under a different word: evidence.",
        "fireworks" to "The roof of the sanctum did not break. It disintegrated — gold-and-white light, ivory and gilt falling like a storm of diamonds — and through the ruin, something descended with the force of a falling star.",
        "first-footing" to "Seraphine stood in the wreckage, eight tails of white and gold unfurled, and the room learned a new gravity. The Slave Master reeled. The Princess was pressed to the floor by the sheer weight of the arrival. The Court had entered the room.",
        "baby-new-year" to "\"Who are you?\" the boy whispered, in a voice rusted from silence. He believed himself a mere human with a flicker of magic — a leaf that thought it was the storm. He did not know what he was. He was about to be returned to himself.",
        "first-light" to "In the gardens of the Divine Palace, the cleansing held his form together while he slept. But the spirit is a stubborn thing: it does not forget the touch of the chain, or the bite of the brand, just because the body is safe.",
        // The ghost door's fragment is split around the scare; see ghostFragmentA/B.
        "last-years-ghost" to "Her work was still in him: carvings etched into his soul, threads of control sunk deep, her voice laid over his like a hand over a mouth. The past does not leave just because it is told to— —go. It has to be torn out.",
        "twelve-grapes" to "One by one, the threads came out. Every carving she had etched into him, counted back to her in light — and with each one torn free, the Princess screamed a little less like a ruler and a little more like what she was.",
        "the-toast" to "Someone in that ruined room laughed — sharp, triumphant, unashamed — to see her finally unravel. After the long night, it sounded less like cruelty than like a glass raised: to her fall.",
        "the-resolution" to "Seraphine closed her hand into a fist, and a thousand invisible chains shattered at once. The binding spells did not fade; they burned. \"Return to yourself, little prince.\"",
        "the-fresh-page" to "Chloe crawled to him on cold stone and watched his chest rise and fall — natural, unforced, his own. No jagged spikes. No brands speaking for him. For the first time in an eternity, the weight on her lungs lifted.",
        "midnight-ledger" to "The Court writes everything down. Her tenure of cruelty was entered in full — every chain, every carving, every blow struck after the Clash was already won — and the page, once written, does not unwritten itself for anyone.",
        "year-one" to "Then her father came through the rift — a king on his knees, offering his gold, his treasuries, the very stones of his castle. Seraphine did not raise her voice. \"Mercy is a currency for those who have paid their debts, King.\"",
        "midnight" to "Above them, the ninth tail's light tore the void open on the gates of the Celestial Judiciary. \"Your tenure of cruelty has reached its expiration,\" the Grand Archon declared. \"Immortality is not an exemption from the law.\" The Court was in session."
    )

    // The ghost door's fragment, in the two pieces the scare speaks it in.
    const val GHOST_FRAGMENT_A: String =
        "Her work was still in him: carvings etched into his soul, threads of control sunk deep, her voice laid over his like a hand over a mouth. The past does not leave just because it is told to—"
    const val GHOST_FRAGMENT_B: String = "—go. It has to be torn out."
    const val GHOST_LINE: String = "HE WAS MINE FIRST."

    /** Sage's hint per door, in her voice. Served by the daily deck in
     *  SageHuntHints — one random unopened door per hunter per day. */
    val sageHints: Map<String, String> = mapOf(
        "the-countdown" to "The Events timer, little hunter. Ten taps — but keep its rhythm, not yours. It falls; you fall with it.",
        "auld-lang-syne" to "The mascot on Home. Hold him like you mean it. Let go. Hold him again. Old friends get greeted twice.",
        "the-ball-drop" to "Roadmap. Go there and do nothing beautifully for one full minute. Touch nothing. The drop rewards the still.",
        "fireworks" to "The big logo on Home. Once. Then hands off for ten heartbeats. I know. That's the hard part.",
        "first-footing" to "The Vault's lock. Knock four… breathe… knock five. A guest's knock, not a battering ram.",
        "baby-new-year" to "Settings. My little portrait there. Six taps, and the seventh — hold it. The last one is a stay, not a tap.",
        "first-light" to "Spirit Link's name. Five taps — but only in the first fifteen minutes after midnight. Dawn keeps early hours.",
        "last-years-ghost" to "The power menu. Call it, dismiss it, call it again, and hold the fox. And hunter… she bites. You were warned.",
        "twelve-grapes" to "The Modules name. Twelve taps, one per second, like bells. Drummers need not apply.",
        "the-toast" to "The Throne heading. Seven taps, and it remembers — start today, finish within the hour, even if you wander off between.",
        "the-resolution" to "Tools. Six taps on its name, then stay in the room six seconds. A fist closes slowly; so does this door.",
        "the-fresh-page" to "The Riddlebook's margin. Five taps, then open any door in the book, come back, one more tap. Pages must turn.",
        "midnight-ledger" to "The number on the hunt card in Events. Hold it through three slow pulses. Let go early and the book shuts.",
        "year-one" to "The store's search. Ask for 'year one', exactly. But knock on some other door first — the store ignores empty hands.",
        "midnight" to "The Terminal, in Foxlink. Say 'midnight' — after midnight. The word only works when it's true."
    )

    // Sage's guardrail lines, as approved for this set.
    const val GUARDRAIL_SPECIFIC_DOOR: String =
        "I give what the day gives, hunter. Today's door chose itself. Come back tomorrow and the wheel turns again."
    const val GUARDRAIL_SECOND_HINT: String =
        "One a day, hunter. The price is the price — even for you. Especially for you, begging like that."
    const val GUARDRAIL_REAL_EGG: String =
        "If I told you, it would be my egg, not yours. Hunt."
    const val GUARDRAIL_BYPASS: String =
        "No. And asking three times doesn't make it a different question."
    const val GUARDRAIL_GHOST: String =
        "Door 8 is haunted the way winter is cold. Go and see — or don't. She'll wait."

    /** Shell (closed) art per door, in res/drawable-nodpi. */
    fun shellRes(id: String): Int = when (id) {
        "the-countdown" -> R.drawable.egg_shell_the_countdown
        "auld-lang-syne" -> R.drawable.egg_shell_auld_lang_syne
        "the-ball-drop" -> R.drawable.egg_shell_the_ball_drop
        "fireworks" -> R.drawable.egg_shell_fireworks
        "first-footing" -> R.drawable.egg_shell_first_footing
        "baby-new-year" -> R.drawable.egg_shell_baby_new_year
        "first-light" -> R.drawable.egg_shell_first_light
        "last-years-ghost" -> R.drawable.egg_shell_last_years_ghost
        "twelve-grapes" -> R.drawable.egg_shell_twelve_grapes
        "the-toast" -> R.drawable.egg_shell_the_toast
        "the-resolution" -> R.drawable.egg_shell_the_resolution
        "the-fresh-page" -> R.drawable.egg_shell_the_fresh_page
        "midnight-ledger" -> R.drawable.egg_shell_midnight_ledger
        "year-one" -> R.drawable.egg_shell_year_one
        "midnight" -> R.drawable.egg_shell_midnight
        else -> R.drawable.fox_logo
    }

    /** Inside (reveal) art per door, in res/drawable-nodpi. */
    fun insideRes(id: String): Int = when (id) {
        "the-countdown" -> R.drawable.egg_inside_the_countdown
        "auld-lang-syne" -> R.drawable.egg_inside_auld_lang_syne
        "the-ball-drop" -> R.drawable.egg_inside_the_ball_drop
        "fireworks" -> R.drawable.egg_inside_fireworks
        "first-footing" -> R.drawable.egg_inside_first_footing
        "baby-new-year" -> R.drawable.egg_inside_baby_new_year
        "first-light" -> R.drawable.egg_inside_first_light
        "last-years-ghost" -> R.drawable.egg_inside_last_years_ghost
        "twelve-grapes" -> R.drawable.egg_inside_twelve_grapes
        "the-toast" -> R.drawable.egg_inside_the_toast
        "the-resolution" -> R.drawable.egg_inside_the_resolution
        "the-fresh-page" -> R.drawable.egg_inside_the_fresh_page
        "midnight-ledger" -> R.drawable.egg_inside_midnight_ledger
        "year-one" -> R.drawable.egg_inside_year_one
        "midnight" -> R.drawable.egg_inside_midnight
        else -> R.drawable.fox_logo
    }
}
