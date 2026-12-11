package com.sqcocbot.app

/**
 * G1 crash fixes: pure decision logic (mirror of core/crash.py).
 *
 * Split so the Android-free parts are unit-testable and the service
 * wiring stays thin: [decideOnStart] drives CaptureService.onStartCommand
 * (#1 null-intent guard + #4 action-alive), [decideCrash] drives
 * BotApp's uncaught-exception handler (#3), [wakeRefreshDecision] drives
 * the loop-thread wake ticker (#5), and [bootDecision] drives
 * BootReceiver (#7). Constants mirror core/crash.py one-for-one.
 */

const val WAKELOCK_TIMEOUT_MS_G1: Long = 4L * 60 * 60 * 1000 // 4h max (F4 §8)
const val WAKE_REFRESH_MARGIN_MS_G1: Long = 10 * 60 * 1000  // refresh 10min early
const val STALE_BOOT_MS_G1: Long = 60 * 60 * 1000           // flag stale after 1h

const val REGRAIN_TITLE_G1 = "Screen capture needed"
const val REGRAIN_TEXT_G1 =
    "SQCOCBot lost screen capture — tap to re-grant screen capture and resume"
const val CRASH_TITLE_G1 = "SQCOCBot crashed"

/** Result of the onStartCommand decision (#1 null-intent guard). */
data class StartDecision(
    val promoteFgs: Boolean,   // call startForeground (mediaProjection type)
    val needsConsent: Boolean, // true: no valid projection data present
    val startResultSticky: Boolean, // START_STICKY vs START_NOT_STICKY
    val stopSelf: Boolean,     // stopSelf() right now
    val regrantNotif: Boolean, // post "re-grant capture" notification
    val hasAction: Boolean,    // known tray action delivered
)

/**
 * Pure decision for CaptureService.onStartCommand.
 *
 * Order proof (#1 HIGH): a sticky re-creation with a null Intent (no
 * data, no action) returns needsConsent + START_NOT_STICKY + stopSelf
 * + regrantNotif, with promoteFgs false — startForeground with
 * TYPE_MEDIA_PROJECTION is NEVER called without a projection grant.
 *
 * #4 action sync: a tray action on a dead service (no loop) behaves
 * exactly like the sticky path (re-grant prompt, no zombie).
 *
 * G4 gate fix (#1 BLOCKER): the HEADLESS restart intent carries NO
 * projection extras, so the old signature answered needsConsent=true
 * and regrantAndStop() fired BEFORE the headless branch — startHeadless()
 * was unreachable. `headless=true` (the caller detected the headless
 * intent) now skips the consent guard: no consent needed, no FGS
 * promotion from THIS decision (the headless branch promotes
 * specialUse itself; the mediaProjection-with-grant rule of G1 #1 is
 * untouched — the promotion TYPE decision stays inside each branch).
 */
fun decideOnStart(
    action: String?,
    dataOk: Boolean,
    resultCodeOk: Boolean,
    alive: Boolean,
    headless: Boolean = false,
): StartDecision {
    if (headless && action == null) {
        // Headless restart (watchdog `am start-...-service --es action
        // HEADLESS`): zero consent needed; the headless branch decides
        // Shizuku-readiness and promotes specialUse (never here).
        return StartDecision(false, false, true, false, false, false)
    }
    return when (action) {
        ACTION_STOP_G1 ->
            // Request-only contract: BotUiState.stop() + loop-thread stopSelf.
            StartDecision(false, false, true, false, false, true)
        ACTION_PAUSE_G1, ACTION_RESUME_G1, ACTION_END_BATTLE_G1 ->
            if (alive) {
                StartDecision(false, false, true, false, false, true)
            } else {
                // Tray action on a dead service: never promote an FGS that
                // can never capture; prompt to re-grant instead (#4).
                StartDecision(false, true, false, true, true, true)
            }
        else ->
            // No tray action -> this is a (re)start with projection extras.
            if (!dataOk || !resultCodeOk) {
                // Sticky restart / null Intent: NO FGS promotion (never
                // TYPE_MEDIA_PROJECTION without a grant), prompt to re-grant.
                StartDecision(false, true, false, true, true, false)
            } else {
                StartDecision(true, false, true, false, false, false)
            }
    }
}

const val ACTION_STOP_G1 = "stop"
const val ACTION_PAUSE_G1 = "pause"
const val ACTION_RESUME_G1 = "resume"
const val ACTION_END_BATTLE_G1 = "end_battle"

