# SQCOCBot Architecture

## Overview

SQCOCBot is an on-device Android automation bot for a mobile strategy game:

```
MediaProjection (CaptureService) ──frames──▶ TemplateMatcher ──hit──▶ BotAccessibilityService (tap/swipe)
        ▲                                            ▲
        │                                            │ templates (.webp)
   MainActivity (start/stop, permission)      assets/images/** (976 files)
   OverlayController (floating toggle)        assets/catalogs + data (JSON/CSV)
```

Python core (`core/`) is the reference/testable implementation of the same
loop: `idle -> scan -> act -> verify` (`core/bot_loop.py`), driven by
`core/matcher.py`. It runs in Termux for development and tests; the Android
app reimplements the matcher natively (below).

## Matcher bridge decision

**Decision: native Kotlin matcher on-device; Python matcher is the dev/test
reference. No Python runtime is embedded in the APK.**

Rationale:

- Embedding CPython + numpy/Pillow in an APK is heavy and fragile on
  Termux-built projects; the loop only needs template matching + gestures.
- `TemplateMatcher.kt` mirrors `core/matcher.py` semantics exactly:
  normalized cross-correlation (TM_CCOEFF_NORMED), threshold, ROI,
  multi-scale. Same `(found, x, y, score)` contract.
- OpenCV (`org.opencv:opencv`) is used when its native lib loads
  (`OpenCVLoader.initLocal()`); otherwise a pure-Kotlin NCC fallback runs.
  This keeps the APK buildable even where the OpenCV AAR is unavailable —
  remove the dependency line and the fallback becomes primary.
- Templates are the migrated `.webp` assets. Android `BitmapFactory`
  decodes WebP natively (API 26+; minSdk is 26).

Trade-off: two implementations to keep in sync. Mitigation: the Python
tests define expected behavior (exact-match location, ROI offset,
multi-scale); port new cases to a Kotlin unit test when adding features.

## Components

| Piece | Role |
|---|---|
| `MainActivity` | Permission flow (Accessibility + MediaProjection), start/stop |
| `CaptureService` | Foreground service; VirtualDisplay → `latestFrame` Bitmap |
| `BotAccessibilityService` | `dispatchGesture` tap/swipe; singleton instance |
| `TemplateMatcher` | OpenCV or Kotlin NCC; `(found,x,y,score)` |
| `OverlayController` | `SYSTEM_ALERT_WINDOW` floating start/stop |
| `SettingsActivity` | Stub: threshold/interval/template toggles |
| `core/matcher.py` | Reference matcher (OpenCV if present, else numpy NCC) |
| `core/catalog.py` | Loads building/clan-games catalogs + data JSON |
| `core/bot_loop.py` | State machine; injectable device (MockDevice in tests) |
| `tools/migrate_assets.py` | Allowlist copy from local source setup → `assets/` + MANIFEST |

## Assets

`tools/migrate_assets.py` copies only: image assets (976 `.webp` + icons/
fonts), catalogs (`building_catalog.json`, `clan_games_catalog.json`,
`clan_games_tasks.csv`, `clan_games_texts.csv`), data JSON
(troop-targets, defense-ranges, spell-data, game-names), the settings
*example* (schema), and i18n JSON. It writes `assets/MANIFEST.json`
(per-file sha256) and refuses to finish if forbidden upstream markers
appear in copied text files. No upstream endpoints, license material, or
integrity hashes are reused — SQCOCBot is an independent implementation
using game image/catalog data only.

## State machine

`idle -> scan -> act -> verify -> done|error -> idle`

Scan captures a frame and tries templates in order; first hit wins.
Act taps the template center (or a custom action). Verify re-captures and
checks the template disappeared (configurable). Failures return to idle
with the result recorded — no blind retries.

## Not yet implemented (stubs)

- None in the wiring path (Phase D complete, below). Remaining limits
  are the plan's honest ones: functional parity, not pixel parity;
  MediaProjection consent is per-session (Android 14+).

## Phase B — engine features (Python core + Kotlin mirror)

Python core is the reference implementation; Kotlin mirrors it 1:1.

- `core/device.py` — injectable device (`screenshot/tap/swipe/wait_for`) +
  `MockDevice` (screen queue, tap callback) for tests.
