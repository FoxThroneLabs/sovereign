# Sovereign — Missed Call Relay to Wajo (Fo)

Filed: 2026-11-13
Status: **DRAWER / v2 — after Beta Round One. NOT on the active board.**
Founder decision (2026-11-13, Sovereign missed call relay prompt chat): file it in the v2 drawer for after beta. No board exception was made.

## What it is — clarified by Nathanael in that chat

A personal automation for Nathanael, not a public Sovereign v1 feature:

1. Sovereign on his Pixel 7 watches for a missed call.
2. Sovereign sends an SMS **from his Cricket number** to Wajo Fo at +1 628-264-6395:
   "Missed call from <number> at <local time>. Call it back."
3. Fo / Wajo then calls the **missed caller back directly**.

Sender vs. destination (this was the confusion on 2026-11-13):
- Sender = Nathanael's Cricket cell number (the number on the Pixel 7).
- Destination = Fo / Wajo, 628-264-6395.
- His Google Voice number (814-506-0215) is not the sender or destination.

## Spec captured from the uploaded prompt

Source: `~/workspace/user/files/Muse_prompt-_Sovereign_missed_call_relay_3_pl94.md`
Build notes also at: `~/workspace/sovereign/missed-call-relay-notes-2026-11-13.md`

- Watch system call log for new missed calls (READ_CALL_LOG); lightweight foreground service + BOOT_COMPLETED receiver.
- Fire exactly once per missed call, keyed by call ID + timestamp — no duplicates on reboot / log refresh.
- Skip: emergency / short codes (911, 411, etc.), user-editable ignore list, spam-flagged numbers.
- Send via SmsManager (SEND_SMS). Log every send in the app activity log.
- Settings: on/off toggle, ignore list editor, dry-run mode (logs instead of texting).
- If SMS fails (no SIM / no credit): log it, retry once on next boot.

## Hard rollout constraint — if / when it is ever built

Fo can only receive texts from numbers saved on a Wajo profile.

1. Build / install with live relay OFF, dry-run first.
2. Send ONE real test text from the phone (his Cricket sender number) to Fo.
3. Nathanael saves that sender number on the Wajo profile / thread and confirms Fo received it.
4. Only then enable live relay.

Do not enable live relay before steps 2–3 are confirmed, or relays will not land.

## Why it is parked, not built now

- Scope freeze (2026-10-22): board closed until Beta Round One (Dec 11, 2026) ships; new ideas go in the drawer.
- Phone dialer / call handling was considered and dropped by Nathanael on 2026-10-22 — calls/SMS stay the dialer's job in v1.
- Callback half is Wajo's, not Sovereign's: Sovereign cannot guarantee Fo will call a missed caller back, what Fo will say, or what Fo will disclose.
- Open guardrails to settle before any post-beta build:
  - Auto-calling back *any* missed caller risks calling back spam / scam numbers — spam skip and the ignore list must be proven, and a contacts-only / whitelist mode should be considered.
  - This conflicts with his standing Wajo rule for business calls (ask-only, leave no message / no number) — a separate rule for this relay would need to be written explicitly.
  - Personal-only: a public Sovereign build must never ship with his Wajo number, or send other users' missed calls to Wajo.
  - Google Play policy (checked 2026-11-13, Google's own Play policy page): SMS / call-log permissions may only be used by an app that is the default Phone, SMS, or Assistant handler, for core functionality — a non-default-handler app may not even declare them. That is a Play Store rule, not an Android ban: Sovereign is distributed via GitHub Releases / sideload + in-app updater (not Play, same as Magisk), so Play's gate does not apply to a personal / GitHub build, but this feature could never ship as a Play Store feature without Sovereign becoming the default dialer/SMS handler.

## Variant B — in-app agent instead of Wajo (added 2026-11-13, founder's ask)

Same drawer status: post-beta only, not a board item.

Idea: instead of relaying to Wajo/Fo, Sovereign's own agent does the callback.

Honest shape — this is NOT a small build, and the agent does not live in the APK:

- The on-phone app cannot carry a live AI voice conversation on a cellular call: Android blocks a normal (non-default-dialer) app from injecting voice into a call and properly hearing the other side — the in-call audio wall.
- Working shape is the Wajo / Muse phone-agent shape:
  1. App detects the missed call (same small detector as Variant A).
  2. App pings a server-side agent (a Sage backend).
  3. The server calls the missed caller back from its own number, talks live (real-time speech-to-text + LLM + text-to-speech), identifies itself honestly as Nathanael's AI agent, asks what the call was about — ask-only by default, no bookings/changes unless he separately authorizes that call type.
  4. Server reports a summary back to the app / to Nathanael.
- Prerequisites / costs that Variant A outsources to Wajo and Variant B would own:
  - A telephony provider / calling service for outbound calls, with per-minute cost.
  - A live voice-AI stack and an always-on server (Sage's cloud side is currently unconfigured — no Claude/OpenAI keys have ever been entered — so this depends on Sage going live first).
  - The caller ID shown to recipients would be the server agent's number, not his Cricket number.
  - Same guardrails as Variant A: contacts/whitelist-first, spam never called back, emergency/short codes skipped, ignore list, dry-run first, activity log of every callback and what was said/disclosed.
- Why keep both variants: Variant A (SMS to Wajo) is small because Wajo already built the calling half. Variant B removes the Wajo dependency and could help other Sovereign users with their own agent/rules, at the price of a much bigger build and ongoing call costs.

## Revisit

After Beta Round One ships. Founder must explicitly promote it from the drawer (or call a board exception) before any code is written.

Founder instruction (2026-11-13 15:22 EST): "later when we are getting close you make build it immediately not now tho since we're not building it" — so:
- NOT now. No code, no test text, no live relay in v1 / during the freeze.
- When the post-beta time gets close and he says so, build it immediately on his word — do not re-litigate the spec that is already settled in this file.
- Building does not skip the rollout gates above: dry-run/off first, one test text, he saves his Cricket sender number in Wajo and confirms, only then live (Variant A). Variant B additionally needs its server/telephony prerequisites live first.