/** Result of the uncaught-exception policy (#3, BotApp handler). */
data class CrashDecision(
    val logAndNotify: Boolean, // append crash.log + post notification
    val relaunchOnTap: Boolean, // notification taps MainActivity
    val autoRestart: Boolean,  // always false — documented honest policy
    val shellSideRestart: Boolean, // true: G4 watchdog may headless-restart
)

/**
 * Crash-handler policy decision.
 *
 * Always: log the crash + post the tap-to-relaunch notification, then
 * return so the process dies naturally (the framework may still show
 * its dialog — honest limit). The handler itself NEVER auto-restarts
 * (documented policy, not a gap): with a Shizuku watchdog active the
 * flag is echoed as [CrashDecision.shellSideRestart] — the G4 app-side
 * watchdog ticker (CaptureService) is what performs the headless
 * restart while the service lives; a full process kill without the
 * watchdog restarts only on user tap or next boot.
 */
fun decideCrash(shizukuWatchdog: Boolean): CrashDecision = CrashDecision(
    logAndNotify = true,
    relaunchOnTap = true,
    autoRestart = false,
    shellSideRestart = shizukuWatchdog,
)

/** Result of the wake-lock keep-alive tick (#5). */
data class WakeDecision(
    val reAcquired: Boolean,
    val refreshedAtMs: Long, // 0 keeps the previous value
)

/**
 * Re-acquire while the loop runs, before the 4h timeout expires.
 *
 * Rules (Honor 200 Pro: the 4h silent expiry used to stall the loop):
 *   - wakeLock pref off / unavailable lock -> no-op.
 *   - not held (released / never acquired) -> no-op.
 *   - first tick counts as the refresh anchor (lastRefreshMs=0).
 *   - re-acquire only when the loop is eligible to refresh and
 *     now - lastRefresh >= TIMEOUT - MARGIN (screen-on re-acquire goes
 *     through the same gate: a fresh lock is left alone).
 */
fun wakeRefreshDecision(
    held: Boolean,
    eligible: Boolean,
    nowMs: Long,
    lastRefreshMs: Long,
    enabled: Boolean,
): WakeDecision {
    if (!enabled || !held) return WakeDecision(false, lastRefreshMs)
    if (lastRefreshMs == 0L) return WakeDecision(true, nowMs)
    if (eligible && nowMs - lastRefreshMs >= WAKELOCK_TIMEOUT_MS_G1 - WAKE_REFRESH_MARGIN_MS_G1) {
        return WakeDecision(true, nowMs)
    }
    return WakeDecision(false, lastRefreshMs)
}

/** Result of the boot-receiver staleness check (#7). */
data class BootDecision(
    val reArm: Boolean,       // post the re-arm notification
    val stale: Boolean,       // flag expired / version changed
    val versionChanged: Boolean,
    val clearFlag: Boolean,   // recordRunning(false) — no phantom
)

/**
 * wasRunning flag freshness (#7).
 *
 * - flag off, or wdBoot off -> nothing to do.
 * - flag fresh (<1h, same version) -> re-arm (notify-only, honest:
 *   MediaProjection consent never survives a reboot).
 * - stale or app-version-changed -> clear the flag; re-arm is
 *   notify-only as before, but a >1h-old or cross-version "was
 *   running" is a phantom, not a promise — no auto-start ever.
 */
fun bootDecision(
    flagOn: Boolean,
    ageMs: Long?,
    versionChanged: Boolean,
    wdBoot: Boolean,
): BootDecision {
    if (!flagOn || !wdBoot) return BootDecision(false, false, versionChanged, false)
    val stale = versionChanged || ageMs == null || ageMs > STALE_BOOT_MS_G1
    return if (stale) {
        BootDecision(true, true, versionChanged, true)
    } else {
        BootDecision(true, false, versionChanged, false)
    }
}

// ------------------------------- H1a/H1b/H1c/H3 (BLUEPRINT_V032 §2-§4)

/** H1a: notification-permission decision constants (mirror
 *  core/device.py notif_permission_decision; the live system check
 *  lives in Hardening.notificationsEnabled). */
const val NOTIF_ASK_G1H = "ask"
const val NOTIF_GRANTED_G1H = "granted"
const val NOTIF_OFF_G1H = "off"

/** H1a: pure decision — request now / nothing (granted) / nothing
 *  (pre-A13 or already asked-and-denied: never nag). */
fun notifPermissionDecision(apiLevel: Int, granted: Boolean, askedBefore: Boolean): String {
    if (apiLevel < 33) return NOTIF_GRANTED_G1H
    if (granted) return NOTIF_GRANTED_G1H
    if (askedBefore) return NOTIF_OFF_G1H
    return NOTIF_ASK_G1H
}