- `core/features/` — 26 feature groups (checklist §3), one module per group:
  home_ready, collect, snacks, request, donate, upgrades, helper_hut,
  hero_gear, home_attacks, ranked, attack_record (plan JSON in/out, replay,
  health), battle_conditions, bb_attacks, bb_upgrades, capital_raids,
  capital_gold, forge, clan_games, multi_village, rewards, watchdog,
  connection_guard, emulator_claims, stats_book, license_integrity (local
  only — no server), workers (state_reader/planner/actions/navigation).
  Every step is settings-gated (`FeatureStep.execute` enforces the gate),
  matcher-driven (templates from `assets/`), and re-reads settings per step.
- `core/steps.py` — the 13 RealSteps registry in turn order
  (HomeReady, Collect, Snacks, Request, Donate, Upgrades, Attacks, Capital,
  CapitalGold, BuilderBase, Ranked, Villages, ClanGames) + support steps.
  Note: the `attack_record` step exists and is tested but is intentionally in
  neither registry — replay runs inside HomeAttacks' recorded strategy
  (`settings._attack_plan`), not as a standalone turn step.
- `core/turn.py` / `core/checkpoint.py` / `core/control.py` — turn loop with
  per-step settings reload, per-village checkpoint (never blindly repeat a
  spending step after a crash; battle crash waits), pause/stop at step
  boundaries.
- Kotlin mirror: `BotSteps.kt` (same steps/gates/template names, real logic
  via `TemplateMatcher`), `BotLoop.kt` (turn loop + checkpoint + control),
  `SettingsStore.loadRaw` + `mergeSettings` (raw-prefs merge, no
  default-stomp), `VillageProfileStore.loadSettingsRaw`. `AndroidDevice`
  wraps CaptureService frames + accessibility gestures.

Kotlin deferrals: none for Phase B logic. Remaining Android wiring
(template loading from assets into Bitmaps, CaptureService -> BotLoop
threading) is Phase D scope, not a Phase B deferral.

## Phase C — Android UI (full parity)

**Decision: keep the View/XML stack (no Compose migration).** One
Fragment per page under `android/.../app/ui/` (13 pages + BotManager +
Onboarding), hosted by `MainActivity` in a `DrawerLayout` +
`NavigationView` (new dep `androidx.drawerlayout:1.2.0` — required by
the drawer host; material/appcompat already pulled it transitively,
now declared explicitly). Every control binds to a Phase A settings
key via `BasePageFragment` helpers (toggle/check/slider/intInput/
textInput/dropdown) and saves on change; settings lock while the bot
runs. Strings are generated by `tools/gen_strings.py` (17 langs,
1,738 keys) and per-page text lists by `tools/gen_page_texts.py`;
`tools/audit_parity.py` proves 0 unmapped (see
`docs/PARITY_EXCEPTIONS.md`). Tray → foreground-service notification
with Pause/Stop actions; overlay gains Pause/Stop/End-battle.
Local proof: `kotlinc` vs android-35 `android.jar` + androidx stubs
compiles the full tree (exit 0); the Gradle/Actions build is the
real compile (Phase E).

## Phase D — CaptureService → BotLoop → Accessibility wiring

End-to-end, no placeholders in the wiring path:

```
MainActivity (MediaProjection consent) ──▶ CaptureService (foreground)
  capture thread (HandlerThread "capture"): ImageReader frames ──▶ latestFrame (volatile Bitmap)
  loop thread ("botloop"): TemplateLoader ──▶ BotLoop.runLoop ──▶ AndroidDevice
      AndroidDevice.screenshot() = latestFrame
      AndroidDevice.tap/swipe    = BotAccessibilityService.dispatchGesture (null-safe, logged)
```

- **Threading model.** Three threads, one shared control. The capture
  thread only publishes the latest frame. The loop thread runs
  `BotLoop.runLoop`: per step it re-reads settings (`loadRaw` +
  `mergeSettings` with the loaded village's raw `settings.json` on
  top), checkpoints spending steps only when they will actually run,
  and honors pause/stop/end-battle at step boundaries. Pause parks the
  loop thread (polls the shared control); resume from any path
  continues the SAME loop instance. UI threads (MainActivity buttons,
  overlay, foreground-notification actions, Activity Log pause/resume)
  all flip the single `BotUiState.control` instance — there is no
  second control anywhere. End-battle is request-only
  (`BotUiState.endBattleNow` → `control.requestEndBattle()`): the loop
  consumes it after the current step, `runLoop` exits, and
  `CaptureService` `stopSelf()`s from the loop thread's `finally` —
  never an immediate `stopService`/`stopSelf` from a control path
  (that would race `onDestroy` against the running step).
