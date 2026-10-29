# Green Terminal — build blueprint (PREP ONLY, 2026-10-28 evening)

Status: locate-first blueprint for tonight's build session. No app code has been edited,
no package has been created. Founder confirmed the reference is Concept 1 — green terminal
("You talking about this one"), the image he re-sent in chat.

Reference image identity (verified): the uploaded copy
`~/workspace/user/files/1986_2_o5ug.jpg` is **byte-identical** to the drawer original
`concept-1-green-terminal.jpg` — both SHA-256
`bf73d8cc88786855dd535c2a8e686c0472da9578e6d55cd391a61b87552297c5`, 315,654 B, 1143×2048.

Concept layout (from the image): header `SOVEREIGN` + `T+ uptime | SYSTEM NOMINAL` line,
fox + power buttons top-right; CPU Monitor graph band; 2×2 status cards (Root Status,
Shizuku Link, CPU Governor, SELinux); SYSTEM CONTROLS 4×2 tile grid; SPIRIT LINK
ACTIVATION graph band; corner-bracket bottom nav (the image shows 5 tabs — see §2.6,
the shipped app has 7 and none may be dropped).

---

## 1. Verified code state

Mirror: `~/workspace/sovereign/code/`, read 2026-10-28 ~20:48 EDT.

| File | Size | SHA-256 | Note |
|---|---|---|---|
| MainActivity.kt | 489,116 B | `434902d05c4f036502cedf8a3f6d841900c6ee42ab770ccde38a7460e2dea2ae` | **Matches the expected Round 6 prefix `434902d0…` exactly.** This is the build base. |
| SecureCodeVault.kt | 15,412 B | `eb28e156…` (full hash in build log) | Citadel Secure Code frame components — the all-tabs-frame precedent (§2.7). |
| SecureCodeFox.kt | 3,659 B | `e3d6fa3f…` | Secure Code fox emblem composable. |
| RootCheckUI.kt | 11,056 B | `826f055d…` | Round 7 file; carries the proven live readers/patterns reused in §4 (daemon `getenforce` via `SovereignSu.execShell`, socket "Answered" PROVEN row). Separate file — no conflict with this style round. |
| GrantPromptActivity.kt | 13,147 B | `e839d588…` | Round 5 file; not style-relevant except its monospace argv precedent. |

No mismatch blockers. If the PC project copy differs from this mirror at build time,
STOP and re-pull before writing code (standing locate-first rule).

## 2. Insertion map (all anchors verified in the Round 6 file above)

### 2.1 Style enum + theme tokens
- **L136** `enum class InterfaceStyle(val id: String)` — currently
  CLASSIC("classic"), AURORA("aurora"), CITADEL("citadel"),
  CITADEL_SECURE_CODE("citadel_secure_code"), AWAKENED("awakened"),
  STANDARD("standard"), NIGHTWIRE("nightwire").
  → Add `GREEN_TERMINAL("greenterminal")` (see §6 for id rationale).
- **L137–152** `SovereignThemeTokens` data class + one `val XTheme` per style
  (ClassicTheme … NightwireTheme). Token fields include `cardRadius`,
  `isCutCorner`, `isNightwirePanel` — Nightwire's dedicated-panel flag is the
  precedent for style-local card drawing.
  → Add `GreenTerminalTheme` (§3). Recommendation: **no new token field tonight**;
  corner brackets are drawn locally in the new Home + nav composables, exactly as
  Nightwire draws its panel locally. All other tabs still re-palette for free
  through the tokens (cardFill / cardBorder / radius 0.dp).
- **L153** `var currentInterfaceStyle by mutableStateOf("classic")` — no change.
- **L155–164** `fun currentTheme()` `when` — add `"greenterminal" -> GreenTerminalTheme`.

### 2.2 Pref load + wallpaper
- **L904** (MainActivity.onCreate): `currentInterfaceStyle = prefs.getString("interface_style", "classic")` — generic, no change.
- **L966** `fun getStyleWallpaperUri(styleId)` reads `custom_wallpaper_uri_$styleId`;
  **L972–974** `LaunchedEffect(currentInterfaceStyle)` reloads it. Generic by id →
  the new style automatically gets wallpaper key **`custom_wallpaper_uri_greenterminal`**.
  No code change; verify on device (§8).