/** H1b: regrantAndStop promotion modes (mirror core/crash.py
 *  regrant_fgs_outcome_decision). */
const val REGRANT_FGS_PROMOTED_G1 = "promoted"
const val REGRANT_FGS_REFUSED_G1 = "refused"
const val REGRANT_FGS_NOT_NEEDED_G1 = "not_needed"

/** H1b: what regrantAndStop does after the specialUse promotion
 *  attempt — promoted (stopSelf is now timeout-safe) / refused
 *  (degraded: log+notify+stopSelf, the old behavior) / not_needed. */
fun regrantFgsOutcomeDecision(promotionOk: Boolean, fgsRequired: Boolean): String {
    if (!fgsRequired) return REGRANT_FGS_NOT_NEEDED_G1
    return if (promotionOk) REGRANT_FGS_PROMOTED_G1 else REGRANT_FGS_REFUSED_G1
}

/** H1c: process-exit policy for the uncaught handler (mirror
 *  core/crash.py uncaught_exit_action). killProcess = silent death
 *  (SO 46070393-verified: NO framework dialog); chain = the v0.3.1
 *  KillApplicationHandler path that provokes "keeps stopping". */
const val UNCAUGHT_KILL_G1 = "killProcess"
const val UNCAUGHT_CHAIN_G1 = "chain"

fun uncaughtExitAction(silentDialog: Boolean = true): String =
    if (silentDialog) UNCAUGHT_KILL_G1 else UNCAUGHT_CHAIN_G1

/** H1c: crash-burst guard constants — in a crash LOOP (process dies
 *  and a sticky re-creation crashes again) the crash.log lines pile
 *  up; after CRASH_BURST_MAX crashes inside CRASH_BURST_WINDOW_S the
 *  notification is skipped (the reports keep being written; the user
 *  is not spammed on every loop iteration). */
const val CRASH_BURST_WINDOW_S_G1 = 60.0
const val CRASH_BURST_MAX_G1 = 3

/** H1c: notify or stay quiet — pure count decision (the counter comes
 *  from crash.log lines inside the window, so it survives process
 *  deaths: an in-memory counter would reset with the process). */
fun crashBurstNotify(recentCrashes: Int, maxBurst: Int = CRASH_BURST_MAX_G1): Boolean =
    recentCrashes < maxBurst

/** H3: crash-report export constants (mirror core/crash.py). */
const val CRASH_REPORTS_DIR_G1 = "crash-reports"
const val CRASH_REPORT_MAX_REPORTS_G1 = 20
const val CRASH_REPORT_ACTIVITY_TAIL_G1 = 50
const val CRASH_REPORT_LOG_TAIL_G1 = 50

/** H3: snapshot file name (timestamp-sorted, shareable). */
fun crashReportFileNameG1(tsMs: Long): String = "crash-$tsMs.txt"

/** H3: one-line device-info block (states only — no secrets, no user
 *  data beyond the log lines already stored locally). */
fun crashReportDeviceLineG1(
    model: String, androidVer: String, osVer: String, appVer: String,
    notifEnabled: Boolean, a11yEnabled: Boolean, shizukuState: String,
): String = "device=$model android=$androidVer magicos=$osVer app=$appVer " +
    "notif=${if (notifEnabled) "on" else "off"} " +
    "a11y=${if (a11yEnabled) "on" else "off"} shizuku=$shizukuState"

/** H3: full report text (the shareable evidence file body). */
fun crashReportTextG1(
    deviceLine: String, exceptionBlock: String,
    crashTail: List<String>, activityTail: List<String>,
): String = buildString {
    appendLine("SQCOCBot crash report")
    appendLine(deviceLine)
    append("")
    appendLine("--- exception ---")
    appendLine(exceptionBlock)
    append("")
    appendLine("--- crash.log (last $CRASH_REPORT_LOG_TAIL_G1) ---")
    crashTail.forEach { appendLine(it) }
    append("")
    appendLine("--- activity.log (last $CRASH_REPORT_ACTIVITY_TAIL_G1) ---")
    activityTail.forEach { appendLine(it) }
}

/** H3: newest report name among crash-*.txt (max timestamp), null
 *  when the directory holds none. */
fun crashReportLatestNameG1(names: List<String>): String? {
    var bestTs = Long.MIN_VALUE
    var best: String? = null
    for (n in names) {
        if (!n.startsWith("crash-") || !n.endsWith(".txt")) continue
        val ts = n.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: continue
        if (ts > bestTs) {
            bestTs = ts
            best = n
        }
    }
    return best
}