- **Template loading.** `TemplateLoader.kt` (mirror:
  `core/template_loader.py`) decodes `.webp` assets with
  `BitmapFactory`, caches by logical name, and resolves mapping-first:
  `assets/templates/mapping.json` (generated by
  `tools/gen_template_mapping.py`) maps each of the 97 logical names in
  `TEMPLATE_NAMES` to a real asset copy under `templates/` (exact /
  synonym / proxy — the shipped `images/**` tree is a catalog tree, not
  UI screenshots, so only `clan_castle` matches by basename) or to null
  with a documented reason; names absent from the mapping fall back to
  `templates/` overrides, then basename match under `images/**`. A
  missing, unmapped, or undecodable template is logged and skipped
  (steps treat it as absent) — never a crash. `TEMPLATE_NAMES`
  enumerates every name the steps look up (test-guarded against
  `BotSteps.kt`); coverage is test-guarded in
  `tests/test_template_mapping.py`.
- **Control paths.** MainActivity Start/Pause/Resume/Stop/End-battle,
  overlay buttons, and the foreground notification
  (Pause/Resume/Stop/End battle) all drive the same loop. Closing the
  UI never stops the bot. `BootReceiver` (wdBoot): on BOOT_COMPLETED,
  if `prefs.wdBoot` is on and the bot was running at shutdown
  (persisted flag), it posts a re-arm notification — MediaProjection
  consent does not survive reboot (Android 14+), so the loop restarts
  only after the user re-grants capture via MainActivity.
- **Python parity.** `core/turn.py::run_loop` mirrors
  `BotLoop.runLoop` (pause peek + park, end-battle consume,
  checkpoint-only-when-running, per-step settings re-read);
  `tests/test_phase_d_wiring.py` proves capture→load→loop→device
  end-to-end with synthetic frames plus static Kotlin wiring checks.
- **Phase C LOW fixes.** UiCommon KDoc now matches the real
  guard-revert+toast lock; destructive buttons (Statistics Reset,
  Activity Log Clear) use `guardDestructive` (lock + confirm).
  BotManager Rename is a prompt dialog; Move-here switches the loaded
  account AND persists it at the front of `derived.villages`
  (Load is session-only). Activity Log Pause/Resume drive the real
  shared control. Statistics period selector is a real filter over
  `stats.jsonl` (`at` epoch: today/week/all-time).
- **Compile proof.** `kotlinc` full tree vs android-34 `android.jar`
  + extracted AAR `classes.jar` + androidx stubs → exit 0 (same
  approach as Phase C; Gradle/Actions remains the real build).

- **F2 navigation (BLUEPRINT_V03 §3).** Swipe = `GestureDetector` on the
  page host (NOT ViewPager2 — blueprint explicitly rejects it: pages are
  programmatic fragments and Statistics self-replaces on period change,
  so pager hosting would force a risky refactor; no new dependency).
  Guards: |dx| > 120dp, velocity > 200dp/s, |dx| > 2|dy|, left-edge 24dp
  reserved for DrawerLayout, disabled with EditText focused / SeekBar or
  HorizontalScrollView drag / `prefs.swipeNav` off (default ON, Settings
  toggle). Drawer + swipe sync through `MainActivity.showPageAt` (checked
  item, TopBar Lilita title, page dots). Navigation always allowed while
  running (controls lock, not navigation). Per-page vertical scroll via
  `NestedScrollView` wrap in `BasePageFragment.scrollWrap`.
- **F2 drawer polish.** 280dp NavigationView, `nav_header.xml` (launcher
  adaptive icon + SQCOCBot + version), selected item = `bg_nav_item_checked`
  (sqSel fill + sqAccent stroke), themed scrim via sqBg2 background.
- **F2 per-page design.** `UiCommon` section() opens a Card container;
  controls land in the current Card; inputs use `Widget.SQCOCBot.Input`,
  sliders `Widget.SQCOCBot.ProgressBar`, body text Nunito base style;
  Dashboard/Statistics get StatTiles + ProgressRing. Phase C bindings
  unchanged (audit_parity 0).
