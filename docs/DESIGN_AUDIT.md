# DESIGN AUDIT #3 — Visual design, swipe/navigation, icon, PC→Android effectiveness

Target: SimplicityBot-stable-Setup (Nuitka .pyd build) → SQCOCBot Android rebuild blueprint input.
Authorization: user-owned local setup files, read-only analysis. No secrets recorded.
UI binary: `lib/app/app/simplicity-app/_simplicity_ui.cp313-win_amd64.pyd`
sha256 `082bf613d73b6cf36ff7c2bfc5a5d44875f0b93caa096c6e940a69e763defd1a` (3.5 MB, PE32+ x86-64 DLL).
Bot binary: `lib/app/app/windows-bot/_simplicity_bot.cp313-win_amd64.pyd`
sha256 `d30183c927c4ba63fe7c01c659e8c8c187ef17a049bd617362ed4317a35dffea` (13 MB).
Tools: `strings -n 4` (47,770 UI strings / 157,791 bot strings), grep, Python Pillow 13.0.0, `file`, websearch.

Note on path: brief said `lib/app/simplicity-app/`; actual layout is `lib/app/app/simplicity-app/`.

---

## §1 Design tokens

### 1.1 Themes — FULLY RECOVERED (values + roles)

Source: `simplicity/theme.py` THEMES table in `_simplicity_ui.pyd` strings
(lines 45783–45863 of extracted strings). Three themes: `gold` / `blue` / `red`
(labels "Gold Dark" / "Blue Dark" / "Red Dark", THEME_LABELS). 14 values per
theme in fixed positional order; role names proven from QSS usage
(`bg2, panel, panel2, border, accent, accent2, deep, shadow, text, muted,
hover, sel` — 12 key strings adjacent in binary) + luminance order. The 14th
value's key name is not adjacent-proven (likely `bg` and/or `press`); mapping
below is positional and consistent across all three themes — CODEREA should
treat position→role as the contract, names as inferred.

| Role | Gold Dark | Blue Dark | Red Dark |
|---|---|---|---|
| bg (base, inferred) | `#0d0b08` | `#080c15` | `#110809` |
| bg2 (sidebar) | `#110e0a` | `#0a101c` | `#150a0c` |
| panel (Card bg) | `#17130d` | `#0f1726` | `#1b0f11` |
| panel2 (tooltip/menu) | `#211a11` | `#152138` | `#271518` |
| border | `#3a2e1c` | `#22324f` | `#45232a` |
| accent | `#f2b632` | `#3d9bff` | `#ff4d5e` |
| accent2 | `#ffd36b` | `#8fcbff` | `#ff9ca6` |
| deep (primary gradient end) | `#a3700e` | `#1b5bb5` | `#b01f2e` |
| shadow (primary bottom border) | `#5e3f06` | `#0c2f63` | `#5f0c15` |
| text | `#f6ecd8` | `#e7effd` | `#fcebed` |
| muted | `#bba98a` | `#a2b3cf` | `#cba4a9` |
| hover | `#2a1b02` | `#03142b` | `#2b0408` |
| sel (nav checked bg) | `#2a2116` | `#1a2944` | `#33191d` |
| extra (press/glow, inferred) | `#2e2412` | `#16294a` | `#3a1519` |

Evidence samples: `u#0d0b08 … u#f2b632 … u#ffd36b … u#a3700e … u#5e3f06 …
u#f6ecd8 … u#bba98a` (gold block); blue block `#080c15…#3d9bff…#8fcbff…
#1b5bb5…#0c2f63…#e7effd…#a2b3cf`; red block `#110809…#ff4d5e…#ff9ca6…
#b01f2e…#5f0c15…#fcebed…#cba4a9`. QML side derives alpha variants:
`'#f2b632', 0.12 -> QML '#1ff2b632' (#AARRGGBB)` via `_rgba(soft/glow/rim/rim2)`.

Status colors (theme.py, all themes share):
OK `#43d17f` / text `#7ff0b0`; WARN `#f5a623` / text `#ffc970`;
BAD `#e5484d` / text `#ff9a9a`; INFO text `#9cc3ff`.
Badge tints: ok `rgba(67,209,127,0.12)` border `0.35`; warn
`rgba(245,166,35,0.12/0.35)`; bad `rgba(229,72,77,0.14/0.4)`; info
`rgba(110,170,255,0.14/0.35)`. Card tone borders: ok `#2f6b49`, warn
`#7a5a1e`, bad `#7a2c30`. Inset warn bg `rgba(245,166,35,0.07)`, bad
`rgba(229,72,77,0.07)`, base `rgba(0,0,0,0.22)`.