### 2.3 Root container / nav branches — `fun SovereignApp()` (L937)
Branch order inside `SecureCodeRoot(...)` (L1254):
- **L1258** Citadel: own Scaffold, 58.dp left rail (icon column), shared `selectedTab`.
- **L1308** Awakened: own Scaffold, 56.dp left rail, shared `selectedTab`.
- **L1390** Nightwire: own Scaffold, **custom bottom bar** (56.dp Row, cyan top line,
  square 10.dp indicators, 9.sp single-line labels, each cell `weight(1f)`), shared
  `selectedTab`, tab dispatch `when (selectedTab)` → SovereignHome/Boost/Modules/
  Superuser/SpiritLink/Tools/Settings.
- **L1461** Standard: own Scaffold + M3 `NavigationBar`, **separate**
  `standardSelectedTab` state and a reduced tab set — do NOT copy this pattern.
- Else branch: default themed M3 `NavigationBar`.
- **L1254** `SecureCodeRoot(styleIsSecureCode = …, oledProtect = …)` wraps ALL
  branches — Green Terminal passes `false` and is unaffected.

→ **Add a `greenterminal` else-if branch following the Nightwire pattern**: own
Scaffold, shared `selectedTab`, same 7-way tab dispatch, custom bottom bar (§5.5).

### 2.4 Tabs list
- **L984–992** `val tabs` = **7 tabs**: Home, Boost, Modules, Throne, Spirit, Tools,
  Settings (emoji pairs). The floating TabJumper (L1599+) consumes the same list.

### 2.5 Home dispatch — `fun SovereignHome()` (L2523)
```
L2530 citadel             -> SovereignCitadelHome(onNavigateToTab)   (L4507)
L2532 citadel_secure_code -> SovereignSecureCodeHome(onNavigateToTab) (L4227)
L2534 awakened            -> SovereignAwakenedHome()                  (L3600)
L2536 standard            -> StandardHome(...)                        (L1748)
L2538 nightwire           -> SovereignNightwireHome(onNavigateToTab)  (L3420)
else                      -> SovereignHomeContent(onNavigateToPatch)  (L3858)
```
→ Add `greenterminal -> SovereignGreenTerminalHome(onNavigateToTab = onNavigateToTab)`
before the `else`. The new Home lives in MainActivity.kt beside the other style Homes.

### 2.6 ⚠ Concept-vs-app tab mismatch
The concept nav shows **5 tabs (Home / Boost / Modules / Spirit / Settings)** — it
 predates Throne and Tools. **Throne and Tools must not be dropped.** The bracket
nav (§5.5) carries all 7 tabs from L984.

### 2.7 How the two scoped precedents differ (scope decision basis)
- **Nightwire = Home + nav scope.** Tokens + `isNightwirePanel` Card treatment
  (shared `Card()` at L166) + custom bottom bar + dedicated Home. Every other tab
  is the shared screen, re-paletted by tokens.
- **Citadel Secure Code = all-tabs scope.** Everything Nightwire does, PLUS
  `SecureCodeRoot` (SecureCodeVault.kt L259) / `SecureCodeRailFrame` (L236) /
  `SecureCodeRail` (L116) drawing riveted rails around every tab, PLUS shared
  `Card()` delegating to `SecureCodeCard` when the style is active (L167–173).
→ **Green Terminal tonight = Nightwire scope.** All-tabs bracket frame is a
later option (§7), not tonight.

### 2.8 Settings Interface Style card
- **L9249–9256** `InfoCard("Interface Style")` holds a hardcoded
  `listOf(InterfaceStyle.X to ("Name" to "Description"))` per style.
  → Add `InterfaceStyle.GREEN_TERMINAL to (TEMP_LABEL to "Mono-green terminal. Community reward style.")` (§6).
