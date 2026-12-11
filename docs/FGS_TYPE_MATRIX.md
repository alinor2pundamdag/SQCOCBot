# FGS_TYPE_MATRIX.md — device-experiment commands (run when adb/Shizuku available)

> H4 (BLUEPRINT_V032 §4): the FGS-type device matrix from
> ARCHITECTURE.md (G4 section, "run before S3 ships enabled"),
> extracted here as a standalone checklist. Status: **NEVER RUN on
> the Honor 200 Pro** (git log + docs silent — G6 shipped without it).
> The user has no adb/logcat access (non-technical), so these commands
> run later via wireless-debugging (phone-to-self adb) or a PC.
> Mark each row RUN/FAILED/PASS with date + device once executed.

## 0. Prerequisites

- Developer options → **Wireless debugging** ON (phone), then
  `adb pair <phone-ip>:<pair-port>` from the PC/Termux, or
  `adb connect` after pairing.
- Shizuku NOT required for the probes below (plain `am` from adb
  shell works; the shell uid is exempt from background-FGS-start).

## 1. Which FGS type starts headlessly on A14+?

Expected: `specialUse` wins (manifest-declared, no grant needed, no
time cap). `mediaProjection` without a grant should fail (Security-
Exception or silent demotion — the very thing we avoid). `dataSync`
has the 6h/24h cap (measure survival). Plain `am start-service` +
self-promote is the H1b primary (no fgsRequired deadline at all).

| # | Command | Expected | Result | Date |
|---|---------|----------|--------|------|
| 1 | `adb shell am start-foreground-service -n com.sqcocbot.app/.CaptureService --es action HEADLESS --ez headless true` | FGS starts, survives | ☐ | |
| 2 | `adb shell am start-service -n com.sqcocbot.app/.CaptureService --es action HEADLESS --ez headless true` | plain start + self-promote specialUse | ☐ | |
| 3 | `adb logcat -d \| grep -iE "ForegroundServiceStartNotAllowed\|SecurityException\|sqcocbot"` | exact exception per type | ☐ | |
| 4 | `adb shell dumpsys activity services com.sqcocbot.app \| grep -iE "isForeground\|fgsType"` | which type the service survives as | ☐ | |

Record: which type the service survives as foreground, and the exact
exception (if any) per type.

## 2. SELinux read of the shell-written screencap file (S1 data path)

Can `untrusted_app` read `/data/local/tmp/sqcocbot_screencap.*`?
(0 = readable; the capture fallback chain covers a blocked read.)

| # | Command | Expected | Result | Date |
|---|---------|----------|--------|------|
| 1 | `adb shell run-as com.sqcocbot.app ls -la /data/local/tmp/ \| grep sqcocbot` | file listed | ☐ | |
| 2 | `adb shell run-as com.sqcocbot.app cat /data/local/tmp/sqcocbot_screencap.raw > /dev/null; echo $?` | 0 = readable | ☐ | |

## 3. Sticky-restart / kill probes (H5 checklist, §6 of the blueprint)

| # | Probe | Expected | Result | Date |
|---|-------|----------|--------|------|
| 1 | Dev-options → **Force stop** SQCOCBot → watch `filesDir/crash.log` | no FGS-timeout line (v0.3.2 promotes before stopSelf) | ☐ | |
| 2 | Kill via `adb shell am force-stop com.sqcocbot.app` while bot runs → sticky re-creation | no `ForegroundServiceDidNotStartInTimeException` in crash.log | ☐ | |
| 3 | Recents swipe-away (MagicOS kill) → does the shell-side watchdog restart it? (needs Shizuku ON) | service headless-restarted within ~10 s | ☐ | |
| 4 | After user Stop (kill-switch): wait 60 s → does anything resurrect the bot? | NO (persisted disarm flag honored) | ☐ | |
| 5 | Crash at open → notification → tap → Crash report screen → Share → report arrives | one-tap export works end-to-end | ☐ | |

## 4. specialUse promotion refusal (worst case)

If MagicOS refuses the specialUse promotion (matrix never run — the
G6 honest limit): regrantAndStop/startHeadless degrade gracefully
(log + notify + stopSelf — worst case is the old v0.3.1 timeout
behavior, never a new crash class). If probe 1 above shows the
refusal, the fix is the `am start-service` family (H1b primary,
already the default) — record it here and move on.