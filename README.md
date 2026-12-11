# SQCOCBot

**v0.2.0** — On-device Android automation bot (template matching +
AccessibilityService gestures) with a Python reference core for
Termux development/testing.

Full-parity rebuild (Phases A–D, see `docs/FULL_PARITY_PLAN.md`):
settings schema + per-village profiles, 26 feature groups / 13 RealSteps
in the Python core mirrored 1:1 in Kotlin, 13-page Android UI
(Dashboard, Multi-Village, Home/Builder attacks, Clan, Capital,
Upgrades, Rewards, Create Attack, Statistics, Emulator&CoC, Activity
Log, Settings) + Bot Manager / onboarding / dialogs, and
CaptureService → BotLoop → Accessibility wiring. Template mapping
resolves 80/97 step templates (17 documented nulls in
`assets/templates/mapping.json`). Spending steps default OFF.

- `core/` — matcher, catalogs, settings schema/store/map, 26 feature
  groups, turn/checkpoint/control, bot loop (Python, tested)
- `android/` — Kotlin app `com.sqcocbot.app` (see docs/ARCHITECTURE.md)
- `assets/` — migrated game images/catalogs + `MANIFEST.json` (sha256),
  `assets/settings/` canonical defaults, `assets/templates/` mapping
- `tools/migrate_assets.py` — allowlist asset migration from local source setup
- `tools/audit_parity.py` — parity audit (0 unmapped)
- `tests/` — pytest suite (113 tests, synthetic fixtures, mock device)
- `docs/` — ARCHITECTURE.md, BUILD.md, FULL_PARITY_PLAN.md, SETTINGS_DEFAULTS.md
- `.github/workflows/build.yml` — APK build on GitHub Actions

Quick start (Python): `pip install numpy Pillow pytest && python3 -m pytest tests/ -q`

## Note: catalog hash differences (CRLF → LF)

`assets/MANIFEST.json` sha256 values were computed after normalizing text
files to LF. The upstream source files use CRLF line endings, so a raw
byte-for-byte hash of an original catalog/data file will differ from the
MANIFEST entry even though the content is identical. This is expected —
do not treat it as corruption or tampering. Re-hash after normalizing
CRLF → LF (`tr -d '\r' < file | sha256sum`) to compare.