- **L9260–9267** selection Row handler is generic (sets `currentInterfaceStyle`,
  writes `interface_style` pref, RadioButton in `currentTheme().accent`) — no change.
- **L9287** OLED Protect switch renders only for citadel_secure_code — correctly
  absent for this style.
- **L9513** About/Settings code derives `styleDisplayName` by title-casing the raw
  id string — with id `greenterminal` that would print "Greenterminal". Cosmetic;
  note it, do not fix tonight unless the string surfaces on a checked screen.

### 2.9 Shared-component precedents to copy, not reinvent
- Quick toggles: identical 8-toggle set + RootShell handler bodies in every Home —
  StandardHomeContent L1910–1916, Awakened L3738, SecureCode L4331–4337
  (`SecureCodeQuickToggle` L4203), Citadel L4620 (`CitadelQuickToggle` L4483).
  → New `GreenTerminalQuickToggle` + handler `when` copied **verbatim** from the
  SecureCode Home set (L4331 onward).
- Stat row fit pattern: `AwakenedStatRow` (L2546) — fixed-width label, flexible
  element `weight(1f)`, end-aligned value `maxLines = 1, softWrap = false`.
- Monospace precedent: Nightwire readout chips (L3506, L3530–3552) use
  `FontFamily.Monospace` at 9–10.sp, single-line.
- Live-read Homes to mirror state wiring from: Nightwire Home (L3420: rootGood /
  rootStatus / rootDetail / batteryText / cpuTemp via one `LaunchedEffect(Unit)`)
  and SecureCode Home (L4227: same + chargingState).

## 3. Palette (sampled from the reference image, 2026-10-28)

Sampling method: region averages + brightest-saturated-green scans of
`concept-1-green-terminal.jpg` (PIL). JPEG artifacts mean sampled values are
±a few units; build values below are the nearest clean token choices.

| Role | Sampled | Build token |
|---|---|---|
| Page background | `#000000` (corner avg) | `backgroundFill = Color(0xFF000000)`, `overridesCustomBackground = true` (as Nightwire/Citadel) |
| Card / panel fill | `#102217` (Root Status card interior avg); deep panels `#152219`, `#1F3326`, `#061A0F` (quantized clusters) | `cardFill = Color(0xFF102217)` |
| Bright primary green | `#0DFD78` (wordmark), `#14FB6D` (power button), `#05F369` (ACTIVE value) | `accent = Color(0xFF14FB6D)` |
| Mid / secondary green | `#50DA8D` (median saturated green) | `secondaryAccent = Color(0xFF50DA8D)` |
| Card border | mid-green cluster `#39714D` | `cardBorder = Color(0xFF39714D)` (bracket corners drawn in full accent, §5.1) |
| Nav selected fill | `#106232` (selected Home cell avg) | nav-only constant in the nav composable |
| Heading text | concept headings are off-white / bright green | `headingText = Color(0xFF14FB6D)` for the wordmark context; card titles off-white (below) |
| Body text | near-white in image | `bodyText = Color(0xFFE8FFF2)` (derived tint, not sampled — flagged as derived) |
| Muted text | dim green-grey microtext | `mutedText = Color(0xFF7FA88C)` (derived — flagged as derived) |
| Radius | square corners throughout image | `cardRadius = 0.dp` (Nightwire precedent) |

Notes:
- Verdict colour rule from Round 4 stands: **SOVEREINED renders `0xFF4ADE80`** in
  every style (Nightwire hero does exactly this at L3497). In this palette it sits
  inside the same green family as the accent — no conflict, keep the rule.
- No OLED variant tonight (Secure Code's second token set is its own precedent,
  not a requirement).

## 4. Honest-data mapping (every concept element → a real live source)

Rule (standing, from the 2026-10-27 concept filing): steal the look, never the
lying — every number is read live or the element is cut.