- **F2 gradient fix.** `bg_btn_primary` / `bg_btn_stop` / `bg_radial_chip`
  (+ pressed/hover variants) now render true 3-stop gradients via
  `centerColor` (primary deep->accent->accent2; stop
  #ff8f8f->#e5484d->#a3242a; radial center #8fd0ff -> edge #1f6fd1).
- **F2 font rename.** `res/font/lilita_one.xml` + `nunito.xml` renamed to
  `lilita_one_family.xml` / `nunito_family.xml` (basenames collided with
  the TTF self-references — aapt2 link fails on the duplicate name);
  styles reference `@font/lilita_one_family` / `@font/nunito_family`,
  the TTFs keep `@font/lilita_one` / `@font/nunito`.

## Phase F3 — Calibration wizard + template packs + OCR (BLUEPRINT_V03 §6-§7)

Effectiveness prerequisite: without user-captured templates the shipped
catalog proxies (80/97 mapped) essentially never match real CoC screens,
so FULL* groups degrade to PARTIAL. F3 ships the capture→crop→label→
test-match→save flow, the per-device pack format, and ML Kit OCR wiring
(template-first, OCR-second, guess-last with logging).

### Wizard flow (Emulator page, `ui/Pages3.kt` + `Calibration.kt`)

1. Pick a template name from the 97 `TEMPLATE_NAMES` (spinner).
2. Open the game screen, tap **Capture** — grabs
   `CaptureService.latestFrameForUi()` (the live MediaProjection frame;
   null with an explanatory message when capture is not running).
3. Drag a rectangle over the preview (`CropOverlayView`): touch drag
   draws a dimmed-outside selection; stored as normalized 0–1 coords
   against the *frame* (not the view). While dragging,
   `CropTouchState.active` blocks page swipe (BLUEPRINT §3 guard).
4. Threshold slider (50–99%, default 80% = matcher default).
5. **Test match**: `Calibration.testMatch` runs TemplateMatcher on the
   current frame; shows found/not-found + score + bbox.
6. **Save**: crops the Bitmap, writes `<name>.webp` (PNG fallback) into
   the active device pack and merges the entry into `pack.json`
   (`calibrated=true`, `source=calibration`, device profile fields).

Logic layer is mock-frame testable: `core/calibration.py`
(`normalize_rect`, `rect_to_pixels`, `crop_frame`, `calibrate`,
`CalibrationPack`) mirrors `Calibration.kt` 1:1;
`tests/test_calibration.py` proves the round-trip on synthetic frames.

### Pack format + precedence

```
filesDir/templates/packs/<device-profile>/     (profile = model-WxH-DPIbucket)
    pack.json   {version:1, profile, device{model,width,height,dpi,app_version},
                 entries[{name,file,rect_norm[4],threshold,scale,created,
                          calibrated:true,source:"calibration"}]}
    <name>.webp|png
```

`TemplateLoader` (Kotlin + `core/template_loader.py`) precedence:
**active calibrated pack > `templates/<name>.webp|png` override >
mapping.json > basename under `images/`**. Pack crops are excluded from
the basename index (they resolve only via the active pack). Calibrated
entries carry their own threshold (`thresholdFor` / `threshold_for`),
which flows into `StepContext.thresholds` (CaptureService →
BotLoop → ctx) and wins over the global 0.8. Pack switching: Settings
page spinner bound to `prefs.templatePack` ("" = shipped defaults);
CaptureService activates it at loop start. Export/import (zip sharing)
is NOT in F3 scope — packs are app-private files; sharing needs a
file-picker flow (tracked for F6).

### OCR decision + wiring (BLUEPRINT §6)

**ML Kit Text Recognition v2** `com.google.mlkit:text-recognition:16.0.0`
(bundled Latin model) — on-device, no network at runtime, no tessdata
downloads, no native `.so` of our own (avoids 16KB page-size risk).
Tesseract rejected (per-language tessdata, native alignment risk).
Honest caveat: the artifact resolves through Google Play Services at
install/build time in the Actions Gradle build; recognition itself
needs no network and no Play Services model download (bundled model).
If ML Kit is unavailable at runtime, `OcrReader` returns empty/null and
steps fall back to template/guess with logging — never a crash.

- Kotlin: `OcrReader.kt` (`readLines` with normalized bounds,
  `readAmount/readDuration/readPercent/readCountPair`, pure parsers
  mirroring `core/ocr.py` exactly). Blocking `Tasks.await` with a 10s
  timeout on the loop thread.
- Python: `core/ocr.py` — same parsers (unit-tested) + `OcrReader`
  interface; default engine is pytesseract when importable + tesseract
  binary present, otherwise interface-only returning `[]` (logged once,
  documented reason: Termux CI has no tesseract; Android uses ML Kit).
- Gating: `prefs.ocrOn` (default ON) + Settings toggle; OCR regions are
  calibrated rects (`ctx.ocr_rects`) with full-screen fallback.

### Per-group mechanism upgrades (template-first, OCR-second, guess-last)

| # | Group | Mechanism now (F3) | Still missing calibration data |
|---|---|---|---|
| 1 | Home ready/travel/camera | screen-state templates (unchanged) | home_village/popup_close crops |
| 2 | Collect (FULL*) | template taps + OCR resource-counter verify (`ocr_resources=`) | collector crops |
| 3 | Magic Snacks | snack template taps (unchanged) | 13 snack crops |
| 4 | Castle request | dialog template taps (unchanged) | request/cake crops |
| 5 | Donations | chat scroll + donate taps (unchanged) | donate button crop |
| 6 | Home upgrades | build-menu taps + OCR builders-free pair (0 free → no spend) + OCR timer | upgrade/confirm crops, builders rect |
| 7 | Helper Hut | hut UI template taps (unchanged) | helper crops |
| 8 | Hero equipment | blacksmith taps + OCR ore balance (logged) | gear crops, ore rect |
| 9 | Home attacks | loot OCR vs `attacks.min_loot` (skip low loot) + heuristic deploy | loot rect, deploy points |
| 10 | Ranked attacks | army-ready template + OCR daily counter (logged) | ranked crops, counter rect |
| 11 | Attack record/replay/health | recorded gestures (unchanged) | — (equal replay impossible) |
| 12 | Battle conditions/speed/end | visual timers/templates + OCR battle timer fills state when caller supplies none | timer rect |
| 13 | BB attacks | BB deploy heuristics (unchanged) | BB crops |
| 14 | BB upgrades+walls | BB menu taps + OCR wall level (when no profile read) | wall crops, level rect |
| 15 | Capital raids | raid map templates + OCR district % (logged) | district rect |
| 16 | Capital Gold upgrades | upgrade taps + OCR capital-gold balance (logged before spend) | gold rect |
| 17 | Forge (FULL*) | forge UI template taps (unchanged) | forge crops |
| 18 | Clan Games | board templates + OCR games % (logged) | games rect |
| 19 | Multi-village | Supercell ID switcher taps (unchanged) | account crops |
| 20 | Rewards (FULL*) | dialog/button templates (unchanged) | reward crops |
| 21 | Watchdog (FULL local) | local checkpoint (unchanged) | — |
| 22 | Connection guard (FULL*) | dialog templates (unchanged) | dialog crops |
| 23 | Emulator scan/claims | N/A phone | — |
| 24 | Stats book | own-action log + OCR result-loot read | result rect |
| 25 | License/integrity | local stub by design | — |
| 26 | Workers | TemplateMatcher+BotSteps state machine (unchanged) | per-screen crops |

FULL* groups (2/17/20/22) verify their tap sequences against the
calibrated-templates path: with a calibrated crop present the matcher
hits at the pack threshold; without one they degrade to PARTIAL exactly
as before (logged skip, no crash).

### Compile proof

`kotlinc` full tree vs android-35 `android.jar` + phase-f2 AAR cp +
OpenCV stubs + ML Kit stubs (javac-compiled in
`$PREFIX/tmp/opencode/phase-f3/mlkit-stubs-classes`) → exit 0.
Gradle/Actions remains the real build (ML Kit AAR resolves there).

## Phase G4 — Shizuku S2 shell input + S3 headless watchdog (BLUEPRINT_V031 §3)

### S2 — ShellInput (core/shell_input.py + ShellInput.kt)

`input tap X Y` / `input swipe x1 y1 x2 y2 ms` run through the
Shizuku UserService (shell uid 2000, INJECT_EVENTS), so taps keep
landing even when MagicOS turned the AccessibilityService off after
a kill (REA §B.2 #2 — the a11y-off-after-kill path, the key win).
The app stays 100% functional without Shizuku: `inputMethod` pref
(auto / input / accessibility) gates the path; auto uses shell when
Shizuku is ready and falls back to accessibility otherwise; explicit
`input` still falls back to a11y when Shizuku dies mid-run; explicit
`accessibility` never uses shell.

- **Command generation:** `tapCommand` / `swipeCommand` build exact
  argv lists; coordinates are clamped to the display (shell `input`
  rejects negatives) before the command is built.
- **Jitter/delay (F4/F5 parity):** tap center offset ±jitterPx,
  swipe duration randomized in [swipeMinMs, swipeMaxMs] when the
  caller passes null — the SAME Hardening logic as the a11y path, so
  the fingerprint story is identical (the shell sees plain pixels).
- **Screen-off guard:** taps/swipes are dropped while the screen is
  off (injected taps would hit the Keyguard) — same rule as S1.
- **Animations:** while shell input is active the three scales
  (`window/transition/animator_animation_scale`) are set to 0; the
  PREVIOUS values are captured first (`settings get global`) and
  restored on disable/stop (never a hard 1.0 clobber). `null`/
  garbage reads fall back to the platform default 1.0.

### S3 — Headless watchdog (core/watchdog_restart.py + WatchdogRestart.kt)

The restart executor runs shell-side (UserService `restartHeadless`,
shell uid) — `am start-foreground-service` is exempt from the
per-app background-FGS-start restriction (REA §B.2 #3). The DRIVER
is app-side: `WatchdogDriver` ticks every 10 s on a HandlerThread,
polls `pidof` through the same binder, and dispatches
restart/notify/disarm through the backoff ladder (G4 gate fix #2 —
the first G4 cut armed the state machine but nothing polled).

Honest limit: an app-side ticker cannot observe its OWN process
death (if the process dies, the ticker dies with it) — it covers
service-level restarts while the process lives. Full survive-an-
OEM-kill needs the shell-side loop (device-experiment item #4 below).

- **Backoff:** exponential 1→2→4→8→16→32→60 s cap; the attempt
  counter resets after a healthy run (service up ≥ 90 s), so
  transient kills do not exhaust the budget. A raising poll (dead
  binder) burns no budget (unobservable ≠ dead).
- **Bounded:** after MAX_RETRIES (5) failed starts the watchdog
  notifies once ("watchdog gave up") and disarms — never an infinite
  restart loop. State machine: armed → triggered → restarting →
  failed (notify + disarm).
- **Kill-switch:** user stop → `watchdogDriver.stop()` + ticker
  teardown in onDestroy — a stopped bot is NEVER resurrected.
- **Headless start:** `am start-foreground-service -n
  com.sqcocbot.app/.CaptureService --es action HEADLESS` (fallback
  `am start-service`). Headless = no MediaProjection extras → the
  service runs S1 screencap + S2 shell input with zero consent. The
  headless path requires Shizuku ready (screencap needs it); without
  it the service posts the re-grant prompt (G1 #1 rule intact —
  never promote FGS without a grant). The headless intent is
  detected BEFORE the consent guard and passed into `decideOnStart`
  (gate fix #1: the guard used to fire regrantAndStop first, making
  startHeadless unreachable).

### FGS-type decision for headless promotion (A14+ device experiment)

Headless restart has NO MediaProjection grant, so the FGS type for
the promotion must not require one. Decision (fgsTypeDecisionG4):
**specialUse** when no grant is alive (no time cap; the app is
sideloaded/F-Droid, so the Play justification form is irrelevant);
**mediaProjection** only on the legal start path where a grant
already exists. `dataSync` has the 6 h/24 h cap (worse); the
`shortest`/phone-call types are wrong semantically.

**Device experiment (Honor 200 Pro, MagicOS 8/9, Android 14/15) —
run before S3 ships enabled:**

1. **Which FGS type starts headlessly on A14+?** Test matrix:
   - `mediaProjection` type WITHOUT a grant (expect: SecurityException
     or silent demotion — the very thing we avoid).
   - `specialUse` type, no grant (expected winner).
   - `dataSync` type (6 h cap — measure how long it survives).
   - plain `am start-service` + self-promote via `startForeground`.
   Exact commands (adb shell, Shizuku NOT required for the probe):
   ```
   adb shell am start-foreground-service -n com.sqcocbot.app/.CaptureService \
       --es action HEADLESS --ez headless true
   adb shell am start-service -n com.sqcocbot.app/.CaptureService \
       --es action HEADLESS --ez headless true
   adb logcat -d | grep -iE "ForegroundServiceStartNotAllowed|SecurityException|sqcocbot"
   adb shell dumpsys activity services com.sqcocbot.app | grep -iE "isForeground|fgsType"
   ```
   Record: which type the service survives as foreground, and the
   exact exception (if any) per type.
2. **SELinux read of the shell-written screencap file** (S1 data
   path): can `untrusted_app` read `/data/local/tmp/sqcocbot_screencap.*`?
   ```
   adb shell run-as com.sqcocbot.app ls -la /data/local/tmp/ | grep sqcocbot
   adb shell run-as com.sqcocbot.app cat /data/local/tmp/sqcocbot_screencap.raw > /dev/null; echo $?
   ```
   (0 = readable; the capture fallback chain covers a blocked read.)
3. **screencap latency** at native resolution (1080p vs 1.5K), raw
   vs PNG — decide the default format:
   ```
   adb shell "time screencap /data/local/tmp/x.raw"
   adb shell "time screencap -p /data/local/tmp/x.png"
   ```
4. **MagicOS killing the Shizuku daemon itself** (expected: no — it
   is a shell process, not an app): kill the bot, wait 2 min, check
   `adb shell pidof com.sqcocbot.app` is empty while the UserService
   still restarts it.
5. **Exact sticky-crash exception** via logcat (confirms REA #1):
   ```
   adb logcat -d | grep -iE "ForegroundServiceStartNotAllowedException|SecurityException" | grep sqcocbot
   ```

### G4 gate fixes (CHECKEREA FAIL items 1-6)

1. **BLOCKER headless reachability:** `decideOnStart(..., headless)`
   — the headless intent (detected before the guard) skips the
   consent requirement; the mediaProjection-without-grant rule is
   untouched (promotion type stays inside each branch: consent path →
   mediaProjection, headless path → specialUse).
2. **HIGH poll driver:** `WatchdogDriver` + CaptureService ticker
   (10 s HandlerThread): `pidAlive` → `onPoll` → `restartHeadless`
   with backoff; kill-switch disarms on stop; teardown paired in
   onDestroy. Behavioral tests drive death → restart ×5 → notify →
   disarm, stop-disarms, healthy-reset, dead-binder-burns-no-budget.
3. **MEDIUM exec exit code:** AIDL `execChecked` returns the exit
   code (-1 = call failed); the gesture exec checks `== 0` (the old
   `exec(...) != null` was true for every live binder). Failed tap →
   a11y fallback on the same gesture.
4. **MEDIUM per-gesture input decision:** `shellInputForGesture()`
   re-runs `inputDecision` per gesture (live Shizuku readiness +
   a11y state); mid-run Shizuku death routes the NEXT tap to a11y;
   the a11y monitor's `shellActive` uses the same live decision.
5. **MEDIUM restore-anim order:** restore-first-then-null; binder
   dead at stop → scales persisted to prefs (`savedAnimScales`), and
   the next start consumes them BEFORE the live `settings get`
   capture (the device still holds the stuck 0.0 scales).
6. **LOW:** `decideCrash` echoes the flag as `shellSideRestart`
   (auto-restart policy unchanged); dead `TAP_DURATION_MS_G4` const
   removed (`input tap` takes no duration); `shell_input.py`
   midpoint-clamp dead code removed (endpoint-only clamp, Kotlin
   parity).

### Compile proof (G4)

`kotlinc` full tree vs android-34 `android.jar` + real Shizuku
13.1.5 api/provider jars + phase-f2 AAR cp + OpenCV/ML Kit stubs +
patched R.java (+6 g4_* string ids) → exit 0 (151 classes, new
ShellInput / ShellWatchdog / WatchdogRestartKt / extended
ShizukuScreencapService). Gradle/Actions remains the real build.

## Phase G5 — Shizuku S4 boot coordination + settings/status UI (BLUEPRINT_V031 §3)

### S4 — Boot coordination (core/boot_coord.py + BootCoordination.kt)

BootReceiver (BOOT_COMPLETED) keeps the G1 #7 freshness gate
(wasRunning flag + timestamp + version) and adds the Shizuku
decision (`boot_start_decision`): wdBoot off / not running / stale
flag / Shizuku gate OFF -> the classic re-grant prompt (unchanged
G1 flow); gate ON + Shizuku ready -> headless-offer copy; gate ON +
off -> guide copy (start Shizuku first — tap Start in the app, or
trusted-Wi-Fi auto-start on Android 13+). For the two Shizuku paths
the receiver sets the `pending_boot_start` flag (timestamp +
version, same freshness rules). MainActivity consumes it on first
launch (`consumeBootStart`): the Shizuku state is RE-PROBED at
consume time (it may have come up between boot and the tap), then a
dialog OFFERS the headless start (ready: Start -> CaptureService
HEADLESS, the same path the watchdog restart uses) or the
start-Shizuku guide (off: Open-Shizuku link / install note).
Honesty rule: the receiver is NOTIFY-ONLY — it never starts the
service; capture starts on an explicit user action, never an
auto-start (test-guarded: no startForegroundService/startService in
BootReceiver). Flag lifecycle is pure + tested: absent / fresh /
stale (age > 1h, missing timestamp, backwards clock, version
change) — stale is cleared, never offered.

### Prefs 63 -> 66 (schema + golden + assets + Kotlin + UI)

`shizukuEnabled` (bool, default OFF — the user enables it after
pairing, never auto-on), `captureMethod` (auto/screencap/projection,
default auto), `inputMethod` (auto/input/accessibility, default
auto). All three: PREF_FIELDS + enum validation, golden fixture +
app-settings.json regenerated, SettingsStore.kt defaults, Settings
status-card bindings (check + 2 dropdowns). Rationale:
docs/SETTINGS_DEFAULTS.md. The G3 "prefs not yet in schema"
exception is resolved (PARITY_EXCEPTIONS.md).

### Status card (SettingsFragment, after the OEM card)

5-state badge (ready=ok / off=info / not_installed=bad /
not_started=warn / permission_needed=warn — pure
`shizuku_status_tone` / `shizukuStatusToneG5`, unknown degrades to
info) + per-state fix link: not_started/permission -> Open Shizuku
(launch intent; null when absent); not_installed -> GitHub-APK note
(github.com/RikkaApps/Shizuku v13.6.0; Play stuck at 13.5.4; NO
in-app download). Capture/input dropdowns + watchdog snapshot row
(`WatchdogStatus` holder: armed/disarmed, last restart ok/failed +
time, retries left — CaptureService syncs per tick and disarms on
teardown; idle reads "disarmed (bot not running)", labelled, never
claimed live). OEM card linked from the same section (g5_oem_link:
Shizuku alone does not stop OEM kills). Re-check button re-renders
the status (toggle changes re-render on re-check/reopen).

### Pairing guide (Onboarding + Settings, text only)

Plain-language Honor 200 Pro steps: (1) install the GitHub APK
v13.6.0 (Play stale 13.5.4 note), (2) Developer options -> Wireless
debugging -> Pair with pairing code (+ `adb pair` example),
(3) Start Shizuku via the app / trusted-Wi-Fi auto-start (A13+),
(4) return -> status card = Ready -> enable Use Shizuku. Honesty:
the session ends at every reboot (re-tap Start); SQCOCBot cannot
start Shizuku for you. 43 `g5_*` EN-only keys x 17 langs (English
fallback, PARITY_EXCEPTIONS).

### G4 NOTE cleanup (CHECKEREA G4 pass-with-notes)

- **(a) restart-bool:** `WatchdogDriver` RECORDS the restart result
  (`lastRestartOk` / `lastRestartAtMs`, Kotlin + Python) instead of
  discarding it — the Settings watchdog card reads them. Bounded
  behavior UNCHANGED: the retry budget is still burned by dead
  polls, not restart success (a shell-accepted restart counts as one
  attempt even if the service fails to come back).
- **(b) healthy-reset:** `healthyResetDecisionG4` is now WIRED into
  `tick` (was a pure function nobody called): a restarted service
  resets the backoff ladder only after HEALTHY_AFTER_MS (90 s) of
  continuous uptime — stricter than "any alive poll resets" (quick
  kill/restart cycles escalate the ladder). `upMs` defaults
  permissive (pre-G5 callers/tests keep old behavior);
  CaptureService wires the real uptime (ms since armed).
- **(c) depth-scan:** the G3 crude scanner false-positived on
  OcrReader.kt (a `*/` inside the triple-quoted regex
  `(\d+)\s*/\s*(\d+)`). G5 adds a syntax-aware scanner (line
  comments, nested block comments, "..." strings with escapes +
  ${...} templates, triple-quoted strings, char literals) and
  extends the scope to ALL .kt files — 37/37 balanced at depth 0
  (test_g5_all_kotlin_files_balanced; the G3 file-list test stays).

### Compile proof (G5)

`kotlinc` full tree vs android-34 `android.jar` + Shizuku 13.1.5
api/provider jars + phase-f2 AAR cp + OpenCV/ML Kit stubs + g4fix
AIDL stub classes + patched R.java (+43 g5_* string ids,
2130709047..2130709089) -> exit 0 (155 classes; new
BootCoordinationKt / WatchdogStatus). Gradle/Actions remains the
real build. 452 pytest (418 + 34 new test_g5_boot_shizuku), audit
0 unmapped, simplicitybot 0 in shipped code.
