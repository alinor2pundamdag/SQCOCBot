# BLUEPRINT v0.3.2 — SQCOCBot: open reliably + self-diagnose without logcat

> PLANNEREA (4REA's) · 2026-12-11 · Inputs: FORCESTOP_V031_DIAGNOSIS.md (REA §0–§10), BLUEPRINT_V031.md, ARCHITECTURE.md:429-448 (FGS matrix).
> Order: PLANNEREA-first (REA diagnosis complete, HEAD=cafb67b v0.3.1/vc4). CODEREA executes H1→H6; CHECKEREA gates each phase.
> Authorization: own project. Base: 452 pytest green, Actions release shipped, cert 1e512e12… (in-place update, SAME key).
> USER REALITY: Honor 200 Pro (MagicOS, A14/15), NO Shizuku (a11y + MediaProjection only), NO logcat/adb (non-technical), sees crash notification → notifications WORK + CrashHandler fires + exception IS already logged to crash.log. Crash happens AT OPEN.

## 1. Goal
ZERO forced-stop at open + every crash self-diagnosable WITHOUT logcat/adb (crash-report export, ONE tap) + system dialog suppressed + FGS-timeout class killed.
Honest limits (unchanged): OEM kill (MagicOS App Launch / recents swipe) has NO enforcement API — guide + a11y monitor only; no-ban story identical (ToS risk same as v0.3.1); native (SIGSEGV) crash still leaves no crash.log line (tombstone only).

## 2. Root-cause strategy for CRASH-AT-OPEN (hardening doctrine)
The crash is a startup-path uncaught exception. We cannot know WHICH until export (§3) — so make the ENTIRE startup path non-throwing/self-healing, every surface:
- `MainActivity.onCreate` → `ThemeManager.applyTheme` → `readThemeName` → `loadApp()`: guard theme read; unknown/corrupt theme name → default theme, never throw.
- `SettingsStore.load()` (:95-99, unguarded `JSONObject(f.readText())`): SELF-HEAL — parse in try/catch; corrupt/missing → defaults + rewrite file; NEVER throws. Kills the theoretical crash at 6+ main-thread call sites (ThemeManager:35, MainActivity:196/320, CaptureService:618/730/889/926).
- `consumeBootStart` (:196 loadApp), `screenReceiver.onReceive` (:889), `onServiceConnected` → `startShellInput/startWatchdog` (:618/:730), wake ticker (:926): each main-thread callback wrapped.
- FramePool / OCR (OcrReader already guarded) / template decode: verify no-throw on missing/corrupt asset at boot (degrade, never crash).
- 3 UI edges (REA #10): BotManager `lockFile.writeText` (:66), Onboarding `market://` startActivity (:104 → browser fallback), OverlayController `addView` (:75) — guard.
Doctrine: app OPEN is the invariant; any single failure degrades a feature, never the process.

## 3. Evidence-without-logcat (MANDATORY — the diagnostic key)
User already has the exception in `filesDir/crash.log` (BotApp writes before dying). Build the bridge to the user:
- **Crash report screen** (new Activity): shows exception + last-50 activity.log lines + device info (model, MagicOS/Android version, app version, notif state, a11y state, Shizuku state) + **Share button**.
- **Export**: on crash, CrashHandler writes report snapshot (crash.log tail + activity.log tail + device info) to `files/crash-reports/crash-<ts>.txt`; share via FileProvider (exists; add `crash-reports/` to file_paths.xml) → `ACTION_SEND text/plain` → save to Downloads / Notes / Files. ONE tap, no PC.
- **Crash notification tap** → opens crash report screen (currently opens MainActivity plain — replace PendingIntent target). Also reachable any time from Settings → "Share crash report" (covers the case where a past crash's notification was hidden).
- Ask the user (post-install) to tap the crash notification once and send us the shared report → we get the exact exception NAME (decides path-2 vs path-3 vs unknown).

## 4. Fix sequence (phases H1–H6, each with CHECKEREA criteria)
- **H1 (P0) — kill the top-3 causes**: (a) POST_NOTIFICATIONS runtime request (onboarding step + first-run before any notif-dependent flow; re-check `areNotificationsEnabled`) — robustness for fresh installs/other devices (this user already allowed, cause-1 ruled out); (b) FGS-timeout fix: `regrantAndStop()` (CaptureService.kt:350) promotes specialUse FGS (`startForeground(NOTIF_ID, regrantNotif, FOREGROUND_SERVICE_TYPE_SPECIAL_USE)`) + re-grant notif BEFORE `stopSelf()` on EVERY needsConsent/dead-service path (:254,:259,:268,:277,:291,:312,:339); fix `startHeadless()` catch (:394-404): promotion failure → notify + `am start-service` family semantics (no fgsRequired) — never leave fgsRequired-unpromoted; watchdog restart command switches to `am start-service` + self-promote (ShizukuScreencapService.kt:86-101); (c) BotApp dialog suppression (:90-96): NO `prev.uncaughtException` → log + notify + `Process.killProcess(myPid())` (SO 46070393-verified silent death).
- **H2 (P0) — startup-path hardening**: §2 in full — SettingsStore.load self-heal + rewrite, ThemeManager guard, all 6+ main-thread callbacks wrapped, 3 UI spots guarded, boot-path no-throw tests.
- **H3 (P1) — crash-report export**: §3 in full — report screen + FileProvider share + notification-tap retarget + Settings entry.
- **H4 (P1) — S3 watchdog REAL** (shell-side, for Shizuku users LATER — this user has none): poll loop moves into ShizukuScreencapService thread (pidof every 10 s, `am start-service` + self-promote, backoff 1-60 s, disarm binder flag on user-stop); app-side WatchdogDriver demoted to status mirror; FGS-type device matrix doc (docs/FGS_TYPE_MATRIX.md from ARCHITECTURE.md:429-448 commands — requires adb; user runs later via wireless-debugging/remote). A11y path stays the solid default.
- **H5 (P2) — hygiene**: quit stale captureThread/watchdogThread before rebind re-create; `projection?.stop()` before re-`getMediaProjection` on double-start; in-app "Allow notifications" onboarding step + "Lock in recents" + App-launch guide with "I did it" confirm; device-verify sticky-restart enforcement checklist (§6).
- **H6 — v0.3.2 release**: version 0.3.2/vc5 + README update (crash-report export + in-place-update note) + Actions release + full gate (§5).

## 5. Verification (CHECKEREA gate)
1. pytest ≥452+new green; audit_parity 0; kotlinc full-tree exit 0 (reproduce).
2. Startup no-throw tests: feed corrupt JSON / missing file / partial JSON / bad theme name to SettingsStore.load + ThemeManager.applyTheme → defaults returned, file self-healed, ZERO exceptions (probe tests).
3. FGS-timeout test: every needsConsent path — probe asserts `startForeground(specialUse)` called BEFORE `stopSelf`; `startHeadless` promotion-failure leaves no unpromoted fgsRequired service.
4. Dialog-suppression test: uncaught main-thread exception → prev handler NOT called, `killProcess` invoked, log+notify still fire.
5. Crash-report export test: mock crash → shareable file exists with exception + activity tail + device info; FileProvider URI resolves; share Intent well-formed.
6. Crash notification tap → crash report screen (PendingIntent target probe).
7. Actions build SUCCESS; release APK signed with cert 1e512e12… (in-place update, same key — no uninstall).
8. Device smoke (user): open app repeatedly → no crash; if crash → notification → tap → share report → report reaches us.

## 6. Risks / gotchas
- MagicOS may show its OWN crash UI on abnormal death (killProcess suppression verified on SO, not on MagicOS) — device-verify after H1; if MagicOS still shows UI, crash.log + report screen remain the safety net.
- specialUse promotion unverified on this device (matrix never run) — regrantAndStop catch must degrade gracefully (log + notify + stopSelf; worst case = old FGS-timeout behavior, not new).
- Sticky-restart fgsRequired enforcement on MagicOS unverified — device checklist in H5 (dev-options force-stop → check crash.log line).
- OEM kill NOT fully solvable (guide + a11y monitor only); no-ban ToS unchanged.
- Report file must not leak secrets (no coords/user data beyond log lines already stored locally).
- Do NOT break: 452-test baseline, WakeLock pairing, release keystore (LOCAL ONLY, gitignored), a11y+projection-only operation (no Shizuku required for ANY H1-H3 feature).

## 7. CODEREA task list (exact order)
1. H1a: POST_NOTIFICATIONS runtime request (MainActivity/Onboarding gate) + `areNotificationsEnabled` re-check before notif-dependent flows + tests.
2. H1b: regrantAndStop specialUse promotion BEFORE stopSelf (CaptureService.kt:350, all 7 callers) + startHeadless catch fix (:394-404) + watchdog `am start-service` + self-promote (ShizukuScreencapService.kt:86-101) + order-probe tests.
3. H1c: BotApp.kt:90-96 killProcess-no-chain (keep log/notify) + suppression test.
4. H2: SettingsStore.load self-heal (:95-99) + ThemeManager guard + wrap 6+ main-thread callbacks + 3 UI spots (BotManager:66, Onboarding:104, OverlayController:75) + no-throw corrupt-input tests.
5. H3: crash-report screen + snapshot writer in CrashHandler/BotApp + file_paths.xml crash-reports + Share via FileProvider + notification-tap retarget + Settings entry + mock export test.
6. H4: shell-side watchdog thread in ShizukuScreencapService (pidof poll + disarm binder flag + backoff) + WatchdogDriver → status mirror + docs/FGS_TYPE_MATRIX.md (commands, marked "run when Shizuku/adb available") + mock tests.
7. H5: stale-thread quit on rebind + projection?.stop() double-start + onboarding Allow-notifications/Lock-recents steps + sticky-restart device checklist.
8. H6: v0.3.2 (vc5) + README + Actions release + full §5 gate; OpenCode pushes, verifies cert 1e512e12…, final CHECKEREA gate.
Gate per phase: CHECKEREA criteria §5 items listed in that phase; final gate = all of §5.

Next: CODEREA — start H1 task 1. PLANNEREA memory updated below.