| Concept element | Live source in current code | Build treatment |
|---|---|---|
| Header `T+ 03:41:18` | Device uptime. No `elapsedRealtime` use exists in the file yet; platform API `android.os.SystemClock.elapsedRealtime()` needs no root and no new reader. (Daemon uptime precedent: Tools screen L7308–7343 reads `uptime_s` from the daemon store.) | Format live elapsed time as `T+ HH:MM:SS`, ticking or on-load. Never the literal concept value. |
| Header `SYSTEM NOMINAL` | Derived, must be earned: `RootProviders.detect()` label + `getSelinuxMode()` | Show `SYSTEM NOMINAL` **only** when detection is SOVEREINED and SELinux is Enforcing; otherwise show the actual state text (e.g. the detection label / `CHECK STATUS`). Never hardcode NOMINAL. |
| Fox + power buttons (top-right) | Fox = brand; power = `HomePowerButton` (L2744) behaviour in Classic Home | Keep existing power-button behaviour; no new action invented. |
| CPU Monitor graph band | **No live CPU-load history exists.** `getCpuInfo()` (L425) reads only `cpuinfo_max_freq` (big cpu4 / little cpu0) + `scaling_governor` via RootShell — static maxima, not a load series. | **Tonight: readout strip, no graph** — `BIG MAX <bigMax> · LITTLE MAX <littleMax> · GOV <governor>` in the band's bracket frame, titled `CPU — LIVE READ`. A real load sampler is later work (§7). |
| Card: ROOT STATUS / ACTIVE | `RootProviders.detect(context)` (RootProviders.kt L19–22, L110: label `SOVEREINED` / `Ruled by Others`, small `detail` string) + `RootShell.isRooted()` | Title `ROOT STATUS`; value = detection label verbatim (NOT the word "ACTIVE"); sub-row = detection `detail` when non-empty. |
| Card: SHIZUKU LINK / ONLINE | Spirit Link screen state: `shizuku_wireless_paired` pref (read at L6798 `isPaired`); live grants via `fetchLiveShizukuGrants()` (L5368) | Value = `ONLINE` only when the paired state reads true, else `NOT PAIRED`. ⚠ Do NOT copy Nightwire's placeholder chip `Sz:—` (L3519) — if the builder cannot wire the paired read cleanly in-round, substitute the Daemon card (next row) instead of shipping a placeholder. |
| Card (substitute): DAEMON | RootCheckUI.kt L95–110 pattern: socket knock → `Answered` / `No answer` (PROVEN), `SovereignSu.execShell("id")` | Title `DAEMON`; value `ANSWERED` / `NO ANSWER`. |
| Card: CPU GOVERNOR / PERFORMANCE | `getCpuInfo()["governor"]` (L428, L445) — live `scaling_governor` of cpu4 | Value = governor string verbatim, uppercased (real devices read e.g. `SCHED_PIXEL`). Never the literal "PERFORMANCE" unless the governor actually reads `performance`. Sub-rows: `bigMax` / `littleMax` from the same map. |
| Card: SELINUX / ENFORCING | `getSelinuxMode()` (L326, Round 6: daemon channel via RootShell `getenforce`; returns Enforcing / Permissive / Unknown) | Value verbatim uppercased. Sub-row may state the honest basis `VIA SOVEREIGND` (Root Check's wording, RootCheckUI L162–175). |
| SYSTEM CONTROLS 4×2 tiles | The app's real 8-toggle set (L1910): Doze, AdBlock, Perf, Night, Hide Root, Freeze, 5G, Saver — handlers are real RootShell commands in every Home | First six concept tiles map 1:1 (Perf Boost = Perf). Concept's 7th/8th tiles do NOT (see §5 exclusions) → grid completes with the real **5G** and **Saver** toggles. State dot = the toggle's own state, as in existing QuickToggle components. |
| SPIRIT LINK ACTIVATION graph | **No live series exists to plot.** Real Spirit/daemon facts available: daemon Answered (above), Spirit authorized count `parseDaemonStoreToMap(policyReadRes).size` (L3941, Spirit Home read path L3927+) | **Tonight: readout panel, no graph** — bracket panel titled `SPIRIT LINK` with rows: `DAEMON <ANSWERED/NO ANSWER>`, `AUTHORIZED <n>`, `SHIZUKU <PAIRED/NOT PAIRED>`, all read live. |
| Bottom nav | `tabs` (L984), shared `selectedTab` | §5.5 — all 7 tabs, bracket cells. |
| Extra real readouts available if a slot needs filling | Battery `getBatteryLevel()` L312 + `isCharging()` L317 (used by Nightwire/SecureCode Homes); CPU temp `thermal_zone0/temp` (Nightwire L3445 pattern); module count `getInstalledModules()` L335 `.size` (Modules screen `SovereignModules` L5542 loads the same list) | Use only with the label naming what it actually is. |

## 5. Design spec (buildable terms) + text-fit contract

### 5.1 Corner-bracket panel (the style's signature)
New composable `GreenTerminalBracketPanel`: fill `cardFill`, square corners,
1.dp border in `cardBorder`, plus four L-shaped corner strokes drawn with
`drawBehind` (corner length 10.dp, stroke 2.dp, full accent `#14FB6D`) — the
technique family already used for Nightwire's `drawBehind` accent line (L~147 in
`Card()` and its bottom bar). Used for: status cards, CPU band, Spirit panel,
control tiles, nav cells.

