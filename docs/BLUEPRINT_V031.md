# BLUEPRINT v0.3.1 — SQCOCBot zero-forced-stop + complete Shizuku integration

> PLANNEREA (4REA's) · 2026-12-11 · Inputs: SHIZUKU_RESEARCH.md (REA kill-path table §A.1 + Shizuku facts §B), BLUEPRINT_V03.md, DESIGN_AUDIT §6–§7.
> Order: PLANNEREA-first (REA exploration complete). CODEREA executes G1→G6; CHECKEREA gates each phase.
> Authorization: own project, base v0.3.0 (250 tests green, Actions release shipped, vc3).

## 1. Goal
Zero forced-stop: every REA kill path (#1–#8) either prevented or auto-recovered. Shizuku S0–S4 implemented completely, but the app stays 100% functional without Shizuku (progressive enhancement, honest). User demands: (1) no forced-stop — period; (2) Shizuku complete, not partial.

## 2. Fix order (G1–G2, no Shizuku needed)
(a) **#1 null-intent guard (~10 lines, kills the crash):** in `CaptureService.onStartCommand` move the `data == null` check BEFORE `startForegroundCompat()`; sticky restart without projection → do NOT promote FGS (never `TYPE_MEDIA_PROJECTION` without a grant), post "re-grant capture" notification, `stopSelf()`. Converts the #1 crash dialog into a graceful prompt.
(b) **#3 global crash handler:** new `BotApp : Application` + `Thread.setDefaultUncaughtExceptionHandler` → log to file + "bot stopped: \<reason\>" notification + policy: if Shizuku watchdog active, log-and-exit (watchdog restarts); else graceful `stopSelf()`. Never the system crash dialog.
(c) **#2 Honor App-Launch onboarding (multi-step):** DoZE prompt (exists) + App Launch guidance (Settings → Apps → App launch → SQCOCBot → Manage automatically OFF → Auto-launch + Secondary launch + Run in background; Lock in recents; open app-details via intent + copy — no fake system intents) + **a11y monitor**: poll AccessibilityService connected state every ~2 s while running; on disable → notification + in-app re-enable prompt. Fix `isBatteryWhitelisted` copy (honest: DoZE-only, false reassurance removed).
(d) **#4–#8 hardening:** #4 notification-action branch verifies service actually capturing, else re-grant notification + `stopSelf()` (no zombie/desync); #5 WakeLock re-acquire on ACTION_SCREEN_ON + periodic refresh while running (release stays paired in `finally`); #6 single mutable Bitmap + `copyPixelsFromBuffer` in capture loop (swap `latestFrame` reference; no per-frame 10 MB churn); #7 clear `wasRunning` flag on unexpected `onDestroy` + freshness timestamp; #8 unchanged (by design — S1 eliminates it at the root).

## 3. Shizuku S0–S4 spec (complete, optional)
Deps: `dev.rikka.shizuku:api:13.1.5` + `provider:13.1.5` (Maven Central, pkg `rikka.shizuku.*`); `rikka.shizuku.ShizukuProvider` in manifest (authority `${applicationId}.shizuku`); Shizuku lib minSdk 24 ≤ ours 26 ✓.

- **S0 Detection:** `ShizukuBridge` object — `pingBinder()` + `checkVersionCode() >= 11` + `Shizuku.isReady()`; binder lifecycle listeners (received/dead → re-bind after app kill); runtime-permission-style request behind Settings master gate `shizukuEnabled` (default OFF).
- **S1 Capture — `ShellScreencap`:** Shizuku UserService (separate process, shell uid 2000; no `registerReceiver`/`getContentResolver` there) runs `screencap`. Raw RGBA from `/data/local/tmp` (fast) preferred over PNG — data path back to app process = device experiment (chunked binder/shared memory vs MediaStore file); latency budget 0.2–0.4 s/frame (scan loop polls 0.5–1 s ✓). Fallback chain via pref `captureMethod` = `auto|screencap|projection`; auto: MediaProjection (consent path) → screencap → pause+prompt. NO consent dialog → kills #1/#8 at root. Screen must be on (screencap grabs Keyguard when off — document).
- **S2 Input:** pref `inputMethod` = `auto|input|accessibility`; auto: a11y `dispatchGesture` when bound, else `input tap/swipe` via shell (INJECT_EVENTS — bypasses Honor "a11y off after kill", a11y fallback retained). Normalized coords → device px; `settings put global {window,transition,animator}_animation_scale 0` while input mode (restore on disable).
- **S3 Watchdog (headless restart):** shell-side UserService loop polls `pidof com.sqcocbot.app` (~10 s); on death → `am start-foreground-service -n com.sqcocbot.app/.CaptureService --es action HEADLESS` with exponential backoff (1→2→4→…→60 s cap; reset on healthy run). Headless mode = no projection extras → service runs S1 screencap + S2 input, zero consent. Only viable headless because screencap needs no consent. **Open question → device experiment:** FGS type for headless promotion on A14+ — test matrix {`mediaProjection` type w/o grant, `specialUse`, `dataSync` (6 h cap), plain `am startservice` + promote}; record winner. Daemon (`app_process`, shell) is immune to OEM app-kills; dies on reboot only.
- **S4 Boot:** BootReceiver (exists) + Shizuku coordination — on boot: if `shizukuEnabled` AND Shizuku ready (v13.6.0 trusted-Wi-Fi auto-start) → re-bind + re-arm watchdog + optional headless start; else current notification re-arm.
- **Settings + Status UI:** `shizukuEnabled`, `captureMethod`, `inputMethod`; Settings card + Onboarding step showing Shizuku state (not installed / not started / permission denied / binder dead / ready); pairing guide TEXT only — Honor wireless-debugging steps (A11+, no PC), GitHub APK note (Play stuck 13.5.4), "re-tap Start after every reboot" honesty. No in-app download.

## 4. Zero-forced-stop architecture (layer → kills which REA path)
```
L1 FGS mediaProjection + START_STICKY (null-safe) + action sync   → #1 crash, #4 desync
L2 Global crash handler (log + notify + restart policy)           → #3 process death
L3 OEM whitelist: DoZE + App Launch + a11y monitor/prompt         → #2 silent kill, a11y-off no-op
L4 WakeLock re-acquire + Bitmap pooling                           → #5 stall, #6 churn
L5 BootReceiver re-arm + flag freshness                           → #7 phantom, #8 re-grant prompt
L6 Shizuku S1–S4: screencap(no consent) + input + watchdog + boot → #1/#2/#4/#8 at root
```
Every REA path is covered by ≥1 layer; L6 makes L1–L5 failures survivable (OEM kill → watchdog headless restart). Without Shizuku, L1–L5 = today's app fully functional: no crashes, kills end in a graceful re-grant prompt — never a dialog.

## 5. Verification (CHECKEREA gate)
1. #1 guard order: null Intent → NO `startForeground` call, notification posted, `stopSelf()` (probe test asserts call order).
2. Crash handler: uncaught exception (UI thread) → logged + notified + policy executed; no crash dialog (Robolectric).
3. a11y monitor: service disabled → prompt shown; re-enabled → prompt cleared.
4. Shizuku S0–S4 unit tests: mocked IShizukuService/binder lifecycle, screencap decode (raw + PNG fixtures), input command generation (coords/scaling/animation toggles), watchdog backoff + restart logic, boot coordination.
5. Bitmap reuse: capture-loop test asserts one Bitmap instance reused (no per-frame allocation churn).
6. WakeLock still paired after refactor (existing + re-acquire tests).
7. All 250 prior tests green; `audit_parity` 0; Actions build SUCCESS; same release keystore (no uninstall break from v0.3.0).
8. Shizuku-optional: full suite + app runs with Shizuku absent/stale (no crash, auto falls back projection + a11y).

## 6. Honest limits
- Headless FGS type on A14+ = device experiment (S3) — validate on Honor 200 Pro before S3 ships enabled.
- Shizuku session dies at reboot → re-tap Start (v13.6.0 trusted-Wi-Fi auto-start mitigates); S4 assists, never eliminates.
- screencap captures lockscreen when screen off → bot requires screen on (same as today).
- Play's Shizuku stale (13.5.4, broken on newer Android) → user installs GitHub APK (guidance text only).
- screencap latency 0.2–0.4 s/frame: fine for the scan-based loop, not 60 fps.
- MagicOS killing the Shizuku daemon = expected no (shell process, not an app) — verify on device.
- No-ban story unchanged: `input` injection is still automation; ToS risk identical to v0.3.0.

## 7. Phases for CODEREA (each → CHECKEREA criteria)
- **G1 crash fixes** (#1,#3,#4–#8): verify §5 items 1,2,5,6 + 250 green.
- **G2 OEM + Honor flow** (#2): verify item 3 + onboarding copy honesty.
- **G3 Shizuku S0+S1**: deps + ShizukuBridge + ShellScreencap + `captureMethod` fallback; verify item 4 (S0/S1) + item 8.
- **G4 Shizuku S2+S3**: ShellInput + animation settings + headless mode + watchdog (backoff); verify item 4 (S2/S3); device-experiment doc for FGS type.
- **G5 S4 + settings + UI**: boot coordination + 3 prefs + status UI + pairing guide; verify item 4 (boot) + UI states.
- **G6 v0.3.1 release**: version bump (0.3.1/vc4) + README Shizuku section + Actions APK; verify item 7 + full §5.

## 8. Risks / gotchas / on-device smoke (user, Honor 200 Pro)
- G4 blocked on device experiment before S3 ships: FGS-type matrix, screencap latency (1080p vs 1.5K → raw vs PNG), daemon survival, exact sticky-crash exception via logcat (confirms #1).
- UserService quirks: no Context services in that process; shell-uid file perms; test both data paths (binder-chunked vs file).
- Do NOT break: 250-test baseline, WakeLock pairing, release-signature identity (same keystore).
- Post-G6 smoke: kill via dev-options → no dialog (sticky path); screencap mode frames; input taps with a11y off; watchdog restart after kill; reboot → re-arm.

## CODEREA task list (exact order)
1. G1: #1 null-intent guard reorder (~10 lines) + #4 action-sync guard + probe tests.
2. G1: `BotApp` Application class + UncaughtExceptionHandler + restart policy + tests.
3. G1: #5 WakeLock re-acquire (screen-on + refresh timer) + #6 Bitmap pooling + #7 boot-flag freshness + tests.
4. G2: Honor App-Launch onboarding flow + a11y state monitor/prompt + honest `isBatteryWhitelisted` copy + tests.
5. G3: Shizuku deps + ShizukuProvider manifest + ShizukuBridge (S0) + ShellScreencap (S1) + `captureMethod` fallback chain + mock tests.
6. G4: ShellInput (S2) + animation settings + headless CaptureService mode + watchdog (S3, backoff) + mock tests + FGS device-experiment write-up.
7. G5: Boot/Shizuku coordination (S4) + prefs (`shizukuEnabled`/`captureMethod`/`inputMethod`) + status UI + pairing-guide text.
8. G6: v0.3.1 (vc4) + README + Actions release + final §5 gate.
Gate per phase: CHECKEREA criteria in §7; final gate = full §5.

Next: CODEREA — start G1 task 1. Memory updated below.