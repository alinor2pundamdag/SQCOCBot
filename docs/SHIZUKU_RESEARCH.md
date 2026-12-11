# SHIZUKU_RESEARCH.md — Forced-Stop Root Cause + Shizuku Integration Research

> REA (4REA's) · 2026-12-11 · Target: `~/SQCOCBot` (own project, v0.3.0 / vc3, targetSdk 35, minSdk 26)
> Scope: (A) trace every force-stop/kill path in code; (B) research Shizuku as the reliability layer.
> Method: full source read (CaptureService, BotLoop, Hardening, BotUiState, BootReceiver, MainActivity, BotAccessibilityService, BotSteps, OcrReader, OverlayController, Manifest, build.gradle) + web research (Shizuku-API README, Shizuku releases, Android 14 FGS docs, Honor/MagicOS guides, vdisplay-android).

---

## PART A — FORCED-STOP ROOT CAUSE

### A.0 How the bot actually runs (baseline)

- `MainActivity.requestStart()` → `startActivityForResult(createScreenCaptureIntent())` → `onActivityResult` → `BotUiState.startService()` → `ContextCompat.startForegroundService()` with the MediaProjection result extras. **Start is always from a foreground Activity — the normal start path is legal on Android 14+.**
- `CaptureService` is declared `foregroundServiceType="mediaProjection"` (Manifest:51-54), calls `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` (CaptureService.kt:296-300), runs an ImageReader capture thread + a `botloop` thread, returns **START_STICKY** on every path (CaptureService.kt:81,85,89,97,113).
- No `Application` class, **no `setDefaultUncaughtExceptionHandler` anywhere** (grep-verified). Any unguarded exception on any thread = process death = the "SQCOCBot keeps stopping" dialog the user calls "force-stop".

### A.1 KILL-PATH TABLE (ranked by probability for Honor 200 Pro / MagicOS 8-9 / Android 14-15)

| # | Kill path | Code location | Likelihood (Honor) | Mitigation exists? | GAP |
|---|-----------|---------------|--------------------|--------------------|-----|
| **1** | **START_STICKY re-creation crashes on Android 14+**: OEM kills process → system restarts service with `null` Intent → `onStartCommand` falls through the `when` (no action match) → `startForegroundCompat()` runs **before** the `data == null` check → `startForeground(id, notif, TYPE_MEDIA_PROJECTION)` with **no valid projection grant** and app in background → `SecurityException` / `ForegroundServiceStartNotAllowedException` → **crash dialog**. | CaptureService.kt:74-114 (fall-through at :100), :296-300 | **HIGH — #1 suspect.** MagicOS kills backgrounded apps by default; sticky restart then crashes. | ❌ None | The `data == null` guard (:104-107) is **dead code for the crash** — `startForegroundCompat()` already threw at :100. Must null-check **before** promoting to FGS, and never use `mediaProjection` type without a grant. |
| **2** | **OEM battery/app-launch kill (silent death)**: MagicOS "App launch → Manage automatically" + DoZE kill the process. If sticky restart happens → path #1 crash; if not → bot dies silently (notification vanishes, loop gone). Honor also **turns the AccessibilityService off after a force-stop/kill** until re-enabled → taps become no-ops even if the service survives. | Hardening.kt:84-114 (whitelist = DoZE only), Manifest (no Honor-specific handling) | **HIGH** (near-certain over long runs with screen off) | ⚠️ Partial: `batteryWhitelistIntent` fires `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (DoZE prompt) + `isBatteryWhitelisted` checks `isIgnoringBatteryOptimizations`. | **DoZE ≠ Honor App Launch.** Nothing guides the user to Settings → Apps → App launch → SQCOCBot → *Manage automatically OFF* → enable *Auto-launch + Secondary launch + Run in background*, nor "Lock in recents". `isBatteryWhitelisted` returns true (false reassurance) while MagicOS still kills the app. |
| **3** | **No global crash handler**: any unguarded exception (main thread, capture thread, notification delivery) kills the process with the system dialog. The F4 "crash guard" only wraps `step.execute()` (BotLoop.kt:176-190) and the loop thread has a `catch (Throwable)` (CaptureService.kt:240-242) — but `onStartCommand`, `startForegroundCompat`, the ImageReader listener, and all UI code are unguarded. | whole app; no Application class | **MEDIUM** | ❌ None | Add a `Thread.setDefaultUncaughtExceptionHandler`: log to file + post "bot stopped: <reason>" notification + graceful `stopSelf`, instead of the system crash dialog. |
| **4** | **Notification action on a killed service**: tapping Pause/Stop/End-battle in the tray after an OEM kill delivers `onStartCommand(action)` → action branch returns `START_STICKY` **without** `startForeground` and without projection data → service runs but never captures; state desync (user sees "Stopped" but service lingers, or FGS-promotion violation). | CaptureService.kt:75-99 | **MEDIUM-LOW** | ❌ None | Action branch should verify the service is actually capturing; if not, post a "re-grant capture" notification instead of pretending. |
| **5** | **WakeLock 4h silent expiry**: `acquire(WAKELOCK_TIMEOUT_MS=4h)` (Hardening.kt:24,62) — after 4h the lock expires silently; device dozes → CPU suspends → loop stalls (not a crash, but "bot stopped working"). Release is correctly paired in `finally` (CaptureService.kt:244). | Hardening.kt:56-76; CaptureService.kt:184-188,244 | **LOW-MEDIUM** (only runs >4h) | ✅ Paired acquire/release | No re-acquire / no warning before expiry. Re-acquire on a timer while `running`, or document the 4h cap in UI. |
| **6** | **Per-frame Bitmap churn (OOM-adjacent)**: `Bitmap.createBitmap(w,h,ARGB_8888)` **every frame** (~10 MB at 1080p), old bitmap dropped on the floor for GC (CaptureService.kt:129). `image.close()` is correct (:133). On 8-12 GB Honor this is GC pressure/jank, not OOM — but it's wasted allocation in a 60 fps loop. | CaptureService.kt:124-135 | **LOW** (device RAM is ample) | ⚠️ `image.close()` ✅ | Reuse one `mutable` Bitmap + `copyPixelsFromBuffer` into it (swap `latestFrame` reference), or use `acquireNextImage` with a pooled bitmap. |
| **7** | **BootReceiver stale flag**: `recordRunning(true)` only on start; `false` only on stop/endBattle (BotUiState.kt:46,75,89). A **force-stop from Settings** kills the service without clearing the flag → after reboot a phantom "bot was running" notification appears. | BootReceiver.kt:19-58; BotUiState.kt | **LOW** | ✅ Notification-only re-arm (correct — consent can't be re-granted silently) | Minor: clear `wasRunning` also when the service is destroyed unexpectedly (onDestroy) if the stop wasn't user-requested. |
| **8** | **MediaProjection consent lost mid-run** (user revokes / system kills the projection): `onFrameMissing` → pause + "re-grant screen capture" prompt (BotLoop.kt:296-303). **By design**, not a crash — but on Android 14 consent is one-shot per session, so the bot is stuck until the user re-opens MainActivity. | BotLoop.kt:296-303; CaptureService.kt:229-233 | **LOW** (graceful) | ✅ Pause + prompt | **This is exactly what Shizuku `screencap` removes** (see B.3). No consent wall at all. |

### A.2 The headline scenario (why the user sees "force-stop")

On Honor 200 Pro with default settings (App launch = *Manage automatically*, no DoZE exemption granted):

1. User starts the bot → FGS runs, screen capture granted, everything works.
2. User locks the screen / opens another app → MagicOS kills the process after a while (aggressive background policy; FGS-with-notification is *not* exempt on MagicOS).
3. Because the service is **START_STICKY**, Android restarts it with a **null Intent** → `CaptureService.onStartCommand` falls through → `startForegroundCompat()` → **`startForeground(..., TYPE_MEDIA_PROJECTION)` without a projection grant, from the background, on Android 14+** → `SecurityException`/`ForegroundServiceStartNotAllowedException` → **uncaught → "SQCOCBot keeps stopping"**.
4. Even on OEMs/versions where the promotion doesn't throw, the null-intent path is still wrong: it promotes an FGS that can never capture, then `stopSelf()`s — a silent zombie.

**The single highest-value fix** (independent of Shizuku): in `onStartCommand`, check `data == null` **before** `startForegroundCompat()`; on sticky re-creation without consent, **do not** use the `mediaProjection` type — post a "re-grant capture to resume" notification and `stopSelf()`. This converts the #1 crash into a graceful prompt and likely eliminates most "force-stop" reports on its own.

### A.3 Evidence index

- `CaptureService.kt:74-114` — `onStartCommand`: action branches (:76-98) return early; fall-through calls `startForegroundCompat()` at **:100** *before* the `data == null` guard at **:104-107**.
- `CaptureService.kt:296-300` — `startForeground(NOTIF_ID, notif, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` (Q+ branch).
- `CaptureService.kt:81,85,89,97,113` — every return is `START_STICKY` → null-intent re-creation is expected by the system.
- `CaptureService.kt:129` — per-frame `Bitmap.createBitmap`; `:133` `image.close()` (correct).
- `CaptureService.kt:184-188,244` — WakeLock acquire (4h) / release paired in `finally`.
- `Hardening.kt:24` `WAKELOCK_TIMEOUT_MS = 4h`; `:84-106` `batteryWhitelistIntent` (DoZE only); `:109-114` `isBatteryWhitelisted` (`isIgnoringBatteryOptimizations` only).
- `BotUiState.kt:44-53` — `startForegroundService` with projection extras, called from `onActivityResult` (foreground — legal).
- `BotLoop.kt:176-190` `executeGuarded` (step-level crash guard); `:296-303` `onFrameMissing` pause.
- `BootReceiver.kt:19-58` — boot re-arm = notification only (correct for A14+ consent rules).
- `AndroidManifest.xml:5-6,51-54` — `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `foregroundServiceType="mediaProjection"`.
- `build.gradle` — `minSdk 26 / targetSdk 35 / compileSdk 35`, v0.3.0 (vc3).
- grep: **no** `setDefaultUncaughtExceptionHandler`, **no** `Application` class.

---

## PART B — SHIZUKU RESEARCH

### B.1 Shizuku API facts (verified Dec 2026)

| Fact | Value | Source |
|------|-------|--------|
| **API artifact** | `dev.rikka.shizuku:api:13.1.5` (latest, Maven Central, MIT) + `dev.rikka.shizuku:provider:13.1.5` | central.sonatype.com, Shizuku-API README |
| **Old coords** | `moe.shizuku.api` (pre-v11) → `rikka.shizuku` (v11+) → `dev.rikka.shizuku` (current). Package renamed `moe.shizuku.api.*` → `rikka.shizuku.*` at v11. | Shizuku-API README migration guide |
| **Shizuku app version** | **v13.6.0** (GitHub, 2025-05-25; min Android 7.0/API 24, target API 36). ⚠️ **Play Store version stuck at 13.5.4** (broken on Android 16) — recommend GitHub APK / F-Droid, not Play. | RikkaApps/Shizuku releases, APKMirror, GH discussion #1504 |
| **Device requirement** | Android 6.0+ (Shizuku & Sui). API library minSdk 24. **SQCOCBot minSdk 26 ✓.** | Shizuku-API README, settings.gradle |
| **Privilege** | Shell **uid 2000** (ADB backend) or root **0** (Sui/Magisk). `Shizuku.getUid()` tells you which. Shell perms = the ADB shell manifest (INJECT_EVENTS, CAPTURE_VIDEO_OUTPUT, etc.). Shell **cannot** read other apps' `/data`. | Shizuku-API README |
| **Binding** | Add `rikka.shizuku.ShizukuProvider` (authority `${applicationId}.shizuku`, permission `INTERACT_ACROSS_USERS_FULL`) to Manifest. Permission flow mirrors runtime permissions: `Shizuku.requestPermission(code)` / `checkSelfPermission()` / `addBinderReceivedListener` / `addBinderDeadListener`. Sui auto-inits since v12.1.0. | Shizuku-API README |
| **Execution models** | (a) Remote binder calls (`ShizukuBinderWrapper`) — simple, limited; (b) **UserService** — your code runs in a separate process as shell/root uid, no hidden-API restrictions, but not a real app process (no `registerReceiver`/`getContentResolver`); (c) `Shizuku.newProcess` (deprecated, still works) for shell commands. | Shizuku-API README |
| **Daemon persistence** | `shizuku_server` runs as a **shell process via `app_process`**, started by adb or root. It is **not** an app → **immune to MagicOS app-launch/battery kills of other apps**. It **dies on reboot** (session-based). | Shizuku README + guides |
| **Start methods** | Root (direct) · **Wireless debugging (Android 11+, no PC needed)** · Android 13+ v13.6.0: **auto-start on trusted Wi-Fi without root**. After reboot the user re-taps *Start* (pairing normally persists). | shizuku.rikka.app/guide/setup, v13.6.0 changelog |

### B.2 What Shizuku ENABLES for a CoC bot WITHOUT root

1. **`screencap` capture — no MediaProjection, no consent dialog, no status-bar indicator.**
   Shell uid can run `screencap` and capture whatever SurfaceFlinger composites, **including `FLAG_SECURE` windows** (verified: CaptureSecureScreen, SurfaceFlinger root-patch 96cfebc). Output options:
   - `screencap -p /sdcard/x.png` — PNG, slow (encode).
   - `screencap /data/local/tmp/x.raw` — **raw RGBA, fast (~50-150 ms @1080p)**, shell-owned dir readable by a Shizuku UserService → decode to Bitmap.
   - Advanced: a UserService can use `SurfaceControl`/`ScreenshotClient` via hidden APIs for zero-copy (CaptureSecureScreen does this via `app_process`).
   - **This removes the entire MediaProjection consent wall** (kill paths #1, #8) and the BootReceiver re-grant friction.
   - Caveat: not real-time like VirtualDisplay (~0.2-0.4 s/frame round-trip) — fine for a scan-based bot polling at 0.5-1 s, not for 60 fps. Screen-off captures the lock screen (Keyguard), so the bot should run with the screen on (as it does today).

2. **`input tap/swipe` via shell — no AccessibilityService dependency.**
   Shell has `INJECT_EVENTS`; `input tap x y` / `input swipe x1 y1 x2 y2 ms` (and `input -d <displayId>`) inject at the system InputManager level. **Bypasses the a11y-gesture queue/cancellation limits** and — crucially on Honor — **survives the OEM turning the AccessibilityService off after a kill** (a documented MagicOS behavior). Also enables `settings put global window_animation_scale 0` (kill animations for faster/more deterministic taps), `wm`, `pm`, `am` commands.

3. **Headless service restart after OEM kill — the big one.**
   Shell uid can run `am start-foreground-service -n com.sqcocbot.app/.CaptureService` (or `am startservice`) **even when the app is killed/backgrounded** — shell is exempt from the per-app background-FGS-start restriction. A **Shizuku-side watchdog** (a long-running UserService, or a shell loop) can `pidof com.sqcocbot.app`, detect death, and restart the service. **This only works headlessly if capture needs no consent → i.e. screencap.** Combined: *Shizuku + screencap + input = a bot that an OEM kill can no longer permanently stop.*
   - Open question (device-test): which FGS type to declare for the headless restart on Android 14+ (`mediaProjection` type is semantically right but its grant rules are the very thing we're avoiding; `dataSync` has a 6h/24h cap; `specialUse` needs justification). Candidate: keep `mediaProjection` type, never call `getMediaProjection`, capture via screencap — verify on-device that the promotion doesn't throw. Alternative: plain `am startservice` + `startForeground` promotion (background-start restriction applies to `startForegroundService` calls, not promotion of an already-started service — verify).

4. **Keep-alive / resilience semantics.**
   Shizuku itself does **not** keep *our* app alive — but its daemon survives OEM kills (separate shell process), so the *restart mechanism* survives even when our app doesn't. Our app re-binds via `addBinderReceivedListener` after being killed. Net effect: **the watchdog outlives the bot**, which is exactly what MagicOS punishes today.

5. **Reading `/proc`, `pm`, `settings`** — all available to shell uid (with the usual shell limitations, e.g. no other apps' `/data`). Useful for diagnostics (memory pressure, process state) and one-tap "optimize device" (animations off, etc.).

### B.3 Shizuku mapped to the Part-A failure paths

| Kill path | Shizuku remedy |
|-----------|----------------|
| #1 sticky-restart crash (no grant) | **Eliminated at the root**: screencap capture needs no projection → the service can be (re)started headlessly with any FGS type; no `getMediaProjection` → no grant → no SecurityException. (Still fix the null-intent guard regardless.) |
| #2 OEM app-launch kill | Watchdog restarts the service via `am start-foreground-service` after kill; `input` keeps tapping even if the a11y service is turned off. |
| #3 no crash handler | Unchanged by Shizuku (pure app-side fix), but fewer crashes to handle once #1/#8 are gone. |
| #4 notification action on dead service | Watchdog/health-check can re-capture instead of desyncing. |
| #5 WakeLock 4h expiry | Shell can hold its own wake (`settings put global stay_on_while_plugged_in 3` while charging, or a shell-side `wake lock` via `power` service) — optional. |
| #8 consent lost mid-run | **Eliminated**: screencap has no consent to lose. |

### B.4 Integration pattern (progressive enhancement — recommended)

**Principle: the app must work 100% without Shizuku (a11y + MediaProjection today). Shizuku is an optional "Reliability mode" that removes the consent wall and adds restart resilience.**

- **S0 — Detection & permission (low risk):**
  `Shizuku.pingBinder()` + `Shizuku.checkVersionCode() >= 11` (pre-v11 unsupported) + runtime-permission-style request in Settings ("Enable Shizuku mode"). Gate everything behind `Shizuku.isReady()`. Deps: `dev.rikka.shizuku:api:13.1.5` + `provider:13.1.5`, ShizukuProvider in Manifest.
- **S1 — Capture fallback (high value, medium risk):**
  When `onFrameMissing` fires **or** Shizuku mode is ON → capture via a **UserService** running `screencap` raw → Bitmap. Fallback chain: MediaProjection → Shizuku screencap → pause+prompt. This single change defuses kill paths #1 and #8 and the BootReceiver re-grant dance.
- **S2 — Input fallback (high value, low risk):**
  When `BotAccessibilityService.get() == null` (service killed/disabled) **or** Shizuku mode ON → dispatch taps/swipes via `input` (UserService). Keeps the bot tapping through Honor's "a11y off after kill" behavior.
- **S3 — Restart watchdog (highest value, highest complexity):**
  A shell-side watcher (long-running UserService or script) monitors `pidof`; on death runs `am start-foreground-service` with a new `EXTRA_HEADLESS` action → CaptureService starts in screencap mode, no consent. **Requires S1 first.** Device-test the FGS-type/promotion question (B.2 #3).
- **S4 — Boot integration:**
  BootReceiver notification (today) + Shizuku v13.6.0 trusted-Wi-Fi auto-start → near-headless recovery after reboot.

### B.5 Alternatives considered

| Option | Verdict |
|--------|---------|
| **Root** | Rejected (user device, no root; also Sui/Magisk needs unlocked bootloader). |
| **Self-managed ADB wireless pairing** | Shizuku *is* this, done properly (app_process daemon + Binder). Reimplementing = weeks of work for the same result. |
| **AccessibilityService-only (today)** | Fragile: Honor kills the a11y service on force-stop; no capture resilience; consent wall on A14+. This is the status quo the user wants to escape. |
| **Porter** (alternative privileged backend, same niche as Shizuku) | Viable but less established; Shizuku has the ecosystem (awesome-shizuku, vdisplay-android precedent). Mention as a fallback backend. |
| **Device Owner / MDM** | Overkill, wipes-required, not for consumer phones. |

### B.6 Cost / risk / UX requirements

- **One-time setup (no PC needed):** install Shizuku app (GitHub APK preferred — Play's 13.5.4 is stale/broken on newer Android) → Developer options → **Wireless debugging** → pair once (Android 11+; Honor 200 Pro is A14/15 ✓). Pairing persists across reboots.
- **After every reboot:** the Shizuku session ends → user opens Shizuku and taps **Start** (or enables trusted-Wi-Fi auto-start on v13.6.0). Document this honestly; it's the one recurring manual step.
- **Play Store policy:** fine — Shizuku-dependent apps are common and accepted (progressive enhancement, no Play Services dependency).
- **ToS:** unchanged — `input` injection is still automation; jitter/hardening story is identical.
- **Latency:** screencap round-trip ~0.2-0.4 s/frame vs MediaProjection real-time — acceptable for the scan-based loop; note it in UI.
- **Risk:** UserService is not a normal app process (no Context services) — the capture/input code must be written against shell-uid realities (cs.android.com / AndroidXref per the README). Hidden-API usage in a UserService is unrestricted, but `registerReceiver`/`getContentResolver` won't work there.

---

## HANDOFF

**To PLANNEREA:** sequence as (1) **A.2 null-intent guard fix** (tiny, kills the #1 crash, ship first), (2) **A.1 #2 Honor App-Launch guidance** in Onboarding/Settings (intent + copy, no Shizuku needed), (3) **S0+S1 Shizuku detection + screencap capture fallback**, (4) **S2 input fallback**, (5) **S3 watchdog** (needs device testing of the FGS-type question). S3 is the only item that needs an on-device experiment before committing.

**To CODEREA:** the null-intent fix is ~10 lines in `CaptureService.onStartCommand` (move the `data == null` check above `startForegroundCompat()`, post a re-grant notification instead of promoting an FGS). Shizuku deps: `dev.rikka.shizuku:api:13.1.5` + `provider:13.1.5`, ShizukuProvider manifest entry, `rikka.shizuku.*` package.

**To CHECKEREA:** verify (a) the null-intent guard no longer calls `startForeground` with `mediaProjection` type when `data == null`; (b) Shizuku gate is truly optional (app runs with Shizuku absent); (c) WakeLock still paired after any capture-path refactor; (d) on-device: sticky-restart no longer crashes, screencap fallback produces frames, `input` taps land when a11y is off.

**Open questions (device-test, Honor 200 Pro):**
1. Exact exception on sticky re-creation today (logcat: `SecurityException` vs `ForegroundServiceStartNotAllowedException`) — confirms path #1.
2. FGS type/promotion for headless `am start-foreground-service` restart on Android 14+ (B.2 #3).
3. `screencap` raw round-trip latency at the device's native resolution (1080p vs 1.5K) — decide PNG vs raw.
4. Whether MagicOS kills the Shizuku daemon itself (expected: no — it's a shell process, not an app).

---
*REA · 4REA's · read-only on source; this doc + memory only. No secrets stored.*