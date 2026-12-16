package com.sovereign.app

/**
 * THE ANSWER KEY — private project code, never published.
 *
 * This file is the single source of truth for every egg-hunt answer:
 * which door is the real egg, the exact trigger thresholds (tap counts,
 * gestures), and SHA-256 hashes of the typed secrets. It lives ONLY in
 * the private repo and is bundled into the official app.
 *
 * The open-source copy ships a stub of this file with empty data, so the
 * engine ([BetaHuntKey]) compiles and runs there but holds no answers; an
 * open build fetches the live key from the worker instead. That is how the
 * hunt stays playable for everyone while the solutions never sit in public
 * source. Keep secrets as hashes here too, so not even this file spells a
 * typed answer in plaintext.
 *
 * Normalized-input SHA-256:
 *   terminal-fox      sha256("fox")        = 776cb326...e200
 *   package-not-found sha256("nine tails") = 0f66b8ae...9590
 */
object BetaHuntKeyData {

    /** True in builds that carry the bundled answer key (the official app). */
    const val HAS_BUNDLED_KEY: Boolean = true

    val bundledDoors: List<BetaEggCandidate> = listOf(
        // The one real egg — typed secret, no tap door.
        BetaEggCandidate(
            id = "terminal-fox", title = "The Terminal Fox", correct = true,
            secretHash = "776cb326ab0cd5f0a974c1b9606044d8485201f2db19cf8e3749bdee5f36e200"
        ),
        BetaEggCandidate(
            id = "margin-fox", title = "The Margin Fox", accent = 0xFFB8543F,
            wrongLine = "Paw prints and a portrait. No egg in this margin.", taps = 5
        ),
        BetaEggCandidate(
            id = "package-not-found", title = "Package Not Found", accent = 0xFFEF4444,
            wrongLine = "Not in any catalog, and not the egg either.",
            secretHash = "0f66b8ae6107e5799be99c76e5aa6b0a74b68d83ec8bc8c899c4c5b000a49590"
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