### 5.2 Type treatment
- Wordmark `SOVEREIGN`: bold sans, accent green, letter-spaced (Nightwire hero
  precedent: `letterSpacing = 3.sp`, L3480s).
- Card titles (ROOT STATUS…): off-white bold sans, single line.
- Card values (SOVEREINED / ENFORCING / governor): bold sans, accent green —
  except the verdict, which keeps `0xFF4ADE80` per §3.
- All sub-readouts, header T+ line, nav labels, tile state lines:
  `FontFamily.Monospace` (precedents L3506–3552, L6247).

### 5.3 Status readout rows
Inside each 2×2 card: title row (label + icon at intrinsic size), value line,
divider, then label/value sub-rows in monospace. Sub-row layout follows
`AwakenedStatRow` (L2546): label at intrinsic/fixed width, **value takes
`weight(1f)`**, end-aligned.

### 5.4 Text-fit contract (standing UI rule — applies to every element above)
- Status **values are single-line**: `maxLines = 1, softWrap = false`,
  `overflow = TextOverflow.Ellipsis` on the flexible element.
- In any row, exactly one element takes `weight(1f)` — the value/flexible text;
  it is the element that ellipsizes. Labels, icons, state dots, and badges/chips
  are **intrinsic width, never weighted**.
- Header: `T+ HH:MM:SS` is intrinsic monospace; the status text after the `|`
  is the flexible element and ellipsizes.
- Nav: each cell `weight(1f)` (equal split, Nightwire bar precedent), label
  single-line 9–10.sp, no wrapping; the longest labels are "Settings"/"Modules".
- Settings row: style name single-line (drives the §6 temp-label length limit);
  description may wrap to 2 lines as existing rows do.
- Control tiles: label single-line, ellipsize; state dot intrinsic 8.dp.

### 5.5 Bottom nav (corner-bracket bar)
Nightwire-branch pattern (§2.3): 56–64.dp black bar, thin accent top line,
7 cells. Each cell is a mini bracket frame (§5.1 corners, no full border);
selected cell fills with sampled nav green `#106232` and bright text/icon,
unselected stays black with muted green text. Labels from `tabs` (L984) —
all 7, single-line (§5.4).

### 5.6 Home layout order (top → bottom, mirroring the concept)
1. Header row: wordmark + T+/status line (left, flexible), fox + power (right, intrinsic).
2. CPU band: bracket panel, `CPU — LIVE READ` readout strip (§4 — no waveform).
3. 2×2 status cards: Root Status / Shizuku Link (or Daemon) / CPU Governor / SELinux.
4. `SYSTEM CONTROLS` heading + 4×2 real-toggle grid (§4).
5. Spirit Link bracket readout panel (§4 — no node graph).
6. Bottom padding so content clears the bracket nav + floating TabJumper
   (the Round 3 lesson: final rows must clear the 🦊 jumper — keep the 96.dp
   bottom-spacer precedent from the Throne fix where the scroll column needs it).

