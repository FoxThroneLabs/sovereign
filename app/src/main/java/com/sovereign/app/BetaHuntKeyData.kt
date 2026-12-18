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
 * The two typed doors (terminal-fox, package-not-found) appear here with no
 * tap/gesture trigger: they are reached by typing in the terminal and the
 * catalog search, and that typed text is judged by the worker.
 */
object BetaHuntKeyData {

    val bundledDoors: List<BetaEggCandidate> = listOf(
        // Typed door, judged by the worker (reached via the terminal).
        BetaEggCandidate(
            id = "terminal-fox", title = "The Terminal Fox"
        ),
        BetaEggCandidate(
            id = "margin-fox", title = "The Margin Fox", accent = 0xFFB8543F,
            wrongLine = "Paw prints and a portrait. No egg in this margin.", taps = 5
        ),
        // Typed door, judged by the worker (reached via the catalog search).
        BetaEggCandidate(
            id = "package-not-found", title = "Package Not Found", accent = 0xFFEF4444,
            wrongLine = "Not in any catalog, and not the egg either."
        ),
        BetaEggCandidate(
            id = "vault-knock", title = "The Vault Knock", accent = 0xFFFBBF24,
            wrongLine = "Nine knocks on the Vault. It knocks back once, politely. Hollow.", taps = 9
        ),
        BetaEggCandidate(
            id = "winking-fox", title = "The Winking Fox",
            wrongLine = "He winks. That is all he is giving you. Hollow door.", taps = 7
        ),
        BetaEggCandidate(
            id = "court-summons", title = "Court Summons", accent = 0xFFA78BFA,
            wrongLine = "The Court convenes, checks the room, and adjourns. No egg on the docket.", taps = 9
        ),
        BetaEggCandidate(
            id = "lineage-erasure", title = "Lineage Erasure", accent = 0xFFFF2A6D,
            wrongLine = "Target held no legacies worth erasing. No eggs, either.", gesture = "longpress"
        ),
        BetaEggCandidate(
            id = "boost-header", title = "The Boost Door", accent = 0xFFFBBF24,
            wrongLine = "All that speed and nowhere to hide an egg. Hollow.",
            headerTitle = "BOOST", taps = 6
        ),
        BetaEggCandidate(
            id = "throne-header", title = "The Throne Door", accent = 0xFFA78BFA,
            wrongLine = "You knocked on the Throne itself. Bold. Hollow.",
            headerTitle = "THRONE", taps = 7
        ),
        BetaEggCandidate(
            id = "spirit-header", title = "The Spirit Door", accent = 0xFF38BDF8,
            wrongLine = "The bridge hums, the fox shrugs. Hollow.",
            headerTitle = "SPIRIT LINK", taps = 5
        ),
        BetaEggCandidate(
            id = "tools-header", title = "The Tools Door", accent = 0xFF4ADE80,
            wrongLine = "Every tool in the box, and none of them is an egg.",
            headerTitle = "TOOLS", taps = 6
        ),
        BetaEggCandidate(
            id = "modules-header", title = "The Modules Door", accent = 0xFFF97316,
            wrongLine = "You can extend the phone. You cannot extend this door. Hollow.",
            headerTitle = "MODULES", taps = 8
        ),
        BetaEggCandidate(
            id = "root-check-header", title = "The Root Check Door", accent = 0xFF4ADE80,
            wrongLine = "Verified, read back, and proven: hollow.",
            headerTitle = "ROOT CHECK", taps = 5
        ),
        BetaEggCandidate(
            id = "events-header", title = "The Events Door", accent = 0xFFF472B6,
            wrongLine = "The Court's calendar has no egg scheduled here.",
            headerTitle = "Events", taps = 6
        ),
        BetaEggCandidate(
            id = "roadmap-header", title = "The Roadmap Door", accent = 0xFF38BDF8,
            wrongLine = "Coming in a future version: not this egg.",
            headerTitle = "v2 Roadmap", taps = 7
        )
    )

    val bundledScareStyles: Map<String, String> = mapOf(
        "winking-fox" to "over-tapped",
        "court-summons" to "over-tapped",
        "boost-header" to "over-tapped",
        "throne-header" to "over-tapped",
        "modules-header" to "over-tapped",
        "root-check-header" to "peek-through",
        "spirit-header" to "late-night",
        "tools-header" to "over-tapped",
        "lineage-erasure" to "peek-through",
        "vault-knock" to "peek-through",
        "margin-fox" to "peek-through",
        "events-header" to "late-night",
        "roadmap-header" to "idle-stare",
        "package-not-found" to "search-command"
    )
}
