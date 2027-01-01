package com.sovereign.app

/**
 * The egg-hunt doors — PRESENTATION ONLY, safe to publish.
 *
 * This file no longer holds any answers. It lists the fifteen doors with
 * their titles, trigger thresholds (tap counts, gestures) and hollow-door
 * lines, so the hunt's screens render on the phone. It does NOT say which
 * door is the real egg and carries no typed secrets — those live only in
 * the worker, which judges every attempt (see [BetaHuntRemote]).
 *
 * January 2027 set: "The Turning Year" (setId beta-2027-01). This file
 * replaced the December 2026 set in place — a new month is a new build
 * with a new set, never a rotation engine. Most January triggers are
 * bespoke state machines in JanuaryEggTriggers.kt (rhythm taps, grouped
 * knocks, paced taps, a cross-visit tally, an idle stare, the Foxgate
 * ghost); the taps values here serve the generic counters and the book.
 * The two typed doors (year-one, midnight) appear with no tap/gesture
 * trigger: they are reached by typing in the store search and the
 * terminal, and that typed text is judged by the worker.
 */
object BetaHuntKeyData {

    val bundledDoors: List<BetaEggCandidate> = listOf(
        // Bespoke trigger: rhythm taps on the Events hunt countdown card.
        BetaEggCandidate(
            id = "the-countdown", title = "The Countdown", accent = 0xFFF472B6,
            wrongLine = "The count falls, and falls, and finds nothing hiding in it. Hollow."
        ),
        // Bespoke trigger: long-press, release, long-press again on the Home mascot.
        BetaEggCandidate(
            id = "auld-lang-syne", title = "Auld Lang Syne",
            wrongLine = "An old friend, greeted twice, holding nothing. Hollow."
        ),
        // Bespoke trigger: idle a full minute on the Roadmap; scrolling cancels.
        BetaEggCandidate(
            id = "the-ball-drop", title = "The Ball Drop", accent = 0xFF38BDF8,
            wrongLine = "It fell. It landed. There was nothing inside but the fall. Hollow.",
            headerTitle = "v2 Roadmap"
        ),
        // Bespoke trigger: one tap on the Home mascot, then touch nothing for 10s.
        BetaEggCandidate(
            id = "fireworks", title = "Fireworks", accent = 0xFFFBBF24,
            wrongLine = "A bright burst over the house, and nothing fell but light. Hollow."
        ),
        // Bespoke trigger: nine knocks on the Vault lock, in two groups — four, a breath, five.
        BetaEggCandidate(
            id = "first-footing", title = "First Footing", accent = 0xFF4ADE80,
            wrongLine = "The guest knocked like family and was let into an empty room. Hollow."
        ),
        // Bespoke trigger: six taps on the Settings fox, the seventh a long-press.
        BetaEggCandidate(
            id = "baby-new-year", title = "Baby New Year", accent = 0xFFF472B6,
            wrongLine = "Seven greetings, and the small fox brought out no egg. Hollow."
        ),
        // Header door: five taps on the Spirit Link header, only 00:00–00:15 local.
        BetaEggCandidate(
            id = "first-light", title = "First Light", accent = 0xFF38BDF8,
            wrongLine = "Dawn came, looked in, and found this door empty. Hollow.",
            headerTitle = "SPIRIT LINK", taps = 5
        ),
        // Bespoke trigger: Foxgate — open, close, open again, then hold the fox.
        // The one haunted door; its scene is the jump scare in JanuaryEggScenes.kt.
        BetaEggCandidate(
            id = "last-years-ghost", title = "Last Year's Ghost", accent = 0xFFFF2A6D,
            wrongLine = "She was here. She is gone. The room she left is hollow."
        ),
        // Header door: twelve taps on the Modules header at a bell's pace.
        BetaEggCandidate(
            id = "twelve-grapes", title = "Twelve Grapes", accent = 0xFFA78BFA,
            wrongLine = "Twelve bells, twelve grapes, and the thirteenth thing — an egg — missing. Hollow.",
            headerTitle = "MODULES", taps = 12
        ),
        // Header door: seven taps on the Throne header across two visits, kept for an hour.
        BetaEggCandidate(
            id = "the-toast", title = "The Toast", accent = 0xFFA78BFA,
            wrongLine = "The glass was raised, the tally kept, the cupboard bare. Hollow.",
            headerTitle = "THRONE", taps = 7
        ),
        // Header door: six taps on the Tools header, then stay in the room six seconds.
        BetaEggCandidate(
            id = "the-resolution", title = "The Resolution", accent = 0xFF4ADE80,
            wrongLine = "The fist closed on nothing at all. Hollow.",
            headerTitle = "TOOLS", taps = 6
        ),
        // Bespoke trigger: the Riddlebook margin sequence (see JanuaryEggTriggers).
        BetaEggCandidate(
            id = "the-fresh-page", title = "The Fresh Page", accent = 0xFFB8543F,
            wrongLine = "A blank page, honestly blank. No egg written on it. Hollow.", taps = 5
        ),
        // Bespoke trigger: hold the doors-left counter on the hunt card through three pulses.
        BetaEggCandidate(
            id = "midnight-ledger", title = "Midnight Ledger", accent = 0xFFFBBF24,
            wrongLine = "The record shows this door opened, and what was inside was nothing. Hollow."
        ),
        // Typed door, judged by the worker (reached via the store search).
        BetaEggCandidate(
            id = "year-one", title = "Year One", accent = 0xFFEF4444,
            wrongLine = "The store searched its first year and found no egg on the shelf. Hollow."
        ),
        // Typed door, judged by the worker (reached via the Foxlink Terminal).
        BetaEggCandidate(
            id = "midnight", title = "Midnight", accent = 0xFFA78BFA,
            wrongLine = "The hour spoke, and the word it carried was not an egg. Hollow."
        )
    )

    // January's decoy scenes are the doors' own art and lore fragments
    // (JanuaryEggScenes.kt), routed by door id — no December scare-family
    // styles. The ghost door's scare is bespoke, not a style.
    val bundledScareStyles: Map<String, String> = emptyMap()
}