## 6. Name handling (community reward)

- **Internal id: `greenterminal`** — `InterfaceStyle.GREEN_TERMINAL("greenterminal")`.
  Lowercase single word, matches the concept file naming, and gives the clean
  wallpaper key `custom_wallpaper_uri_greenterminal`. (citadel_secure_code shows
  underscores would also work; single-word chosen for the Settings/About
  title-case quirk in §2.8.)
- **Why a placeholder name at all:** per the founder's 2026-10-27 call, the
  shipped style is **named after the egg-hunt winner's Discord tag** — that
  name cannot exist until there is a winner. The style still needs a Settings
  label tonight.
- **Temporary display label (proposed): `Green Terminal`** — short (fits the
  §5.4 single-line Settings row), descriptive, matches the drawer naming.
  Description: `"Mono-green terminal. Community reward style."`
- **Design for the later rename (do this tonight, ~3 lines):** in the Settings
  styles list (§2.8), this style's display name reads
  `prefs.getString("greenterminal_display_name", null) ?: TEMP_LABEL`. Naming
  day then needs no structural change. Trade-off to flag to the founder: a pref
  can be set without a rebuild (fast naming-day update via a small in-app
  rename hook or a one-line update), while the founder's "permanent in-product"
  intent is ultimately best served by hardcoding the winner's tag in the
  following app update and dropping the pref read. Blueprint position: pref
  override tonight, hardcode at naming day.
