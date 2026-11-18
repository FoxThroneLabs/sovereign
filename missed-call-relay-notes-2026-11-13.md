> STATUS UPDATE 2026-11-13 (later, founder's call in the relay chat): **PARKED in the v2 drawer for after beta — do NOT build now.** No board exception. Full drawer record: `~/workspace/sovereign/drawer/missed-call-relay-wajo-2026-11-13.md`

# Sovereign — Missed Call Relay: build notes

Source prompt: `~/workspace/user/files/Muse_prompt-_Sovereign_missed_call_relay_3_pl94.md` (uploaded 2026-11-13 in the "Sovereign missed call relay prompt" chat)

## Spec (from the prompt)
- Watch system call log for new missed calls (READ_CALL_LOG); lightweight foreground service + BOOT_COMPLETED receiver.
- Fire exactly once per missed call, keyed by call ID + timestamp (no duplicates on reboot/log refresh).
- Skip: emergency/short codes (911, 411, etc.), user-editable ignore list, spam-flagged numbers.
- On a qualifying miss: one SMS via SmsManager (SEND_SMS) to +1 6282646395 (Wajo Fo) — body: "Missed call from <number> at <local time>. Call it back."
- Log every send in the app's activity log. Settings: on/off toggle, ignore list editor, dry-run mode (logs instead of texting).
- If SMS fails (no SIM / no credit): log it, retry once on next boot.

## Critical rollout constraint — Nathanael, 2026-11-13 15:08 EST
Fo's texts can only receive from numbers saved on a Wajo profile.

Rollout sequence, in order:
1. Build and install with live relay OFF / dry-run first.
2. Send ONE real test text from the phone (the relay sender number) to Fo.
3. Nathanael saves that number on the Wajo profile / thread and confirms Fo received it.
4. Only then enable live relay — after the save, every relay lands and gets called back automatically.

Do NOT skip step 2-3 or turn live relay on first: unsaved-number relays will not land.

Implementation note: add a "Send test relay" button in the relay Settings screen so step 2 can be triggered on demand — no need to fake a real missed call to generate the test text.
