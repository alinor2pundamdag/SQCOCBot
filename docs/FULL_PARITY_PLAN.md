# FULL-PARITY PLAN — SQCOCBot rebuild (from FULL_PARITY_CHECKLIST.md, 1,882 items)

Goal: Every checkbox in FULL_PARITY_CHECKLIST.md §1–§5 implemented — no partial pages/settings/features.
Authorization: Clean-room rewrite from REA checklist only. NO SimplicityBot code, keys, endpoints, or .pyd logic copied. ⚠ User risk accepted: CoC ToS — automation can get account banned; spending steps default OFF.
Order: PLANNEREA-first (REA audit complete; target known). CODEREA executes A→E; CHECKEREA gates each phase.

## Architecture (single source of truth = settings JSON schema)

Settings files (Android: `filesDir/settings/`; repo canonical copies in `assets/settings/`):
- `bot.json` — 45 leaf keys, 9 sections (watchdog, collect, snacks, request, donate, upgrades, attacks, builder_base, villages); defaults from `bot.example.json` verbatim.
- `app-settings.json` — ~50 `prefs.*` (lang, theme{gold,blue,red}, motion, notif, crashAuto, wdRestart, wdBoot, em*, farmOn, ranked, castleReq, gemDon, bbOn, mvOn, rw*, snOn, statsOn, bbFF, beOn, capAuto, cpForge*, gamesAuto, apprentice, labAsst, don*, bbWalls, clock, bbGems, bbColl, cart, maxLvl, removeU, upKeep, bbEvery, bbBusy, Farming, Ranked) + `derived.villages[]`.
- `extras.json` — `shop_free_gift`. `manager.json` — frida_ports{0..3}→instance slots 0..3, auto_fix_root, frida_port_base (base+10*idx, next-free), keep_performance, memu_install_dir/adb_path/scan_* (kept as keys, Android semantics documented).
- Per-village: `profiles/villages/<account>/{settings.json,village.json,reads.json,upgrades.json,bb-upgrades.json,bb-status.json,capital-status.json,clan-games-status.json,stats.jsonl}`.

Wiring (mirrors checklist §4): UI writes app-settings.json + per-village folders → `settings_map` merges prefs(from_app) OVER bot.json fallback, per-village settings.json wins for loaded village → `steps.load_settings()` RE-READS files at every step start (no cross-step cache) → RealStep runner → device. Manager merge: defaults < settings.json < data-dir < --settings < flags (CLI/test harness only).

Engine: Python core (`core/`) is the testable reference implementation; Kotlin (`android/`) mirrors it 1:1 (same JSON files, same step names/gates) — shared golden fixtures in `tests/fixtures/` prove merge/step parity. Device interface (both): `screenshot(), tap(x,y), swipe(...), wait_for(template,timeout)`; tests use MockDevice only.

RealSteps (13, checklist §4): HomeReady, Collect, Snacks, Request, Donate, Upgrades, Attacks, Capital, CapitalGold, BuilderBase, Ranked, Villages, ClanGames. Spending steps (Donate/Upgrades/Attacks/Request/Capital*/BB upgrades) default OFF.

UI: 13 pages (Dashboard, Multi-Village, Home Base Attack, Builder Base, Clan/Donations&Games, Clan Capital, Upgrades, Rewards/Extras, Create Attack, Statistics, Emulator&COC, Activity Log, Settings) + Bot Manager screen + onboarding/setup + dialogs (pre-start, Needs-you, crash-recovery, report) + updater panel + report outbox. Android equivalents: tray→foreground-service notification (Start/Pause/Stop actions; closing UI ≠ stop bot), Bot Manager window→in-app manager screen, MEmu instances→device instance slots 0..3.

## Phases (CODEREA deliverables → CHECKEREA verify)