- **⚠ Decision the founder still owes (Open Decision #1):** ship tonight under
  the temporary label "Green Terminal" (style visible/usable now, renamed when
  a winner exists) **vs** keep the style hidden until the winner is named.
  Blueprint recommendation: ship with the temp label — a reward nobody can
  see yet can't build anticipation, and the rename path above makes the swap
  trivial.

## 7. Scope recommendation

**Ships tonight (Nightwire scope, §2.7):**
1. Enum entry + `GreenTerminalTheme` tokens + `currentTheme()` branch.
2. `SovereignApp()` nav branch: bracket bottom bar, shared `selectedTab`.
3. `SovereignGreenTerminalHome` per §5.6 with §4 live data only.
4. Settings Interface Style row (+ display-name pref read, §6).
5. All other tabs re-paletted automatically via tokens (shared screens).

**Later (explicitly NOT tonight):**
- All-tabs bracket frame (a `GreenTerminalRoot` in the SecureCodeRoot mould).
- Real CPU-load sampler + honest waveform for the CPU band.
- Any plotted Spirit Link visualisation (needs a real data series first).
- Winner naming (hardcode tag, Winners-hall credit) — blocked on an egg-hunt winner.
- OLED/dim variant of the palette.

## 8. Copilot handoff (founder requirement, 2026-10-28: "We need the pic for the copilot too")

Same workflow as Citadel Secure Code (founder supplied the reference image and
required the Studio agent to build to it).

- **Tonight's package MUST include the reference image** as a clearly named file:
  **`green-terminal-reference.jpg`** — a byte-identical copy of
  `concept-1-green-terminal.jpg` (SHA-256 `bf73d8cc…`, 315,654 B, 1143×2048).
  The package's hash gate / manifest must list it like every other payload so a
  mangled copy is caught before the session (standing ZIP/hash rules).
- **Delivery to the Studio agent:** the founder drags `green-terminal-reference.jpg`
  into the Studio agent (Copilot/Gemini) **alongside** the code/prompt — the image
  is the agent's design target, not decoration.
- **Instruction line to include verbatim in tonight's Studio prompt:**

  > Follow the attached Kotlin code exactly — do not invent, rename, or alter
  > values, labels, or layout. Match the attached reference image
  > `green-terminal-reference.jpg` for layout and look: black background,
  > mono-green palette, corner-bracket cards, 2×2 status cards, 4×2 System
  > Controls grid, corner-bracket bottom nav. Where the image shows numbers
  > that the code does not supply, use only the code's live values — never
  > copy numbers, names, or text from the image.

- Prompt model tag: **MODEL: Flash** (style round following two existing Home
  patterns, delivered as Anon-written pure code with an execute-do-not-print
  contract + paste-back verification, per the standing delegation rules).
- Package contents for tonight (specified here; **not created in this prep**):
  the new/edited Kotlin as pure code, the Studio prompt containing the line
  above, `green-terminal-reference.jpg`, and the gated push script
  (ASCII-only + UTF-8 BOM, hashes machine-interpolated — standing rules).

## 9. Exclusions (fake / invented concept data — never ship)

- `void_obsidian_os v2.7.0` — invented OS name/version (band header text).
- `125.00 MHz` — Shizuku card "Peak Frequency" (invented).
- `300.30 MHz` — CPU Governor card "Peak Frequency" (invented).
- `VARD` — "Policies applied" gibberish on the CPU Governor card.
- `03:41:18` as a literal — only the `T+ HH:MM:SS` *format* is reused, value live (§4).
- `Connected Apps: 0`, `Policies applied: 0`, Shizuku `Uptime: 0` — invented counts.
- `PERFORMANCE` as a literal governor value (§4) and `ACTIVE` as a literal root
  value (§4) and `SYSTEM NOMINAL` as an unconditional header (§4).
- The CPU Monitor **waveform** and the Spirit Link **node graph** — drawn data
  with no live source (§4).
- **SELinux and Thermal as control tiles** — SELinux is a read-only status in
  this app; Thermal is a limit setting inside Classic Home content, not a
  quick toggle. Neither may be presented as a toggle (§4 grid uses 5G + Saver).
- All garbled microtext in the image ("SYSTEM DIAGNOSTICS / COMREGSTED", tile
  corner captions, etc.) — decoration in the mock, gibberish in a real UI.
- The 5-tab nav (§2.6).
- (Standing, not concept-specific: the Classic Boost `848 MHz` GPU theater line
  is pre-existing known theater — it is not part of this Home and this round
  does not touch it.)

## 10. Open decisions

1. **Temp label vs wait-for-winner** (§6) — founder owes; blueprint recommends
   shipping as "Green Terminal" tonight.
2. **Shizuku card vs Daemon substitute** (§4) — builder's call *during* the
   build, decided by whether the `shizuku_wireless_paired` read wires cleanly;
   placeholder is not an option.
3. **Display-name mechanism at naming day** — pref override (shipped tonight)
   then hardcode, per §6 — founder to confirm at naming day, not blocking tonight.
4. **Nav iconography** — concept uses line icons; app `tabs` use emoji; Nightwire
   uses text-only. Blueprint defaults to Nightwire's text-label treatment inside
   bracket cells (least new code, fits §5.4); founder may override in-session.

## 11. Tonight build sequence (for the build session, after the founder is home)

1. Re-verify the PC project MainActivity.kt hash equals the mirror
   `434902d0…` before any edit; STOP on mismatch.
2. Author the round as pure Kotlin (Anon-written): enum + theme + `currentTheme()`
   branch, Settings row, `SovereignApp()` nav branch, `SovereignGreenTerminalHome`
   + `GreenTerminalBracketPanel` + `GreenTerminalQuickToggle` (handlers copied
   verbatim from SecureCode Home, §2.9).
3. Assemble ONE package ZIP: code + Studio prompt (with §8 instruction line,
   MODEL: Flash tag) + **`green-terminal-reference.jpg`** + gated push script;
   hashes machine-generated, never hand-typed.
4. Founder: run push script → drag reference image + prompt into the Studio
   agent → Studio Run on the real Pixel 7.
5. Device verification (real phone is the verdict): Settings shows the new row;
   selecting it re-renders; Home values cross-checked against Root Check
   (verdict, SELinux Enforcing via sovereignd, governor) — no concept numbers
   anywhere; all 8 toggles act; bracket nav reaches all 7 tabs; final Home rows
   clear the floating 🦊 jumper; SOVEREINED renders green; per-style wallpaper
   set/switch-back check (`custom_wallpaper_uri_greenterminal`).
6. Only after device verification: GitHub sync of the round (standing order),
   with the sync reported — not part of this prep.
