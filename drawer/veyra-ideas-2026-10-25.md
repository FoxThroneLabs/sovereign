# Veyra ideas worth taking (IDEAS ONLY — no code) — filed 2026-10-25

Founder direction (2026-10-25 16:25): "lets take veyra idea not the code."
Source: Veyra Root v2.0.0's public README (github.com/ctrl-mietze/Veyra) + its
r/Magisk and r/IMadeThis launch posts. Clean-room rules apply as always:
concepts and product patterns only, never their code, text, or assets.
Status: POST-BETA DRAWER unless the founder names an exception. The scope
freeze stands; nothing here enters attempt 18 or the beta critical path.

## The takes

1. **Evidence-tiered status as a UI pattern.** Veyra's best idea: it separates
   "Verified runnable" / "Compatible / candidate" / "Analysis-only" and refuses
   to blur them. Sovereign translation: Home/status surfaces distinguish PROVEN
   facts (daemon alive per its own state file, su answered, policy hash) from
   INFERRED ones, labeled as such. We already delete fake UI; this turns that
   doctrine into a visible feature users can point at. Cousin of Collision Radar.

2. **One-tap support bundle.** Veyra exports diagnostics/support bundles.
   Sovereign translation: a Settings (later: Rescue) button that gathers the
   daemon state, recent AVCs, and app logs into one shareable file, feeding the
   existing Worker crash channel. Directly useful for Beta Round One testers —
   strongly consider pulling this one forward when beta rails get built.

3. **Foreign-provider awareness.** Veyra classifies the active root route
   (Magisk-style, KernelSU, temporary). Sovereign translation: when Sovereign
   is NOT the provider, the status screen names what is — the "Ruled by Others"
   state could say by whom. Cheap, honest, differentiating.
   **FOUNDER-APPROVED 2026-10-25 18:16 ("lets add in our app that detects
   other root app providers thats a good one") — pulled OUT of the drawer
   onto the board; rides the ladder step-4 graduation / app root-status
   work, since it extends the same status logic that reads SOVEREINED vs
   Ruled by Others.**

4. **Published release authenticity.** Veyra publishes its signer fingerprint
   and per-release APK SHA-256 in the README. Sovereign translation: ship the
   same in our release notes / verify page when the official build lands
   (release cert EA:AB:33:B7…). We already gate on hashes internally; this
   makes it a public trust feature and answers the "Unofficial Copy" AV flag
   with paperwork. Rides the official-build work, not the ladder.

5. **A grants UI over the broker (CVeyra's one good instinct).** A permission
   layer users can see and revoke beats an invisible one. Sovereign
   translation: the daemon is already our broker; a Grants surface (the
   Superuser nav-label decision is still open) lists which apps hold su
   grants. Post-beta; pairs with the Stage B policy work.

## Addendum — docs pass (2026-10-25, from Veyra's public docs/ on GitHub)

Read: docs/RELEASE_NOTES_v2.0.0.md, docs/VEYRA_API_V1.md, docs/ listing.
(DF_PLUS.md deliberately not mined: it is their exploit-routing internals,
a not-taking category; the README-level description suffices.)

6. **Market architecture rule (NEW take).** Veyra's Market is manifest-driven:
   public manifest/schema for discovery, "data packs" that are data-only and
   land in private storage, companion apps as separate APKs through the system
   installer, and NO downloaded executable code dynamically loaded into the
   app process. Sovereign translation: adopt the same discipline for the Root
   App Store / module catalog — catalogs are data, executables install as
   themselves, Sovereign never code-loads a download into its own process.

7. **Public-build hygiene checklist (NEW take, rides the official build).**
   Their public packaging: debuggable disabled and VERIFIED non-test-only,
   backups disabled, cleartext traffic disabled, shell profiling not exposed.
   Sovereign translation: add these four as explicit checks in the official
   release build gate (next to the signer-fingerprint check).

8. **Real screenshots exist in docs/screenshots/** (home, logs, payload-picker,
   settings). Correction to the earlier read: the README/Reddit imagery is AI
   concept art, but the repo does hold four real UI screenshots. Meta-take:
   keep a real-screenshot set with the public exhibits — it is the same asset
   class the Reddit round keeps needing.

9. **Accounts/API layer — NOT taking.** Veyra documents a full account system
   (register/login/refresh, entitlements, licenses, device registration;
   disabled until their backend is ready). Sovereign stays account-less: our
   per-tester beta codes deliver the useful part (gated enrollment) without
   accounts, licenses, or a device registry.

## Explicitly NOT taking

- Mandatory/forced updates and anti-tamper that polices the user (Frida /
  LSPosed detection, repack blocking). Against "your phone, your rules."
- Kernel-exploit root routes for locked bootloaders. Structural non-fit:
  Sovereign requires an unlocked bootloader and ships its own root.
- Anything verbatim: no code, no copy, no artwork. Ideas only.


## Founder picks — 2026-10-27 (~00:52, chosen by Anon on the founder's "just pick 3")

1. **Support bundle (#2 above) — PROMOTED.** Rides the Beta Round One rails:
   when testers report trouble, one tap in Settings gathers daemon state,
   recent AVCs, and app logs into a single shareable file for the Worker
   crash channel. Spec to be written against the beta-rails work.
2. **Evidence-tiered status (#1 above) — ADOPTED INTO ROOT CHECK.** The
   queued in-app Root Check screen labels every fact PROVEN (exec output,
   socket knock) or INFERRED (file presence, package detection), extending
   the RootProviders tier doctrine already shipped.
3. **Market architecture rule (#6 above) — STANDING LAW.** Root App Store
   catalogs are data-only; executables install as themselves through the
   system installer; Sovereign never downloads code into its own process.

Not picked (stay in the drawer / ride the official build as already
planned): release authenticity (#4) and build hygiene checks (#7) travel
with the official-build work; real-screenshot set (#8) is satisfied by the
device-verified shots from the 2026-10-26/27 sessions.

## Founder endorsement — release authenticity, anti-clone (2026-10-27 ~00:54; added as the 4th pick ~00:55, "yeah lets add that one too")

Founder on #4: "it marks us as the official copy bc ppl might build a
clone of ours too." The signer fingerprint is the one thing a clone
cannot copy (it would need the release private key): the cert SHA-256
(EA:AB:33:B7…) + per-release APK hashes become Sovereign's canonical
identity. Shape when the official build lands: publish the fingerprint
and hashes in the release notes, on the Discord, and on a verify page;
the app itself displays its own running signer fingerprint in
Settings/About (read at runtime from PackageManager), so any copy can
be checked against the published value in seconds.


## Final disposition — founder, 2026-10-27 ~00:57 ("park these two add the rest")

- **ADDED (4):** support bundle (beta rails) · evidence-tiered status
  (into Root Check) · market architecture rule (standing law) ·
  release authenticity / anti-clone fingerprint (official build).
- **PARKED (2):** build hygiene checklist (#7) and the real-screenshot
  set (#8) — drawer, not scheduled. This supersedes the earlier
  "adopted by attachment" remark for #7: the official-build gate keeps
  the fingerprint check (#4); the hygiene checks wait in the drawer.
- **REJECTED (unchanged):** accounts/API layer, forced updates and
  anti-tamper policing, locked-bootloader exploit routes.
