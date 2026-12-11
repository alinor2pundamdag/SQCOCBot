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

- BotLoop wiring inside `CaptureService` (template loading from assets,
  scan interval, ROI per template).
- Settings persistence (threshold etc. currently constants).
- Overlay start path (start requires the MediaProjection result, which
  only `MainActivity` can obtain; overlay currently stops/toggles state).
