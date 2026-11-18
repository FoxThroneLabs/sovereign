# Sage local URL default fix — draft prepared 2026-11-16 (NOT applied)

Status: groundwork only. Nathanael has not picked this item yet from the Nov 15
small-stuff menu, and he has not chosen the new default value. Do not present
this as done. Locate-first rule applies at delivery: on the PC, the live file
is Sovereign.kt (renamed from MainActivity.kt) at
A:\AndroidStudioProjects\Sovereign\app\src\main\java\com\sovereign\app\ —
verify the exact lines there before pasting anything.

## Finding: the "one-line fix" is actually three places

The emulator-only default `http://10.0.2.2:1234/v1/chat/completions` is
hard-coded in three spots (verified 2026-11-16 in the VM copies):

1. VM `~/workspace/sovereign/code/MainActivity.kt` line 9866 — the Sage AI
   Keys card in Settings (audited PC copy: Sovereign.kt line 9859,
   sovereign-kt-audit-2026-11-14.md finding #3):
   `var localUrl by remember { mutableStateOf(prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "") }`
2. VM `~/workspace/sovereign/code/SageAI.kt` line 19 — askSage() fallback:
   `val localUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "http://10.0.2.2:1234/v1/chat/completions"`
3. VM `~/workspace/sovereign/code/SageAI.kt` line 149 — callLocalLLM()
   blank-URL fallback:
   `val targetUrl = if (urlStr.isBlank()) "http://10.0.2.2:1234/v1/chat/completions" else urlStr`

Fixing only the Settings field (the audit's line) would leave both SageAI.kt
fallbacks still pointing at the emulator address whenever the stored value
is missing or blank.

## The one decision left for Nathanael

What the new default should be (sage-provider-notes.md, 2026-10-20):
- Option A (recommended in the notes' protected-route design):
  `http://127.0.0.1:1234/v1/chat/completions` — reaches a PC server kept on
  localhost via `adb reverse tcp:1234 tcp:1234`; never exposes the server
  on the LAN. Works only while the reverse tunnel is up.
- Option B: no default (blank field) — he types his PC's LAN IP himself.
  Simpler honesty, worse first-run experience for beta testers.

## Replacement strings (once he picks)

Option A — replace the URL in all three places with:
`http://127.0.0.1:1234/v1/chat/completions`

Option B — Settings field default becomes `""`; SageAI.kt line 19 fallback
becomes `""`; line 149 blank-URL case should return the existing error path
instead of inventing a URL (needs the surrounding function read on the PC
copy before writing that edit — do not guess it from this draft).

Scope notes: Flash model per the Nov 15 menu. No other Sage changes in this
item — the encrypted-storage move for Sage keys is the separate medium item
on the same menu and stays separate.
