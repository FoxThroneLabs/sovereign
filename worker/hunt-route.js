// ── /hunt/manifest — the egg-hunt answer key (open-source builds fetch this) ──
//
// Drop this into whichever Cloudflare Worker serves
// sovereign-worker.foxthronelabs.workers.dev (the one with /gallery/*), inside
// its fetch() dispatch, next to the other `if (url.pathname === ...)` routes.
//
// Payload = worker/hunt-manifest.json in this repo. Keep it byte-identical to
// app BetaHuntKeyData.kt so the official (bundled) and open (fetched) builds
// hunt the same. Typed answers are SHA-256 only — never ship a plaintext word.
//
// Serve it however you like: inline const (below), a KV value, or an R2 object.
// The app does GET /hunt/manifest and expects { version, doors[], scareStyles{} }.

const HUNT_MANIFEST = {
  version: 1,
  doors: [
    { id: "terminal-fox", title: "The Terminal Fox", correct: true, secretHash: "776cb326ab0cd5f0a974c1b9606044d8485201f2db19cf8e3749bdee5f36e200" },
    { id: "margin-fox", title: "The Margin Fox", accent: "0xFFB8543F", wrongLine: "Paw prints and a portrait. No egg in this margin.", taps: 5 },
    { id: "package-not-found", title: "Package Not Found", accent: "0xFFEF4444", wrongLine: "Not in any catalog, and not the egg either.", secretHash: "0f66b8ae6107e5799be99c76e5aa6b0a74b68d83ec8bc8c899c4c5b000a49590" },
    { id: "vault-knock", title: "The Vault Knock", accent: "0xFFFBBF24", wrongLine: "Nine knocks on the Vault. It knocks back once, politely. Hollow.", taps: 9 },
    { id: "winking-fox", title: "The Winking Fox", wrongLine: "He winks. That is all he is giving you. Hollow door.", taps: 7 },
    { id: "court-summons", title: "Court Summons", accent: "0xFFA78BFA", wrongLine: "The Court convenes, checks the room, and adjourns. No egg on the docket.", taps: 9 },
    { id: "lineage-erasure", title: "Lineage Erasure", accent: "0xFFFF2A6D", wrongLine: "Target held no legacies worth erasing. No eggs, either.", gesture: "longpress" },
    { id: "boost-header", title: "The Boost Door", accent: "0xFFFBBF24", wrongLine: "All that speed and nowhere to hide an egg. Hollow.", headerTitle: "BOOST", taps: 6 },
    { id: "throne-header", title: "The Throne Door", accent: "0xFFA78BFA", wrongLine: "You knocked on the Throne itself. Bold. Hollow.", headerTitle: "THRONE", taps: 7 },
    { id: "spirit-header", title: "The Spirit Door", accent: "0xFF38BDF8", wrongLine: "The bridge hums, the fox shrugs. Hollow.", headerTitle: "SPIRIT LINK", taps: 5 },
    { id: "tools-header", title: "The Tools Door", accent: "0xFF4ADE80", wrongLine: "Every tool in the box, and none of them is an egg.", headerTitle: "TOOLS", taps: 6 },
    { id: "modules-header", title: "The Modules Door", accent: "0xFFF97316", wrongLine: "You can extend the phone. You cannot extend this door. Hollow.", headerTitle: "MODULES", taps: 8 },
    { id: "root-check-header", title: "The Root Check Door", accent: "0xFF4ADE80", wrongLine: "Verified, read back, and proven: hollow.", headerTitle: "ROOT CHECK", taps: 5 },
    { id: "events-header", title: "The Events Door", accent: "0xFFF472B6", wrongLine: "The Court's calendar has no egg scheduled here.", headerTitle: "Events", taps: 6 },
    { id: "roadmap-header", title: "The Roadmap Door", accent: "0xFF38BDF8", wrongLine: "Coming in a future version: not this egg.", headerTitle: "v2 Roadmap", taps: 7 }
  ],
  scareStyles: {
    "winking-fox": "over-tapped", "court-summons": "over-tapped", "boost-header": "over-tapped",
    "throne-header": "over-tapped", "modules-header": "over-tapped", "root-check-header": "peek-through",
    "spirit-header": "late-night", "tools-header": "over-tapped", "lineage-erasure": "peek-through",
    "vault-knock": "peek-through", "margin-fox": "peek-through", "events-header": "late-night",
    "roadmap-header": "idle-stare", "package-not-found": "search-command"
  }
};

// Paste this check into the fetch() dispatch:
//
//   if (url.pathname === "/hunt/manifest" && request.method === "GET") {
//     return handleHuntManifest();
//   }
//
function handleHuntManifest() {
  return new Response(JSON.stringify(HUNT_MANIFEST), {
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "public, max-age=300",
      "access-control-allow-origin": "*"
    }
  });
}
