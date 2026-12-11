# PARITY EXCEPTIONS — Phase C (Android UI)

`tools/audit_parity.py` reaches **0 unmapped**. The items below are the
only intentional deviations from a literal 1:1 reading of
FULL_PARITY_CHECKLIST.md §1/§2. Each is justified; CHECKEREA should
verify the reasoning, not just the count.

## 1. Extra i18n keys (11)

The shipped lang files (`assets/i18n/<lang>.json`, "design" tables)
carry 1,737 keys; the checklist §2 table lists 1,727. The 10 keys
present in every lang file but absent from the checklist are:

`bbw_nonstop`, `bbw_nonstop_d`, `g_super`, `g_super_d`, `rc_bb_none`,
`rc_home_none`, `rw_graves`, `rw_graves_d`, `uq_autopick_wait`,
`uq_fill_next`

They are generated into strings.xml for all 17 langs. Their English
labels are derived from the key names (no English source table ships
for them); translations come from the lang files. `bbw_nonstop` maps
to the Builder Base visit mode `non_stop` (checklist §4 word list),
`rw_graves` to `prefs.rwGraves`, `g_super` to the Clan Games
super-troop/squad challenge toggle.

Plus `bot._note` (checklist §1 first key): a settings-file comment
field. It is bound as a text input on the Settings page so the key is
not orphaned; the engine ignores it.

## 2. Prefs aliases (settings_map canonical keys)

Several `prefs.*` names are UI aliases for bot.json keys. The UI binds
both spellings where the checklist shows both (e.g. `prefs.farmOn`
and `prefs.Farming` both toggle `bot.attacks.on` via the Phase A
merge). `tools/audit_parity.py` counts an alias as mapped when its
canonical key is bound. No key is left unbound by this rule.

## 3. Per-village files

`village.json`, `reads.json`, `upgrades.json`, `bb-upgrades.json`,
`bb-status.json`, `capital-status.json`, `clan-games-status.json`,
`stats.jsonl` and `derived.villages` are data files, not controls.
They are covered by `VillageProfileStore` (ensure/load/save) and the
Statistics/Activity Log pages read `stats.jsonl` / `activity.log`.
The audit treats them as mapped via the store, not via a widget.

## 4. Android semantics substitutions (no desktop equivalents)

| Checklist (desktop) | Android equivalent |
|---|---|
| System tray (close ≠ stop) | Foreground-service notification with Pause/Resume/Stop/End-battle actions (`CaptureService`, Phase D) |
| Bot Manager window (PC bots) | In-app Bot Manager screen: village slots 0..3, 2s status poll, Add/Show/Stop/Rename (prompt dialog)/Move-here (switch loaded + persist `derived.villages` front; Load is session-only), cores/RAM estimate, `manager.lock` |
| MEmu instances | Device instance slots (`manager.frida_ports.0..3`, base+10·idx) |
| MEmu/CoC installers (elevated .exe) | Permission screens (Accessibility/MediaProjection/Overlay) + Play Store deep link; CoC version reported, never downgraded |
| Signed updater manifest (Ed25519/Velopack) | Updater panel reporting channel + idle state; apply-only-when-idle gate kept. No update endpoint ships in the clean-room build |
| Report server (license-key auth) | Local outbox (`report-outbox/`) with send-now via share intent; scrubbed payload, ≤1/day/bug, `crashAuto` default on |
| 16:9 locked window 1600×900 | Phone portrait drawer layout (functional parity, not pixel parity — see plan Risks) |

## 5. Display-only texts

Many §2 keys are status/help texts (pre-battle checks, wall-limit
notices, hero-loadout notes...). Each page renders its bound controls
first, then shows every remaining key of its section as an info line
(`addRemainingInfos` + generated `PageTexts.kt`). Nothing is dropped;
live values (stats counts, log lines, CoC version) replace the
checklist's example strings where the page shows real data.

## 6. Phase D wiring notes

- Settings lock is guard-revert+toast (controls stay enabled; a change
  while RUNNING reverts/is ignored with the lock toast), not a
  disabled-state lock — KDoc in `UiCommon.kt` now says so. Destructive
  buttons (Statistics Reset, Activity Log Clear) share the same guard
  plus a confirm dialog.
- Statistics period selector filters `stats.jsonl` by the `at` epoch
  (today = local day start, week = last 7 days, all-time = no filter);
  events without `at` count only in all-time.
- Activity Log Pause/Resume drive the real shared `BotControl`
  (pause parks the loop thread at the next step boundary).
- `wdBoot` re-arm posts a notification instead of auto-starting:
  MediaProjection consent does not survive reboot (Android 14+), so
  the user re-grants capture in MainActivity. The persisted
  was-running flag gates the prompt.

## 7. Compile scope

Termux has no androidx AARs, so the full Gradle build runs in GitHub
Actions (Phase E). Locally, `kotlinc` against `android.jar` + stubs
proves the non-androidx files; UI files are syntax-checked the same
way with androidx stubs. See `docs/ARCHITECTURE.md` (Phase C note).

## Phase F3 exceptions / notes