### Phase A — Settings schema + persistence + Python wiring
Files: `assets/settings/{bot.json,app-settings.json,extras.json,manager.json}` (defaults per §1), `core/settings_schema.py` (every §1 key: path/type/default), `core/settings_store.py` (load/save/reload, atomic write), `core/settings_map.py` (merge precedence above + derived.villages reorder-keeps-account), `core/village_profiles.py` (per-village folder CRUD), Android `SettingsStore.kt` + `VillageProfileStore.kt` (same files/format), `tests/test_settings*.py`, `tests/fixtures/golden_merge.json`.
Verify: pytest — defaults == bot.example.json leaf-by-leaf; precedence bot<app<per-village; reload-per-step picks up mid-run edits; reorder preserves per-account settings. CHECKEREA: diff schema vs checklist §1 keys (script count = 45 + prefs + manager + extras).

### Phase B — Engine features (§3, 26 groups) in Python core
Files: `core/device.py` (interface+MockDevice), `core/steps.py` (13 RealSteps, each gated by its setting, load_settings() first), `core/features/{home_ready,collect,snacks,request,donate,upgrades,helper_hut,hero_gear,home_attacks,ranked,attack_record,battle_conditions,bb_attacks,bb_upgrades,capital_raids,capital_gold,forge,clan_games,multi_village,rewards,watchdog,connection_guard,emulator_claims,stats_book,license_integrity,workers}.py`, `core/turn.py`+`checkpoint.py`+`control.py` (turn loop; crash resume never blindly repeats spending step; battle crash→wait end), `tests/test_<group>.py` per group.
Batches: B1 RealSteps core loop → B2 HelperHut/HeroGear/BattleConditions/Record-Replay-Share/BB-upgrades-walls/Forge-Give/Rewards/MultiVillage → B3 Watchdog/ConnectionGuard/EmulatorClaims/Stats/License(local key-format + asset-hash integrity, NO server)/Workers(state_reader,planner,actions,navigation equivalents).
Verify: per group — gate OFF = zero device taps; gate ON + scripted MockDevice screens (templates from assets/images) = expected taps/swipes; checkpoint/resume test. CHECKEREA: pytest green + each §3 group maps to ≥1 test.

### Phase C — Android UI (all §2 controls bound to Phase-A schema)
Files: keep View/XML stack (no Compose migration). `android/.../ui/` — one Fragment per page: Dashboard, MultiVillage, HomeAttack, BuilderBase, Clan, Capital, Upgrades, Rewards, CreateAttack, Statistics, EmulatorCoc, ActivityLog, Settings + BotManager, Onboarding(setup/installers: Accessibility/MediaProjection/Overlay perms, CoC package+version check never-downgrade, slot scan), dialogs (PreStart, NeedsYou, CrashRecovery, Report), UpdaterPanel (GitHub-Releases check, pill+panel, apply only when idle), ReportOutbox (local outbox sent/waiting/rejected, delete-unsent, send-now via share intent; scrubbed, ≤1/day/bug, crashAuto default on). Data-driven control specs per page: (settings key, widget type toggle/slider/dropdown/text, i18n key) — every §2 text key present.
i18n: `tools/gen_strings.py` generates `values*/strings.xml` from `assets/i18n/*.json` (17 langs: en+es,pt,fr,de,it,nl,pl,ru,tr,hi,zh,ja,ko,id,vi,th), English fallback; theme swatches gold/blue/red; lang/motion/notif prefs live.
Bot Manager screen: slot list w/ 2s status poll, Add/Show/Stop/Rename/Move-village-here, device capability check (cores/RAM → "about N bots"), RAM split display, crash-reopen state, single-instance lock.
Verify: `tools/audit_parity.py` — every §2 checklist string key exists in strings.xml(en) and every control spec key exists in settings_schema; Actions APK compiles. CHECKEREA: audit script 0 missing + spot-checks each page vs §2 section.

