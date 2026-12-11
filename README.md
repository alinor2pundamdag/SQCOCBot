# SQCOCBot

**v0.3.1** — On-device Android automation bot (template matching +
AccessibilityService gestures) with a Python reference core for
Termux development/testing.

v0.3.1 is the BLUEPRINT_V031 release: crash fixes, OEM kill
mitigation, and the **optional Shizuku layer** (zero-consent screen
capture, a11y-proof input, kill-resilient watchdog restart) on top of
the v0.3.0 full-parity rebuild.

## Zero-forced-stop: 7 layers

Every OEM kill/crash path found in REA analysis is covered by at least
one layer; the Shizuku layer makes the others survivable:

1. **FGS null-safe start** — no `startForeground` on a null intent;
   degrades to a re-grant notification, never a crash dialog
2. **Global crash handler** — uncaught exceptions logged + notified,
   tap-to-relaunch (no silent death)
3. **OEM whitelist + a11y monitor** — honest DoZE/App-Launch checks,
   2s accessibility monitor pauses the bot instead of dead-tapping
4. **WakeLock keep-alive** — paired acquire/release + screen-event and
   ticker re-acquire before the 4h timeout margin
5. **Boot re-arm** — notify-only prompt after reboot (freshness-checked
   flag; never auto-starts without consent)
6. **Shizuku watchdog** — shell-side pidof poll headless-restarts the
   service after kills (bounded backoff, 5 tries then notify)
7. **Shizuku screencap** — frame capture with **no MediaProjection
   consent pop-up at all** (kills the consent-expiry path at the root)

Without Shizuku, layers 1–5 = the app fully functional: kills end in a
graceful re-grant prompt — never a dialog.

## Shizuku (optional)

**What it enables** (Settings → Shizuku card → pairing guide):

- **Zero-consent screencap** — frames captured via the shell uid, so no
  MediaProjection pop-up to expire/re-grant
- **a11y-proof input** — taps/swipes via `input` (INJECT_EVENTS), so
  gestures keep working even when MagicOS kills accessibility after a
  background kill (accessibility stays the fallback)
- **Kill-resilient watchdog** — after an OEM kill, a shell-side
  watchdog headless-restarts the bot (no consent re-grant needed)

**How to set up** (summary — full step-by-step in-app guide at
Settings → Shizuku → pairing guide):

1. Install **Shizuku v13.6.0 from GitHub** (Play's copy is stale and
   broken on newer Android — see limits below)
2. Enable **Developer options → Wireless debugging**, then pair:
   Shizuku shows a pairing code → enter it (or `adb pair` from a PC)
3. Open Shizuku and tap **Start** (Android 13+: trusted-Wi-Fi
   auto-start available)
4. In SQCOCBot: status shows **Ready** → enable **Use Shizuku**

**Honest limits:**

- The Shizuku **session dies at every reboot** — tap Start again (or
  rely on trusted-Wi-Fi auto-start); the boot re-arm only *assists*,
  it never eliminates this
- **Headless FGS on Android 14+** = device experiment pending (FGS-type
  matrix in `docs/ARCHITECTURE.md`); validate on-device before relying
  on headless restarts
- Play's Shizuku (13.5.4) is stale → install the **GitHub APK v13.6.0**
  (guidance text only; the app never downloads it)
- Screencap latency ~0.2–0.4 s/frame — fine for the scan-based loop,
  not 60 fps; screen must be on (lockscreen frames are ignored)
- `input` injection is still automation — ToS/ban risk unchanged vs
  v0.3.0

> ⚠ **Signature break (v0.2.0 → v0.3.0):** v0.1/v0.2 APKs were
> debug-signed; v0.3.0+ are signed with the permanent release key
> (cert SHA-256 `1E:51:2E:12:…`). Updating **from a v0.2.0 debug
> build** requires uninstalling first — once, unavoidable.
>
> ✅ **v0.3.0 → v0.3.1 updates IN PLACE** — same release keystore, so
> no uninstall needed. **Keep the keystore safe:** `keystore/` is
> gitignored (never committed). Back up the `.jks` file AND
> `keystore.properties` passwords (password manager / USB). Losing
> them means no future in-place updates, ever.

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
- `tests/` — pytest suite (synthetic fixtures, mock device)
- `docs/` — ARCHITECTURE.md, BUILD.md, FULL_PARITY_PLAN.md, SETTINGS_DEFAULTS.md
- `.github/workflows/build.yml` — APK build on GitHub Actions (debug + release-signed)

Quick start (Python): `pip install numpy Pillow pytest && python3 -m pytest tests/ -q`

## Note: catalog hash differences (CRLF → LF)

`assets/MANIFEST.json` sha256 values were computed after normalizing text
files to LF. The upstream source files use CRLF line endings, so a raw
byte-for-byte hash of an original catalog/data file will differ from the
MANIFEST entry even though the content is identical. This is expected —
do not treat it as corruption or tampering. Re-hash after normalizing
CRLF → LF (`tr -d '\r' < file | sha256sum`) to compare.
