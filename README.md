# SQCOCBot

On-device Android automation bot (template matching + AccessibilityService
gestures) with a Python reference core for Termux development/testing.

- `core/` — matcher, catalogs, bot loop (Python, tested)
- `android/` — Kotlin app `com.sqcocbot.app` (scaffold, see docs/ARCHITECTURE.md)
- `assets/` — migrated game images/catalogs + `MANIFEST.json` (sha256)
- `tools/migrate_assets.py` — allowlist asset migration from local source setup
- `tests/` — pytest suite (synthetic fixtures, mock device)
- `docs/` — ARCHITECTURE.md, BUILD.md
- `.github/workflows/build.yml` — APK build on GitHub Actions

Quick start (Python): `pip install numpy Pillow pytest && python3 -m pytest tests/ -q`

## Note: catalog hash differences (CRLF → LF)

`assets/MANIFEST.json` sha256 values were computed after normalizing text
files to LF. The upstream source files use CRLF line endings, so a raw
byte-for-byte hash of an original catalog/data file will differ from the
MANIFEST entry even though the content is identical. This is expected —
do not treat it as corruption or tampering. Re-hash after normalizing
CRLF → LF (`tr -d '\r' < file | sha256sum`) to compare.