- **Calibration wizard strings are EN-only** (`cal_*`, `ocr_on`,
  `ocr_unavailable` in `tools/gen_strings.py` EXTRA_ENGLISH): new F3 UI,
  not checklist §2 parity keys. Other 16 langs fall back to English
  (documented in gen_strings output). Audit stays 0 because these are
  extra keys, not missing checklist keys.
- **New prefs keys** `prefs.ocrOn` (default ON) and `prefs.templatePack`
  (default "" = shipped defaults) are F3 additions beyond the checklist
  §1 set; both are bound in the Settings UI (audit 0).
- **Python OCR is interface-only on hosts without tesseract**
  (`core/ocr.py`): returns [] with a one-time log. Android uses ML Kit
  (bundled model, no runtime network). Parser parity is unit-tested.
- **Pack export/import (zip) not in F3**: packs are app-private files
  (`filesDir/templates/packs/<profile>/`); cross-device sharing needs a
  file-picker flow — tracked for F6.

## Phase G3 exceptions / notes

- **Shizuku prefs — RESOLVED in G5** (was: not yet in the schema):
  `prefs.shizukuEnabled` (default OFF), `prefs.captureMethod`
  (auto/screencap/projection, default auto) and `prefs.inputMethod`
  (auto/input/accessibility, default auto) are now in
  `PREF_FIELDS`/golden/app-settings.json/Kotlin defaults (66 prefs)
  AND bound in the Settings UI (G5 status card). G3/G4 read them
  from the raw store with `optString`/`optBoolean` defaults, so the
  migration was drop-in; the core decision logic
  (`core/shizuku.py`, `core/screencap.py`, `core/shell_input.py`,
  `core/watchdog_restart.py`, Kotlin mirrors) was fully tested
  independent of the schema. Rationale: docs/SETTINGS_DEFAULTS.md.
- **Shizuku is optional** (progressive enhancement): with the Shizuku
  app absent/dead, `ShizukuBridge` reports a non-ready status and the
  capture path falls back to MediaProjection exactly as in v0.3.0 —
  no crash, no new permission prompts.

## Phase G4 gate-fix exceptions / notes

- **`prefs.savedAnimScales`** (G4 gate fix #5): written by
  `restoreAnimations` when the shell binder is dead at stop (the
  user's animation scales would otherwise be lost — the device still
  holds the stuck 0.0 values) and consumed once by the next
  `startShellInputIfEnabled` (persisted scales win over the live
  `settings get` capture). Runtime-only key — NOT in PREF_FIELDS /
  Settings UI (deliberate: it is runtime state, not a user setting —
  unlike the G3 Shizuku prefs, which G5 bound to the schema);
  read/written via the raw app store with `optJSONArray` defaults.
- **Watchdog driver is app-side** (G4 gate fix #2): an app-side
  ticker cannot observe its OWN process death — full survive-an-OEM-
  kill needs the shell-side loop (device-experiment item,
  ARCHITECTURE.md G4 #4). The driver covers service-level restarts
  while the process lives; the kill-switch (user stop disarms) is
  complete either way.

## Phase G5 exceptions / notes

- **`g5_*` strings are EN-only** (43 keys, `gen_strings.py`
  EXTRA_ENGLISH): Shizuku status card + pairing guide + boot-offer
  copy — same pattern as the F3–F6 and G2/G4 extras. The other 16
  langs fall back to English (gen_strings merges), so the app never
  shows a missing-key; translations can land later without touching
  the schema.
- **Boot coordination is notify-only** (S4, `core/boot_coord.py` +
  `BootCoordination.kt`): BootReceiver never starts the service by
  itself — the pending_boot_start flag makes MainActivity OFFER the
  headless start (Shizuku ready) or the start-Shizuku guide on first
  launch. Capture starts only on an explicit user action (the
  dialog's Start button); no auto-capture without consent, with or
  without Shizuku.
- **Watchdog status card is a snapshot** (`WatchdogStatus` holder):
  CaptureService syncs it per tick + on teardown; when the bot is
  not running the card reads "disarmed (bot not running)" with the
  last-known restart info — labelled, never claimed as live.

## Phase H4 exceptions / notes

- **Watchdog driver demoted (H4)**: the G4 note above is superseded —
  the REAL S3 watchdog is now the SHELL-SIDE loop (`ShellWatchLoop`
  inside `ShizukuScreencapService`, armed via the AIDL `armWatchdog`).
  The app-side `WatchdogDriver` is the Shizuku-absent fallback + the
  Settings-card status mirror (its pidAlive poll targets its own
  process — REA #6 — so it cannot observe the app's death; honest).
  The kill-switch is complete on both sides: user stop disarms the
  driver AND writes the persisted shell-side disarm flag
  (`/data/local/tmp/sqcocbot_watchdog_disarm`, checked every tick).
- **`h3_allow_notif_manual` + `h5_*` strings are EN-only** (6 keys,
  `gen_strings.py` EXTRA_ENGLISH): H5 notification-settings fallback
  copy + lock-in-recents guide — same pattern as the F3–F6/G2/G4/G5
  extras; the other 16 langs fall back to English.
- **`prefs.oemRecentsConfirmedH5`** (H5): written by the OemSteps
  "I did it" confirm (persisted in app-settings prefs via the raw
  store); NOT in PREF_FIELDS / Settings UI (runtime state, not a user
  setting — same rationale as savedAnimScales).