Resource colors (RES map): gold `#f5c542`, elixir `#c45cf0`, dark `#6d5bd0`,
builder-gold `#e8b23c`, builder-elixir `#5fd0ff`, +1 `#43d17f` (6th key name
not adjacent-proven; likely builder-dark or capital-gold).

Buttons:
- Primary: vertical `qlineargradient` deep→accent→accent2 (docstring: "gold
  gradient primary buttons"), `border-bottom: 3px solid shadow`, pressed
  bottom 1px. Hover uses `hover` role.
- Stop (hardcoded, all themes): gradient `#ff8f8f → #e5484d → #a3242a`,
  border `#a3242a`, bottom `#6d1418`, text `#ffffff`; hover
  `#ffa3a3 → #ef5a5f → #b52b31`.
- Ghost: transparent bg/border, muted text. Seg: transparent, checked = `sel`.
- Blue radial chip/avatar (hardcoded): `qradialgradient(cx:0.35, cy:0.3,
  radius:0.9, stop:0 #8fd0ff, stop:1 #1f6fd1)`, border `2px solid #cfe9ff`,
  radius 21px.

### 1.2 Fonts

Bundled (assets/fonts/, OFL): `LilitaOne-Regular.ttf` (28 KB, headings —
`HEAD`/`lilita one`), `Nunito-VariableFont.ttf` (271 KB, body — `BODY`/
`nunito`). Loaded via `QFontDatabase.addApplicationFont`, fallback Segoe UI /
Segoe UI Black / Segoe UI Symbol. SQCOCBot already ships both TTFs under
`assets/images/fonts/` but does NOT wire them as `res/font` yet.

Type scale (QSS, pt at 1600×900 canvas): base `*` 10pt w600; AppName 17pt
Lilita; PageTitle 21pt Lilita; `h` 14pt, `h2` 18pt, `hxl` 24pt, `numsm` 13pt
(all Lilita); NavGroup 8pt w900 letter-spacing 1.5px; Nav 10.5pt w700;
Badge label 8pt w900 ls 0.6px; small 9pt w700; tiny 8pt w900 ls 1px; big
button 13pt Lilita; statusbar 9pt. Android: use sp ≈ pt×1.33 ladder
(8pt→11sp, 9→12, 10→13, 10.5→14, 13→17, 14→19, 17→23, 18→24, 21→28, 24→32)
or define exact sp in theme attrs. Canvas is 1600×900 scaled, 16:9 locked
(`WM_SIZING`/`WM_GETMINMAXINFO` handlers) — phone equivalent: full-screen
responsive, no fixed canvas.

### 1.3 Radius / spacing / components

Radius: Card 16px, Inset 12px, Seg frame 12px / seg button 8px, Badge 10px,
Chip 15px, Nav 10px, Button 10px, big button 12px, Toast 14px, Menu item 6px,
ProgressBar 6px (chunk 5px, height 11px), inputs 10px, scrollbar handle 4px,
radial chip 21px.
Padding: Nav `9px 12px`, Button `7px 16px`, big `9px 20px`, Seg `6px 14px`,
Menu item `6px 22px 6px 14px`, Toast `11px 18px`, inputs `6px 10px`,
NavGroup `12px 14px 4px 14px`, QMenuBar item `4px 10px`.
Components (widgets.py docstring: "panel (Card), inset row, badge, chip,
toggle switch, resource bar, stat tile, progress ring, segmented control,
toast. Colors come from theme.py only"): `Card` (tone ok/warn/bad/accent),
`Inset`, `Badge` (tone ok/warn/bad/info/accent), `Chip` (tone bad), `Seg`,
`Toggle`, `Toast` (tone ok/warn/bad), `Sidebar`, `TopBar`, `NavGroup`, `Nav`
button, `Sep`, `StatTile` ("icon + big number + caption"), `ProgressRing`
("% in the middle"), ResourceBar. Dynamic props: `kind="primary|ghost|stop|
danger|busy|seg"`, `role="h|h2|hxl|num|numsm|muted|small|tiny|accent|ok|warn|
bad"`, `tone=…`, `size="big"`, `res="gold|elixir|…"`.
Icons: `assets/icons.json` — inline SVG line icons, viewBox `0 0 24 24`,
stroke-width 1.8, round caps/joins, drawn in any color by Python image
provider (`IconProvider`, QSvgRenderer). Keys seen: i-dash, i-vill, i-sword,
i-hammer, i-shield, i-up, i-gift, i-rec, i-chart, i-chip, i-gear, … (full set
in icons.json). Plus `assets/icons/*.webp` small icons + `logo.png` (512×512)
+ `swap.png`. Decorative: `stripes.svg`, `xp.svg`.

### 1.4 Recoverable vs not

Recoverable: complete theme palettes, status/resource colors, fonts + type
scale, radii/padding, component inventory + variants, icon set (SVG bodies in
icons.json), 16:9/1600×900 canvas rule, sidebar+topbar layout structure.
NOT recoverable: QML source (`Main.qml`, `BotManager.qml`, `Design.qml` names
only — compiled into `_ui_qrc` inside the .pyd; no plaintext QML strings),
exact pixel geometry/positions, animations/transitions, the 14th theme key
name, 6th RES key name. The shipped desktop UI is actually Python-widgets
(`main_window.py`, `theme.py`, `widgets.py` docstrings) mirroring a web
design; QML files exist for the web/QML variant. Rebuild from tokens above,
not pixel copy.

---

## §2 Navigation / swipe model

Evidence (ui strings): `QStackedWidget` + `astack`/`apages`/`aNAV`;
`QButtonGroup` exclusive, `QPushButton#Nav` checkable, `setIcon/setIconSize`,
`MainWindow._sidebar.<locals>.<lambda>` → `setCurrentWidget` (line 43644);
each page wrapped in `QScrollArea` (`setWidgetResizable`,
`setHorizontalScrollBarPolicy=AlwaysOff`); docstring: "Main window: sidebar
(same pages as the web design), top bar (title, MEmu + game chips, theme
swatches, run buttons), pages, status bar, toast, pre-start pop-up".
Greps for `SwipeView|PageIndicator|Flickable|StackLayout|TabBar|Drawer|
swipe|gesture` in UI strings: **zero hits**.

Conclusion: original model = **desktop sidebar (exclusive checkable buttons)
+ stacked pages + per-page vertical scroll**. No tabs, no drawer, no swipe
pages, no page transitions recoverable. SQCOCBot's current
`DrawerLayout + NavigationView` (MainActivity.kt:16,41,43) is the correct
Android analog of the sidebar. Swipeable page navigation is a NEW mobile
affordance, not parity — PLANNEREA decision: keep drawer as primary (parity),
optionally add ViewPager2 swipe between page groups as enhancement; do not
claim swipe parity. In-page: vertical scroll (matches QScrollArea); horizontal
swipe only where content itself is a carousel (none proven).

---

## §3 Icon analysis + conversion spec

Files: `setup.ico` (root) and `assets/app.ico` — **byte-identical**
(sha256 `ef630956d272986ff037250803200f4712329ec245c9d354237eb1673c7ba94f`,
113,054 bytes). ICO contains 7 PNG frames: 16/24/32/48/64/128/256, all RGBA
32-bit. 256 frame: transparent corners, dominant opaque colors purple
`(62,36,100)` ≈ `#3E2464`, `(99,55,138)` ≈ `#63378A`, near-black `(15,16,15)`.
Better master exists: `assets/icons/logo.png` 512×512 RGBA — use this as
conversion source (2× the ICO max).

SQCOCBot current state: NO launcher icon — no `res/mipmap*`, manifest has no
`android:icon`/`roundIcon` (default Android icon shown). CODEREA must add.

Conversion spec (Pillow available on Termux; ImageMagick `convert` also present):
- Adaptive icon (API 26+): foreground 108dp → `mipmap-xxxhdpi` 432×432 PNG
  (safe zone: art within center 66dp = 264px at xxxhdpi; scale logo to ~264px
  centered on transparent 432 canvas, or full-bleed if art has own bg).
  Background: solid `#3E2464` (dominant purple) 108dp PNG, or gradient XML.
  Densities: mdpi 108, hdpi 162, xhdpi 216, xxhdpi 324, xxxhdpi 432.
- Legacy launcher: 48dp → mdpi 48, hdpi 72, xhdpi 96, xxhdpi 144, xxxhdpi 192.
- Round icon: same legacy set with circular mask (API 25+ `roundIcon`).
- Monochrome (API 33+ themed icons): single-color silhouette layer in
  `res/mipmap-anydpi-v33/ic_launcher.xml` `<monochrome>` — derive from logo
  alpha; optional, nice-to-have.
- Notification small icon: status-bar silhouette (alpha-only PNG) — derive
  from logo alpha channel.
Command sketch (CODEREA): Pillow `Image.open(logo.png)` → resize LANCZOS per
density → save `res/mipmap-*/ic_launcher*.png`; adaptive XML in
`mipmap-anydpi-v26/`; manifest `android:icon` + `android:roundIcon`.

---

## §4 PC→Android effectiveness mapping (26 feature groups)

PC mechanism (proven from bot strings): three layers —
(1) **Frida agents** in MEmu (`frida_ports` per instance, `SIMPLICITY_FRIDA`):
"native Build menu agent; opens, reads, closes", "request_army observe
(agent)", "clan_games_control.status (agent observe; nothing pressed)",
"village_caps.read (agent)", `capital_memory.read_capital_maps` (pointer
vectors with capacity/binding/level_index).
(2) **Root memory reads** (`memory_access.py`): `GameMemory.read/u64/u32/f32/
pointers`, libg.so base from `/proc/<pid>/maps` ("Expected one unambiguous
libg.so base"), build pins `official_x86_18_647_5` / `official_x86_19_32_4`
(ELF machine + code guards, page budget), `RootReads` via root shell
`/proc` page reads. Workers: `optimizer_1_state.state_reader` (+walls,
dialogs, android_windows), `optimizer_2_training.planner/actions/
clan_request`, `opus_1_navigation`.
(3) **ADB transport** (`AdbTransport.shell/deliver/game_pid/check_online`,
`adb.exe`): gesture delivery + `exec-out screencap` + uiautomator dump
(`dialog.xml`) for dialogs. MEmu multi-instance for parallel villages.

Android (no root): Accessibility `dispatchGesture` tap/swipe +
MediaProjection screenshot + template matching (OpenCV TM_CCOEFF_NORMED,
already in SQCOCBot) + optional OCR (ML Kit, not yet present). No memory
read, no /proc, no Frida attach to CoC process (needs root or repackaged
gadget — not viable), no multi-instance.

Verdicts: FULL = visual state sufficient, tap-only. PARTIAL = works but
visual guess/OCR replaces exact read; error-prone, needs calibration.
IMPOSSIBLE = equally-effective impossible without root/memory (or N/A).

| # | Group | PC mechanism | Android mechanism | Verdict |
|---|---|---|---|---|
| 1 | Home ready / travel / camera | state_reader + home_watch/entry_guard (memory window state) | screen-state templates (home/BB/capital/dialog) | PARTIAL |
| 2 | Collect resources | tap collectors (visual) | template tap collectors/mines | FULL* |
| 3 | Magic Snacks | snack_control.read (owned/active from memory) | open snack UI, template-tap use buttons; owned/active counts visual-only | PARTIAL |
| 4 | Castle request | request_army observe agent + planner (exact castle room/units) | request dialog taps; room/units visual estimate | PARTIAL |
| 5 | Donations | donate_probe/trace (chat state) | chat scroll + donate taps; order/reserve/max-taps visual | PARTIAL |
| 6 | Home upgrades | upgrade_village.scan native Build-menu agent (all lists, costs, times) + village_caps | build-menu navigation taps; picker needs cost/time OCR | PARTIAL |
| 7 | Helper Hut | helper_hut (agent read of helper state) | helper hut UI taps (start buttons) | PARTIAL |
| 8 | Hero equipment | hero_gear agent reads (levels, ores) | blacksmith UI taps; ore amounts OCR | PARTIAL |
| 9 | Home attacks (Farming) | farm_search + attack plans (loot read, deploy logic) | search screen loot OCR + heuristic deploy points | PARTIAL |
| 10 | Ranked attacks | ranked_control (state reads) | ranked UI taps + OCR counters | PARTIAL |
| 11 | Attack recording/replay/share/health | recorder/replay (gesture capture + memory health checks) | record accessibility gestures; replay on different base layout unreliable; health needs army state read | PARTIAL→IMPOSSIBLE for equal replay/health |
| 12 | Battle conditions/speed/end rules | battle_conditions/speed (battle state reads) | visual timers/templates (end-battle, FF buttons) | PARTIAL |
| 13 | Builder Base attacks | bb_attack recorder/replay + stats reads | BB deploy heuristic taps | PARTIAL |
| 14 | BB upgrades + walls | bb_upgrade agent (BB build menu lists) | BB build menu taps; wall levels visual | PARTIAL |
| 15 | Clan Capital raids | capital_memory.read_capital_maps (exact district %/capacities) + capital_status root reads | raid map templates; district destroyed % visual guess | PARTIAL |
| 16 | Capital Gold upgrades | capital_gold step (status reads) | capital upgrade UI taps | PARTIAL |
| 17 | Forge claim/craft + give | forge_control/capital_give (status reads) | forge UI taps | FULL* |
| 18 | Clan Games challenges | clan_games_control.status agent (points, challenge progress, no window) | games board templates + challenge OCR | PARTIAL |
| 19 | Multi-village rotation | sdk_accounts + HomeAccountReader (exact account IDs, saved list) | Supercell ID switcher UI taps; identity visual only; single instance | PARTIAL |
| 20 | Rewards (daily/star/TH/gift/graves) | home_rewards/free_gift/graves controls | reward dialog/button templates | FULL* |
| 21 | Watchdog / crash recovery | orchestrator checkpoint/control | local loop checkpoint (already in SQCOCBot BotLoop) | FULL (local) |
| 22 | Connection guard / keepalive | connection_guard (uiautomator dialog.xml + screencap) | dialog templates (connection_lost_dialog etc. already named) | FULL* |
| 23 | Emulator scan/claims | emulator_scan/instance_claims (MEmu instances) | N/A — no emulator on phone; single-instance only | IMPOSSIBLE (N/A) |
| 24 | Stats book | stats_book/attack_stats_store (from memory reads: loot, stars) | log own actions; loot/stars need OCR of result screens | PARTIAL |
| 25 | License / integrity | app_license + client_integrity (signed, 2090 files, server verify) | local-only stub (intentional; no server in SQCOCBot) | IMPOSSIBLE by design (not ported) |
| 26 | Workers (native state_reader/planner/actions/navigation) | Frida/root memory state + planners | screenshot state machine (TemplateMatcher + BotSteps) | PARTIAL |

FULL* = full only when the needed template exists and the button/state is
visually unambiguous; with current catalog-proxy templates these degrade to
PARTIAL in practice (see §5). Honest summary: **0 groups are equally
effective by default; ~5 FULL\* (tap-only), ~19 PARTIAL, 2 IMPOSSIBLE/N-A**
(#23 emulator, #25 license server) + #11 replay/health equal-effectiveness
impossible. Every PC "read" (resources+caps, builders free/total, research
timers, walls-by-level exact counts, castle room, capital district %, clan
games progress, saved accounts, snack inventory) becomes OCR/visual
estimation on Android — slower, resolution-sensitive, error-prone. This is
the core effectiveness gap; no amount of UI polish closes it without root.

---

## §5 Template reality + calibration design

Current state: 97 logical names (`TemplateLoader.TEMPLATE_NAMES`), resolved
via `mapping.json` to catalog-icon proxies (80/97 mapped per Phase D notes;
only `clan_castle` matches by basename). Catalog icons (building/unit art)
will essentially never match real CoC UI screenshots at usable thresholds —
steps degrade to "template absent, skip" (logged, no crash). This is the
#1 functional blocker, ahead of any UI work.

Real screenshot templates needed per screen state (crop = button/marker as
rendered in-game, at reference resolution):
- Village home: attack button, clan castle, builders-free marker, collector
  bubbles (gold/elixir/dark), star-bonus button, daily-reward button,
  shop free-gift, graves, treasure hunt, helper hut, hero gear/blacksmith.
- Dialogs: connection-lost, disconnect, other-device, rate-never, popup-close,
  reconnect, generic OK/confirm.
- Build menus: build-menu button, upgrade button + confirm, wall button +
  pay gold/elixir toggles, lab/pet-house entries, gear swap/confirm,
  apprentice/lab-assistant start, BB build menu + BB wall pay.
- Clan: clan chat button, donate button, request button + send, remove-
  unneeded, castle cake, clan games button + challenge/claim, games live marker.
- Capital: capital button, attack button, attacks-left marker, deploy point,
  spell button, fast-exit, contribute + confirm, hall upgrade, upgrade +
  confirm, forge button + claim/craft + confirm.
- Battle: find-match, battle button, deploy points (L/R/top), hero ability,
  spell buttons, end-battle, fast-forward, army-ready markers (home + BB),
  BB attack button, BB hero ability, BB deploy point, ranked button +
  ranked attack, snack icons (13), loot cart, clock tower, boat button,
  storages full/almost-full markers, star-bonus claimed marker.
- Deploy points are NOT templates — they are relative-coordinate heuristics
  per base side; store as normalized points, not images.

Calibration capture flow (in-app wizard, CODEREA to build):
1. Grant MediaProjection (existing CaptureService) → live preview surface.
2. Step list = screen states above; prompt: "Open CoC → go to <screen>,
   then tap Capture".
3. Capture frame → crop editor: drag rectangle (stored as normalized
   0–1 coords + device px size), label picker (97 names + custom), optional
   ROI note.
4. Save PNG/WebP to app-private `templates/user/<name>.webp` + manifest entry
   (device model, resolution, DPI bucket, game version, timestamp).
5. Test-match button: run matcher on current frame, overlay score/bbox,
   threshold slider (default 0.8 TM_CCOEFF_NORMED), accept/reject.
6. Multi-scale: matcher already supports multi-scale; capture at native res,
   store scale factor; ship reference-device defaults (1080p-class) +
   user-calibration overrides win over shipped.
7. Export/import calibration pack (zip) for sharing across devices.

Best-practice refs (websearch): OpenCV `matchTemplate` TM_CCOEFF_NORMED +
multi-scale pyramid is standard for game UI bots (steve1316/android-cv-bot-
template: MediaProjection + OpenCV + AccessibilityService reference impl);
Android 14+ requires `mediaProjection` FGS type + per-session consent
(developer.android.com FGS types / MediaProjection docs). Gesture timing:
`dispatchGesture` with `GestureDescription` stroke duration 50–150ms taps,
300–600ms swipes + jitter (see §7).

---

## §6 Compatibility matrix + minSdk recommendation

Current SQCOCBot: minSdk 26 / targetSdk 35 / compileSdk 35
(`android/app/build.gradle.kts`). Manifest already correct for modern APIs:
`FOREGROUND_SERVICE_MEDIA_PROJECTION` + `foregroundServiceType="mediaProjection"`
(API 34+ requirement), `POST_NOTIFICATIONS` declared.

| API / version | Issue | Guard |
|---|---|---|
| 21–23 (Android 5–6) | No `dispatchGesture` (API 24+); MediaProjection exists (21+) but gesture injection impossible without root | Exclude (see minSdk) |
| 24–25 (Android 7) | dispatchGesture OK; WebP lossless decode OK (18+); FGS types N/A | Works |
| 26–28 (Android 8–9) | Current minSdk floor; scoped storage N/A; notification channels required (26+) | Works; channels needed |
| 29 (Android 10) | Scoped storage; MediaProjection consent per session | App-private dirs only (already); re-consent flow |
| 31 (Android 12) | FGS launch restrictions from background; exact-alarm permission if used | Start FGS from foreground UI only (already); avoid exact alarms |
| 33 (Android 13) | POST_NOTIFICATIONS runtime permission | Request at runtime; degrade gracefully if denied |
| 34 (Android 14) | FGS type mandatory (`mediaProjection`); single-use MediaProjection token; partial screen-share option | Type declared ✓; re-grant after stop/reboot (BootReceiver already re-arms via notification) |
| 35 (Android 15) | Stricter FGS/background rules; 16KB page size for native libs (OpenCV AAR) | Verify OpenCV AAR alignment in Actions build |

Recommendation: **keep minSdk 26, targetSdk 35.** Justification: API 24
(dispatchGesture floor) gains <2% devices over 26 and costs gesture-edge
cases; 26 (Android 8.0, 2017) covers ~98% of active devices; androidx
core-ktx 1.13.1 / material 1.12.0 comfortably support 26. Dropping to 24 is
possible later with `Build.VERSION` guards; dropping below 24 is NOT viable
(no gesture API). Guards to add: runtime POST_NOTIFICATIONS request (33+),
`startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` when
SDK≥34 (or rely on manifest type + `ServiceCompat`), battery-optimization
exemption prompt (API 23+, critical on Honor/Xiaomi — see §7), WebP decode
via BitmapFactory (OK 26+; lossless WebP needs 18+).

---

## §7 Forced-stop + detection surface (honest)

Forced-stop risks (availability, not detection):
- OEM battery killers (Honor/Huawei, Xiaomi, Oppo, Vivo aggressively kill
  background FGS/accessibility): mitigate with `REQUEST_IGNORE_BATTERY_
  OPTIMIZATIONS` prompt + user guidance to whitelist autostart/battery =
  "unrestricted". Cannot be fully prevented programmatically.
- Android 13+ user-dismissible FGS notification: service keeps running but
  user may think it stopped; keep overlay controls as secondary path.
- MediaProjection token single-use (14+): stop/reboot/process-death loses
  consent; BootReceiver re-arm notification exists — user must re-grant.
  Loop thread crash = silent stop; add crash-restart of loop (watchdog
  local, group #21 FULL).
- Accessibility service killed by system under memory pressure: monitor
  `onInterrupt`/bind state, surface in UI.

Detection surface (CoC anti-cheat / ToS):
- AccessibilityService is enumerable (Settings → Accessibility; any app can
  query enabled services). Overlay window (`SYSTEM_ALERT_WINDOW`) visible.
  MediaProjection shows cast/screen-share icon in status bar (14+ partial
  share hides some UI but icon remains). Package name `com.sqcocbot.app`
  visible. Gesture timing regularity (fixed delays, exact template-center
  taps) is a statistical fingerprint.
- Plainly: **no-ban / no-detection cannot be guaranteed.** Automating CoC
  violates Supercell ToS regardless of method (PC Frida version included);
  account ban risk is inherent and borne by the user. SQCOCBot has SMALLER
  surface than PC version (no Frida agent in game process, no root, no
  memory reads) but accessibility+overlay+projection surface remains.

Risk-reduction measures only (no evasion guarantee): randomized tap jitter
(± few px around center), variable stroke durations (taps 50–150ms, swipes
300–600ms with easing), randomized inter-action delays (log-normal-ish,
occasional pauses), session/step limits honored, stop-on-anomaly (unknown
dialog → pause + notify, never blind-tap), no background FGS launch tricks,
transparent disclosure in onboarding (ToS risk warning). Do NOT add:
root/Frida attach, package spoofing, signature bypass — out of scope and
higher risk.

---

## §8 Unrecoverable items

- QML source/layout/animations (compiled `_ui_qrc`); exact pixel geometry.
- 14th THEMES key name + 6th RES key name (values recovered, names inferred).
- Exact PC algorithms/thresholds (attack placement, upgrade scoring, search
  filters) — names/docstrings only (checklist §5).
- app-settings.json full defaults beyond proven names.
- Whether QML variant had any swipe (no evidence found; absence in strings
  is strong but not absolute proof for compiled QML).
- `AdbTransport.deliver` internals (gesture encoding) — name + shell +
  screencap proven; exact `input tap/swipe` strings not present in strings
  dump (likely constructed dynamically).

Handoff: PLANNEREA blueprint inputs = §1 tokens (direct theme/font/component
spec), §2 drawer-primary nav decision, §3 icon conversion (logo.png master),
§4 verdict table (scope honesty: PARTIAL-heavy), §5 calibration wizard as
Phase F prerequisite before any effectiveness claim, §6 keep minSdk 26 +
guards, §7 battery-whitelist onboarding + jitter/delay policy + ToS warning.
CODEREA: theme attrs from §1.1, res/font wiring (Lilita/Nunito), icon gen,
calibration wizard. CHECKEREA: verify token values against this file, icon
densities, manifest FGS type, no root/Frida additions.
