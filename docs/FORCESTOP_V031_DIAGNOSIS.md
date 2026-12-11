# FORCESTOP_V031_DIAGNOSIS.md — why v0.3.1 STILL force-stops on Honor 200 Pro

> REA (4REA's) · 2026-12-11 · Target: `~/SQCOCBot` HEAD=cafb67b (v0.3.1 / vc4, targetSdk 35, minSdk 26)
> Authorization: own project. Method: full source read of every crash/kill surface (CaptureService, BotApp, CrashHandler, MainActivity, BootReceiver, BootCoordination, ShizukuBridge, ShellScreencap, ShizukuScreencapService, ShellInput, WatchdogRestart, BotLoop, BotUiState, SettingsStore, Hardening, BotAccessibilityService, OverlayController, OcrReader, ActivityLogWriter, OemGuard, UI fragments) + v0.3.0→v0.3.1 diff + web research (A12-15 FGS enforcement, FGS-timeout crash, crash-dialog suppression, A13 notification permission, A14 mediaProjection FGS).
> Scope note: read-only on source; this doc + rea-memory are the only writes.

---

## 0. TL;DR — top-3 most likely causes for THIS user

1. **NOTIFICATION PERMISSION NEVER REQUESTED (all graceful paths invisible).** `POST_NOTIFICATIONS` is declared in the manifest but **no code ever requests it at runtime** (grep-verified: zero `requestPermissions`/`areNotificationsEnabled` hits). On A13+ an unrequested permission = DENIED by default → the FGS notification, the G1 "re-grant capture" notification, the crash notification, and the a11y-off notification are **all hidden** (verified: A13 hides FGS notifications when denied — SO 72664186 + Compose docs "non-exempt (including FGS)"). Result: every G1-G5 "graceful" path fires but the user sees NOTHING → the bot just dies → perceived as "force-stop". This single gap neuters the entire zero-forced-stop UX.
2. **FGS-TIMEOUT CRASH (`ForegroundServiceDidNotStartInTimeException`) — a v0.3.1 REGRESSION class.** `regrantAndStop()` (CaptureService.kt:350-355) posts a notification + `stopSelf()` **without ever calling `startForeground()`**. When the service was started via `startForegroundService()` (BotUiState.startService:52, MainActivity.startHeadlessBoot:240, watchdog `am start-foreground-service`), the platform requires promotion within ~5 s — **`stopSelf()` does NOT cancel it** (verified: notifee PR #1202 "stopSelf() before startForeground → crash"; Android docs troubleshooting page). Reachable when: (a) headless boot tap races a Shizuku death → `regrantAndStop()`; (b) watchdog headless restart where `startHeadless()`'s specialUse promotion throws (caught → unpromoted → the KDoc's "stay a plain started service" is WRONG under `am start-foreground-service`); (c) `startForegroundCompat()` throws on the legal path (edge). Also UNVERIFIED whether a sticky re-creation re-applies the FGS requirement — if yes, the G1 null-intent path crashes too (the dialog would persist with a different exception than v0.3.0's SecurityException).
3. **CrashHandler does NOT suppress the dialog — it chains to death.** BotApp.handleCrash logs + notifies + **calls `prev.uncaughtException`** (BotApp.kt:90-96) = KillApplicationHandler → process death → framework "keeps stopping" dialog (its own KDoc admits the limit). So ANY uncaught exception on ANY thread (not just main) still ends in the dialog. Research: the dialog IS suppressible — don't chain; `Process.killProcess()` directly (SO 46070393: "System.exit()/Process.killProcess() solved it") or keep the process alive (Nightly Nexus). v0.3.1 chose the one policy that guarantees the dialog.

If the user literally sees **"SQCOCBot keeps stopping"** → cause 2 or 3 (get crash.log to tell them apart: the exception NAME is in the crash.log line). If the bot just **vanishes/stops with no dialog** → cause 1 + OEM kill (silent), with zero user-visible feedback.

---

## 1. Crash vs OEM-kill disambiguation (for the user)

| Symptom | What it is | Evidence trail |
|---|---|---|
| "SQCOCBot keeps stopping" dialog | Uncaught Java exception (incl. FGS-timeout) → process death | `filesDir/crash.log` gets a line (BotApp writes BEFORE dying) + (if notifications enabled) "SQCOCBot crashed — tap to reopen. Last: <exception>" |
| Bot silently dies, notification vanishes, no dialog | OEM kill (MagicOS App launch / battery / recents swipe) | NO crash.log line; activity.log just stops; re-grant notification posted but INVISIBLE (cause 1) |
| "isn't responding" dialog | ANR (different thing) | ANR trace in /data/anr |
| App icon gone from recents + bot dead | MagicOS force-stop from App launch manager | Silent; re-enable autostart per G2 guide |

**User-side checks (no PC needed):**
1. Open app → **Activity Log page** → crash lines show as `category=crash` entries (BotApp also writes them to the village activity.log when an account is loaded).
2. Settings → Apps → SQCOCBot → **Notifications** → is it ALLOWED? (If OFF → cause 1 confirmed; enable it.)
3. After a "force-stop": does a **"SQCOCBot crashed — tap to reopen"** notification exist in the shade? Its text contains the exception message.
4. Termux + wireless-debugging adb (phone-to-self): `adb logcat -d | grep -iE "FATAL|AndroidRuntime|sqcocbot"` → the exact exception + stack. Or `adb shell dumpsys activity services com.sqcocbot.app | grep -iE "isForeground|fgsType"`.
5. Dev-options → "Force stop" vs wait-for-OEM-kill: if the dialog appears after an OEM kill + sticky restart, it's the sticky-path crash (cause 2c).

---

## 2. Ranked crash/kill table (v0.3.1, Honor 200 Pro / MagicOS / A14-15)

| # | Path | file:line | Likelihood | Dialog or silent |
|---|------|-----------|------------|------------------|
| 1 | **Notification permission never requested** → all notifications hidden (FGS, re-grant, crash, a11y) → every graceful path invisible; bot dies "silently" | manifest:9 (declared) + ZERO runtime request anywhere | **VERY HIGH** (certain on A13+ unless user manually enabled) | Silent (no dialog) — but also no feedback at all |
| 2 | **FGS-timeout: `regrantAndStop()` without `startForeground()`** after a `startForegroundService` start (headless race / promotion-fail / legal-path throw) | CaptureService.kt:350-355; callers :254,:259,:268,:277,:291,:312,:339; startHeadlessBoot MainActivity.kt:240; watchdog ShizukuScreencapService.kt:86-101 | **HIGH** (if Shizuku ON: headless paths live; sticky-restart enforcement UNVERIFIED — device check) | DIALOG (uncaught RemoteServiceException) |
| 3 | **Any uncaught exception → BotApp chains to KillApplicationHandler** → death + dialog (handler adds log+notify only) | BotApp.kt:37-97 (chain at :90-96) | **HIGH** as an amplifier (turns any residual crash into the dialog) | DIALOG |
| 4 | **OEM kill (App launch / battery / recents swipe)** — MagicOS kills process; sticky restart → path 2c or silent death | Hardening/OemGuard = guide-only (no enforcement API exists) | **HIGH** (near-certain over long runs) | Silent |
| 5 | **a11y service off after kill** → loop pauses (monitor) — pause path itself is crash-safe | CaptureService.kt:948-976; OemGuard.kt:140-145 | MEDIUM (follows #4) | Silent (notification hidden per #1) |
| 6 | **S3 watchdog is INERT** — `pidAlive` polls the app's OWN pid from inside the app → always true → restart branch unreachable; L6 "zero forced-stop" layer is vacuous | CaptureService.kt:133-157 (pollAlive), WatchdogRestart.kt:285-309 | CERTAIN (by construction) | n/a (no effect either way) |
| 7 | **specialUse FGS promotion untested on device** — G4 device-experiment matrix never recorded as run (git log/docs silent); if MagicOS refuses, headless = path 2b crash | CaptureService.kt:393-404; manifest:8,82 | MEDIUM (only with Shizuku ON) | DIALOG via 2b |
| 8 | **Sticky restart → regrantAndStop** — safe IF system restart doesn't set fgsRequired; UNVERIFIED on MagicOS/A14-15 | CaptureService.kt:277 → :350 | MEDIUM (verify) | DIALOG if enforced, else silent |
| 9 | **SettingsStore.load() unguarded JSON** (`JSONObject(f.readText())` throws on corrupt file) on main-thread call sites: applyTheme/onCreate, screenReceiver, onServiceConnected, consumeBootStart, swipeEnabled | SettingsStore.kt:95-99; callers CaptureService.kt:889,926,618,730; MainActivity.kt:196,320; ThemeManager.kt:35 | LOW (atomic tmp+rename makes corruption near-impossible) | DIALOG if it ever fires |
| 10 | **UI edge crashes**: BotManager `lockFile.writeText` unguarded (BotManager.kt:66); Onboarding `market://` startActivity unguarded (Onboarding.kt:104); OverlayController `addView` unguarded (OverlayController.kt:75) | as listed | LOW | DIALOG |
| 11 | **Native crash** (ML Kit OCR native lib) — no Java handler catches SIGSEGV; tombstone only | OcrReader.kt (ML Kit bundled) | LOW | DIALOG (no crash.log line!) |
| 12 | WakeLock 4h expiry / bitmap churn / boot phantom — fixed in G1 (re-acquire, FramePool, freshness) | CrashHandler.kt:139-152; CaptureService.kt:1289-1321 | FIXED | n/a |

---

## 3. Main-thread suspects (the dialog-makers) — task 1

Every uncaught exception on the MAIN thread (or any thread — the handler kills regardless) = dialog. Audited surfaces:

| Surface | Thread | Guarded? | Notes |
|---|---|---|---|
| `onStartCommand` start branch (:278-340) | main | ✅ try/catch→regrantAndStop | BUT the catch leads to path-2 crash (no promotion) |
| `onStartCommand` action branches (:245-272) | main | ⚠️ BotUiState.stop/pause/endBattleNow unguarded | They only flip volatiles + SharedPreferences.apply — safe in practice |
| `regrantAndStop` (:350-355) | main | ✅ notif guarded, recordRunning safe | The PROBLEM is what it does NOT do (no promotion) |
| `screenReceiver.onReceive` (:886-917) | **main** | ⚠️ `loadApp()` unguarded (:889) | Fires on EVERY screen on/off while running; corrupt-file → crash (low prob) |
| `onServiceConnected` (screencapConnection :161-186) | **main** | ⚠️ `startShellInputIfEnabled`/`startWatchdogIfEnabled` call `loadApp()` unguarded (:618,:730) | Binder callback = main thread; rest of the chain guarded |
| Shizuku binder listeners (ShizukuBridge.init callbacks :317-329,:368-380) | main (Shizuku dispatches on main) | ⚠️ `loadApp()` unguarded inside | `ShizukuBridge.isReady` itself never throws (all wrapped) |
| `startHeadlessBoot` (MainActivity:235-243) | main | ✅ | But starts an FGS-service → path 2a |
| `consumeBootStart` (MainActivity:175-228) | main | ⚠️ `loadApp()` :196 unguarded | Only when pending_boot_start fresh |
| `swipeEnabled()` (MainActivity:319-323) | main (every fling) | ⚠️ `loadApp()` unguarded | |
| `ThemeManager.applyTheme` → `readThemeName` → `loadApp()` | main (onCreate, before super) | ⚠️ unguarded | Corrupt app-settings.json → crash on EVERY launch |
| UI fragments (Pages1/2/3, Onboarding, BotManager, ReportDialogs) | main | ✅ JSONL parses guarded per-line; ⚠️ 3 unguarded spots (table #10) | Large surface, mostly safe |
| ImageReader listener (:419-443) | capture thread | ✅ try/catch + finally close | |
| Screencap ticker (:480-518) | capture thread | ✅ ShellScreencap never throws; deliverScreencapFrame guarded; ⚠️ `loadApp()` :491 unguarded | |
| Watchdog ticker (:744-754) | watchdog HandlerThread | ✅ tick() guards pollAlive; restart lambda guarded; WatchdogStatus.sync safe | Inert anyway (#6) |
| Wake ticker (:923-937) | wake HandlerThread | ⚠️ `loadApp()` :926 unguarded | |
| a11y monitor ticker (:948-975) | a11y HandlerThread | ✅ pause path safe (requestPause + guarded log) | |
| BotLoop steps | botloop thread | ✅ executeGuarded + loop-level catch (:1028) | Step crash ≠ process death |
| BootReceiver.onReceive | main | ✅ whole body try/catch (:34-124) | |
| Crash notification post (BotApp:106-127) | crashing thread | ✅ guarded | |

**Verdict:** no SMOKING-GUN unguarded main-thread throw remains except `SettingsStore.load()` corruption (theoretical) + 3 UI edges. The persistent dialog is more likely path 2 (FGS-timeout, an exception the app never sees coming — it's thrown by the framework AFTER onStartCommand returns) or path 3 (any residual exception → chained death).

---

## 4. G1-G6 regression hunt (v0.3.0 edbfcde → HEAD cafb67b)

- **G1 #1 null-intent guard** (CrashHandler.kt:53-88 + CaptureService:216-277): order fixed correctly; headless detection before the guard (G4 gate fix #1) is correct. **BUT** the guard's exit (`regrantAndStop`) never promotes → FGS-timeout class (path 2). v0.3.0 promoted unconditionally (crashed differently: SecurityException on sticky); v0.3.1 doesn't promote (crashes via timeout if enforced). **Net: the dialog may persist with a new exception name.** Verify via crash.log.
- **G1 #3 BotApp handler**: logs + notifies + chains → dialog persists by design (KDoc admits). No regression, but no suppression either.
- **G1 #4 action-sync**: dead-service tray actions → regrantAndStop — tray uses `PendingIntent.getService` (startService, no fgsRequired) → safe as-is.
- **G1 #5/#6/#7**: wake re-acquire paired, FramePool reuse, boot freshness — all verified sound, no new crash surface.
- **G2**: OemGuard guide-only (no enforcement possible — honest); a11y monitor pause path crash-safe; `<queries>` block added (fixes PackageManager probes) ✓.
- **G3**: ShizukuBridge fully wrapped (probe/isReady/launchIntent/init/release never throw) ✓; ShellScreencap.capture never throws ✓; ShizukuScreencapService never throws across binder ✓; UserService bind/unbind paired in onDestroy (:1126-1132) ✓. **Rebind race**: `bindScreencapService` on re-start overwrites `captureThread`/`watchdogThread` without quitting the old HandlerThread (thread leak, not crash). `getMediaProjection` called again on double-start without stopping the old projection (leak, not crash).
- **G4**: WatchdogDriver guarded but **inert** (#6). `startHeadless` promotion catch comment is misleading (path 2b). restoreAnimations persist-to-prefs on dead binder: guarded ✓, main-thread (onDestroy) ✓.
- **G5**: BootCoordination pure functions ✓; BootReceiver fully guarded ✓; MainActivity.consumeBootStart mostly guarded (⚠️ loadApp :196).
- **G6**: release only. **No device-experiment record anywhere** (git log + docs) — the specialUse FGS-type matrix (ARCHITECTURE.md:429-448) was never run on the Honor 200 Pro. S3 shipped "enabled" anyway.

---

## 5. specialUse FGS on A14+ — status (task 3)

- Manifest: `foregroundServiceType="mediaProjection|specialUse"` + `FOREGROUND_SERVICE_SPECIAL_USE` permission ✓ (both declared — promotion won't throw for missing type/permission).
- **Device-verified: NO.** The experiment matrix exists only as a doc (ARCHITECTURE.md:429-448). G6 shipped without it.
- **What happens if promotion throws on this device**: `startHeadless()` catches it (:399-404) → service stays unpromoted → **under `am start-foreground-service` (fgsRequired) → `ForegroundServiceDidNotStartInTimeException` ~5 s later → DIALOG**. The catch's "stay a plain started service" comment is only true for the `am start-service` fallback family, never for the FGS family. This is the concrete crash the untested experiment was supposed to catch.
- **Trace of startHeadless → promotion coverage**: `onStartCommand` headless branch (:285-294) → `startHeadless()` (:366-408) → promotion in try/catch (:384-404) → **catch does NOT stop the service or promote an alternative** → running=true + loop starts → timeout bomb. Fix: on promotion failure, either `stopSelf()` immediately (still crashes under fgsRequired!) — no: **promote specialUse is the only safe promotion; if IT fails, the service must `stopSelfAndIntent`… actually the correct fix: never reach an unpromoted state under fgsRequired — if specialUse promotion fails, log + notify + `stopSelf()` is STILL a crash; the only fully-safe pattern is to guarantee a promotion attempt with a type that cannot fail (specialUse with declared permission cannot fail for permission reasons; MagicOS could still refuse — then the service should be started via plain `am start-service` instead, which the UserService fallback already implements). RECOMMENDATION: make the watchdog use `am start-service` (no fgsRequired) + self-promote specialUse in the service; treat promotion failure as "stay background started service" legitimately.**

---

## 6. MediaProjection FGS lifecycle on A14 (task 4)

- Consent: `createScreenCaptureIntent` → `onActivityResult` (RESULT_OK && data!=null gate, MainActivity:443) → `startForegroundService` from foreground → legal. ✓
- Promotion order: `startForegroundCompat()` (mediaProjection type, :295) BEFORE `getMediaProjection` (:297) — correct for A14 (FGS-type prerequisites are permission-based; the "projection requires mediaProjection FGS" enforcement is satisfied because the FGS is live before `createVirtualDisplay`). ✓ No crash path found here.
- Screen-off: VirtualDisplay keeps compositing Keyguard; screencap path guards screen-off (:484). No throw. ✓
- Grant expiry/revocation mid-run: `onFrameMissing` → pause + prompt (BotLoop:296-303) — graceful, but notification HIDDEN (cause 1) → user never sees the prompt → bot appears dead. ✓ no crash.
- Double-start: second `getMediaProjection` without `projection.stop()` → leak (old projection object orphaned) — not a crash; note for v0.3.2.

---

## 7. MagicOS/Honor specifics (task 5)

- **App Launch manager**: G2 = GUIDE ONLY (OemSteps intent chain + manual copy). No public API to enforce/detect → cannot be enforced; `launchCheck`/`autostartCheck` honestly return "unknown" (Hardening.kt:140,148). The kill still happens; mitigation = the (currently invisible) re-grant flow + user manual settings.
- **Recents swipe**: MagicOS treats swipe-away as kill → process death → sticky restart (if MagicOS honors START_STICKY) → path 2c/8, else silent.
- **a11y-off-after-kill**: monitor pauses the loop (crash-safe ✓) + notification (hidden ✗). With Shizuku S2 shell input, taps survive a11y-off — but S2 only active when Shizuku ready.
- **Notification denial**: `nm.notify` no-ops silently (no crash) — but see cause 1: this is THE feedback gap.

---

## 8. CrashHandler reality (task 6) — is the dialog suppressible?

**Current behavior (BotApp.kt:37-97):** `setDefaultUncaughtExceptionHandler` → handleCrash → (1) crash.log + village activity.log, (2) crash notification (if prefs.notif), (3) **`prev.uncaughtException(t, e)`** → KillApplicationHandler → `Process.killProcess` + SIGQUIT → process death → AMS crash handling → **"keeps stopping" dialog** (foreground app; MagicOS may show it more aggressively — verify). The KDoc is honest: "The system dialog cannot be suppressed 100% when the main thread dies (the framework shows it after the handler chain)."

**Research verdict: the dialog IS suppressible.**
- SO 46070393 ("Replacing Default Uncaught Exception Handler To Avoid Crash Dialog"): swallowing alone → app freezes/ANR; **`System.exit()` / `Process.killProcess()` from the handler solved it** (silent death, no dialog).
- Nightly Nexus "Suppress the Android Crash Dialog": a handler that does NOT chain to the default keeps the process alive → no dialog (but the crashed thread is gone — risky on main thread).
- The dialog is tied to the AMS crash-report path triggered by the default handler chain; `Process.killProcess()` without chaining = abnormal death = no dialog (same class as an OEM kill).

**v0.3.2 recommendation:** handleCrash → log → notify → **`Process.killProcess(Process.myPid())`** (NO prev chain). Optional: if Shizuku watchdog (once real) can restart → exit silently; else post relaunch notification (already done) + exit. Trade-off: user loses the dialog but gains crash.log + notification + no crash-loop. **Verify on MagicOS** that a self-killProcess truly shows no dialog (OEMs vary).

---

## 9. v0.3.2 fix plan (ranked by impact)

1. **P0 — Request POST_NOTIFICATIONS at runtime** (first launch + before first Start). Without it NOTHING the app says is visible on A13+. ~20 lines (permission request in MainActivity.onCreate or Onboarding gate; re-check `areNotificationsEnabled` before relying on notifications). *Impact: makes every existing G1-G5 safety net actually reachable by the user.*
2. **P0 — Kill the FGS-timeout class**: `regrantAndStop()` must **promote before stopSelf**: `startForeground(NOTIF_ID, regrantNotif, FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` (specialUse declared, no grant needed, cannot fail on permission grounds) → then post the re-grant notification → `stopSelf()`. Covers: headless race, promotion-fail, legal-path throw, sticky-restart-if-enforced. Also fix `startHeadless()`'s catch: on promotion failure → `stopSelf()` is NOT enough under fgsRequired → prefer the watchdog's `am start-service` fallback family (no fgsRequired) so "stay background" is legitimate. *Impact: removes the most likely v0.3.1 dialog regression.*
3. **P1 — BotApp: suppress the dialog** — replace the prev-chain with `Process.killProcess` (research-verified) + keep log/notify; add a "crash auto-restart" option that relaunches MainActivity via the notification tap (already wired). *Impact: no more "keeps stopping" even if a residual exception exists.*
4. **P1 — Make S3 real**: move the poll loop **shell-side** (a long-running thread inside `ShizukuScreencapService`, started on bind, polling `pidof` every 10 s, `am start-service` + self-promote specialUse, backoff ladder, disarm via a binder flag the app sets on user stop). The app-side WatchdogDriver is inert (#6) — keep it only as a status mirror. Run the FGS-type device matrix (ARCHITECTURE.md:429-448) BEFORE enabling. *Impact: the only layer that survives a full OEM process kill.*
5. **P2 — Crash-report EXPORT**: button in Settings/Report → zip or share-sheet `crash.log` + village `activity.log` + device info (model, MagicOS version, app version, notification/a11y/DoZE states, last 50 log lines) via `Intent.ACTION_SEND` (FileProvider already present) — user sends evidence WITHOUT adb/logcat. *Impact: turns every future "force-stop" report into a diagnosed one.*
6. **P2 — Harden `SettingsStore.load()`**: try/catch the JSON parse → fall back to defaults + rewrite the file (self-heal). Removes the theoretical corrupt-file crash on 6+ main-thread call sites.
7. **P3 — Misc hygiene**: guard BotManager `lockFile.writeText`; guard Onboarding `market://` startActivity (try/catch → browser fallback); quit stale `captureThread`/`watchdogThread` before re-creating on rebind; `projection?.stop()` before re-`getMediaProjection` on double-start; device-verify sticky-restart enforcement (dev-options force-stop → watch crash.log).
8. **P3 — User checklist in-app** (Onboarding): "Allow notifications" step + "Lock in recents" + App-launch guide with a "I did it" confirm — since enforcement is impossible, make the guided flow impossible to skip silently.

---

## 10. Evidence index

- BotApp.kt:37-46 (handler install), :48-97 (handleCrash; chain at :90-96), :106-127 (crash notification), KDoc :25-27 (dialog-limit admission).
- CrashHandler.kt:53-88 (decideOnStart), :115-120 (decideCrash autoRestart=false).
- CaptureService.kt:216-341 (onStartCommand), :350-355 (regrantAndStop — NO promotion), :366-408 (startHeadless; promotion catch :399-404), :1078-1104 (startForegroundCompat mediaProjection), :1106-1146 (onDestroy), :886-917 (screenReceiver main-thread loadApp :889), :133-157 (watchdog pollAlive = own pid).
- BotUiState.kt:44-53 (startForegroundService), MainActivity.kt:235-243 (startHeadlessBoot startForegroundService), :441-450 (consent gate).
- ShizukuScreencapService.kt:86-101 (restartHeadless: `am start-foreground-service` primary).
- WatchdogRestart.kt:285-309 (tick; pollAlive guarded→true on error).
- SettingsStore.kt:95-99 (load unguarded), :162-168 (save atomic).
- Manifest:8 (FOREGROUND_SERVICE_SPECIAL_USE), :82 (`mediaProjection|specialUse`), :9 (POST_NOTIFICATIONS — never requested).
- OcrReader.kt:45-57 (ML Kit guarded), :76-100 (readLines guarded).
- v0.3.0 onStartCommand (git show edbfcde): `startForegroundCompat()` BEFORE null check — the original #1 crash.
- Web: SO 72664186 (A13 FGS notif hidden when denied), Compose notif-permission docs ("including FGS"), Android FGS troubleshooting (ForegroundServiceDidNotStartInTimeException = internal exception → dialog), notifee PR #1202 (stopSelf-before-startForeground crashes), SO 46070393 (Process.killProcess suppresses dialog), Nightly Nexus (suppress crash dialog), SO 78869537/77307867 (A14 mediaProjection FGS permission SecurityException — both permissions declared here), SO 79355180 (projection requires mediaProjection FGS — satisfied by promotion order).

---

## HANDOFF

**PLANNEREA:** sequence v0.3.2 as: (1) P0 notification-permission request + (2) P0 regrantAndStop specialUse promotion + startHeadless catch fix (tiny, kills the FGS-timeout class + makes feedback visible), (3) P1 BotApp killProcess-no-dialog + (4) P1 shell-side watchdog (device-experiment gate), (5) P2 crash-export + SettingsStore self-heal, (6) P3 hygiene. Add a device-verification checklist for the user (Section 1) BEFORE coding — the crash.log exception NAME decides whether the user's dialog is path 2 or path 3.

**CODEREA:** exact fixes with file:line in Section 9. The regrantAndStop promotion is ~8 lines (CaptureService.kt:350). The BotApp change is ~5 lines (BotApp.kt:88-96). Notification request ~20 lines (MainActivity). Shell-side watchdog: new thread in ShizukuScreencapService + binder `watchdogStart/Stop` methods (AIDL change).

**CHECKEREA:** verify (a) regrantAndStop promotes specialUse BEFORE stopSelf on every needsConsent path; (b) startHeadless promotion-failure no longer leaves an fgsRequired-unpromoted service; (c) BotApp no longer chains to prev (dialog suppressed) and still logs+notifies; (d) notification permission requested before first notification-dependent flow; (e) shell-side watchdog restarts after a FULL process kill (device); (f) 250-test baseline green; (g) same release keystore.

**Risks/gotchas:** MagicOS may show its own crash UI on abnormal death (verify killProcess suppression on-device); sticky-restart fgsRequired enforcement unverified (device check); specialUse promotion unverified (run the matrix); shell-side watchdog must not resurrect a user-stopped bot (disarm flag); UserService thread must die with the Shizuku session (no leak across reboots).