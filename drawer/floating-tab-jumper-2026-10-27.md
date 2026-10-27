# Floating tab jumper — founder idea, 2026-10-27 ~01:25

Founder: "why dont we have a pop up floating icon that takes you
directly to each tab."

## Shape

- A floating button riding above the bottom bar (bottom-right) on
  the main tab scaffold.
- Tap → expands into a labeled fan/grid of all seven tabs (Home,
  Boost, Module, Superuser, Spirit, Tools, Settings) with the house
  icons; tap one → jump straight there and collapse.
- Labels, not bare icons — seven tabs is too many to guess.
- Follows the active style's accent (currentTheme tokens), like
  everything else in the app.

## Rules

- Lives only on the main scaffold: hidden while the Vault is open,
  and never over modal dialogs.
- Pure Compose overlay inside SovereignApp around the existing tab
  state — no daemon work, no manifest change, no new permissions.
- Collapses on any tab jump, on outside tap, and when a full-screen
  sub-screen (Events, Roadmap, Root Check) opens.

## Status

PARKED by the founder 2026-10-27 ~01:25 ("Park it in the drawer").
Post-beta drawer; not on the board. Estimated size if ever promoted:
one small app round, same shape as the 2026-10-27 Veyra rounds.