### Phase D — CaptureService→BotLoop wiring (no stubs)
Files: `CaptureService.kt` (MediaProjection frames→Bitmap) → `TemplateMatcher.kt` (Kotlin NCC port of matcher.py) → `BotLoop.kt` (step runner: RealSteps in order, SettingsStore.reload() per step, checkpoint.json persisted) → `BotAccessibilityService.kt` (tap/swipe) → `OverlayController.kt` (Start/Pause/Resume/Stop/End-battle) + `BotService.kt` foreground notification actions + `BootReceiver.kt` (wdBoot) + `ConnectionGuard.kt` (disconnect-dialog templates→reconnect/restart CoC).
Verify: Kotlin unit tests for BotLoop step-gating with fake frames (mirror Python tests/fixtures); Actions build green; on-device smoke checklist (user): perms→projection→start→collect-only run→stop. CHECKEREA: grep no TODO/stub in wiring path; fixture parity Python↔Kotlin.

### Phase E — Packaging
Version bump (0.2.0), README feature matrix vs checklist, GitHub Actions release APK (existing workflow), tag+publish. Verify: Actions green, APK installs on device, smoke above passes.

## Defaults policy (checklist §1/§5: app-prefs defaults unrecoverable)
Rule: spending/action toggles OFF; read-only/collect/rewards/stats ON only where §1 proves a default, else OFF; lang=en, theme=gold, motion=on, notif=on, crashAuto=true (§2 report default), wdRestart=true, wdBoot=false. CODEREA writes every chosen default + rationale to `docs/DEFAULTS.md` (one row per prefs key); CHECKEREA flags any row contradicting §1 proven defaults. bot.json request army = sample only, not universal default.

## Verification (global, CHECKEREA gate)
1. `tools/audit_parity.py`: all 1,882 checkboxes mapped to code/string/test — 0 unmapped. 2. `pytest` all green (existing 13 + new). 3. Zero-leak grep: no simplicitybot.com/endpoints, no SIMP- key values, no .pyd names in shipped code (docs/checklist exempt). 4. Actions APK success + install smoke.

## Risks / honest limits
Functional parity, NOT pixel parity: exact QML layout/pixels and .pyd algorithms/thresholds unrecoverable (§5) — CODEREA re-derives sane behavior, CHECKEREA flags mismatches. Template matching fragile across resolution/DPI/emulator skins. MediaProjection consent per session (Android 14+); sideload only (Accessibility+projection = Play-policy risk). ⚠ CoC ToS ban risk on user account. Battery/thermal on long runs — watchdog/checkpoint mitigate, never eliminate.

## CODEREA task list (priority order, exact)
1. Phase A: settings files + `settings_schema.py`/`settings_store.py`/`settings_map.py`/`village_profiles.py` + Kotlin stores + `test_settings*.py` + golden fixtures. Gate: CHECKEREA schema-count diff.
2. Phase B1: `device.py` + `steps.py` (13 RealSteps) + `turn/checkpoint/control` + tests. Gate: pytest.
3. Phase B2: feature modules batch 2 + per-group tests.
4. Phase B3: watchdog/connection_guard/emulator_claims/stats_book/license_integrity/workers + tests.
5. `docs/DEFAULTS.md` (all prefs defaults+rationale). Gate: CHECKEREA flags vs §1.
6. Phase C1: `tools/gen_strings.py` + strings for 17 langs + theme/lang/motion/notif wiring.
7. Phase C2: 13 page Fragments + control specs bound to schema + `audit_parity.py` → 0 missing.
8. Phase C3: BotManager screen, Onboarding/setup, dialogs, UpdaterPanel, ReportOutbox.
9. Phase D: CaptureService→TemplateMatcher→BotLoop.kt→AccessibilityService→Overlay/BotService/BootReceiver/ConnectionGuard; Kotlin gating tests vs Python fixtures.
10. Phase E: version 0.2.0, README matrix, Actions release APK, tag. Gate: CHECKEREA full audit (1,882) + zero-leak grep + APK install smoke.

Next: CODEREA — start task 1 (Phase A settings schema+persistence+wiring). Memory updated below.
