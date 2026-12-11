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
