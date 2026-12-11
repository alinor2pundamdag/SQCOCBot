package com.sqcocbot.app

/**
 * G4 Shizuku S3 (BLUEPRINT_V031 §3): headless-restart watchdog —
 * mirror of core/watchdog_restart.py (pure decisions one-for-one).
 *
 * The shell side (Shizuku UserService, shell uid) survives OEM
 * app-kills, so it can restart the bot after MagicOS kills the app
 * process — the watchdog outlives the bot (REA §B.2 #3).
 *
 * Backoff: exponential 1→2→4→…→60 s cap; the attempt counter RESETS
 * after a healthy run (the service reports itself healthy once it
 * has been up for HEALTHY_AFTER_MS_MS), so transient kills do not
 * exhaust the retry budget. After MAX_RETRIES_G4 failed starts the
 * watchdog disarms and notifies (never an infinite restart loop —
 * the user is told, not silently pestered).
 *
 * Headless mode = no MediaProjection extras → the service runs S1
 * screencap + S2 shell input, zero consent. The FGS-type decision
 * for the headless promotion on A14+ is a device experiment
 * (ARCHITECTURE.md G4 section records the exact test commands).
 */

// Backoff ladder (ms): 1s, 2s, 4s, 8s, 16s, 32s, then the 60s cap.
const val BACKOFF_BASE_MS_G4 = 1000L
const val BACKOFF_CAP_MS_G4 = 60000L

// Max restart attempts before disarm+notify (bounded, never infinite).
const val MAX_RETRIES_G4 = 5

// Healthy-run threshold: the service counts as healthy (reset the
// attempt counter) after it has been up this long.
const val HEALTHY_AFTER_MS_G4 = 90_000L

// Shell-side poll interval for `pidof` (REA: ~10 s).
const val POLL_INTERVAL_MS_G4 = 10_000L

// Headless intent action (blueprint §3 S3).
const val ACTION_HEADLESS_G4 = "HEADLESS"

// Service component for the shell restart (am start-...-service -n).
const val BOT_SERVICE_COMPONENT_G4 = "com.sqcocbot.app/.CaptureService"

// State machine kinds (mirror of core/watchdog_restart.py).
const val WD_ARMED_G4 = "armed"
const val WD_TRIGGERED_G4 = "triggered"
const val WD_RESTARTING_G4 = "restarting"
const val WD_FAILED_G4 = "failed"
const val WD_DISARMED_G4 = "disarmed"

/** Exponential backoff for attempt n (0-based): base * 2^n capped. */
fun backoffMsG4(
    attempt: Int,
    baseMs: Long = BACKOFF_BASE_MS_G4,
    capMs: Long = BACKOFF_CAP_MS_G4,
): Long {
    val n = attempt.coerceAtLeast(0)
    val delay = baseMs * (1L shl minOf(n, 30))
    return minOf(delay, capMs)
}

/** The first [count] backoff delays (test helper + doc). */
fun backoffSequenceG4(
    count: Int,
    baseMs: Long = BACKOFF_BASE_MS_G4,
    capMs: Long = BACKOFF_CAP_MS_G4,
): List<Long> = (0 until count.coerceAtLeast(0)).map { backoffMsG4(it, baseMs, capMs) }

/** Watchdog state (armed/triggered/restarting/failed/disarmed). */
data class WdStateG4(
    var state: String = WD_DISARMED_G4,
    var attempt: Int = 0,
    var nextDelayMs: Long = 0L,
    var notified: Boolean = false,
)

/** One poll tick decision (mirror of WdTick). */
data class WdTickG4(
    val action: String, // wait | restart | notify_fail | disarm | none
    val delayMs: Long = 0L,
    val attempt: Int = 0,
    val reason: String = "",
)

/**
 * Pure watchdog poll decision (the loop sleeps [delayMs] between
 * polls, so every dead tick fires exactly one restart attempt).
 *
 * alive=true  -> reset (healthy run; next kill backs off from 1s).
 * alive=false -> one restart attempt per dead tick, backoff delay
 *                growing 1s→2s→4s…60s cap; after MAX_RETRIES_G4
 *                attempts -> failed (notify once + disarm).
 * armed=false -> nothing to do (disarmed).
 */
fun watchdogTickG4(alive: Boolean, armed: Boolean, state: WdStateG4): WdTickG4 {
    if (!armed) return WdTickG4("none", 0L, state.attempt, "")
    if (alive) {
        state.state = WD_ARMED_G4
        state.attempt = 0
        state.nextDelayMs = 0L
        state.notified = false
        return WdTickG4("wait", 0L, 0, "")
    }
    if (state.attempt >= MAX_RETRIES_G4) {
        state.state = WD_FAILED_G4
        if (!state.notified) {
            state.notified = true
            return WdTickG4(
                "notify_fail", 0L, state.attempt,
                "Needs you: watchdog gave up restarting"
            )
        }
        state.state = WD_DISARMED_G4
        return WdTickG4("disarm", 0L, state.attempt, "")
    }
    state.attempt += 1
    state.state = WD_RESTARTING_G4
    state.nextDelayMs = backoffMsG4(state.attempt - 1)
    return WdTickG4("restart", state.nextDelayMs, state.attempt, "")
}

/** True when the service has been up long enough to reset the
 *  backoff attempt counter. */
fun healthyResetDecisionG4(
    upMs: Long,
    thresholdMs: Long = HEALTHY_AFTER_MS_G4,
    attempt: Int = 0,
): Boolean = upMs >= thresholdMs && attempt > 0

/**
 * FGS type for the (re)start promotion (BLUEPRINT §6 device
 * experiment — ARCHITECTURE.md records the exact test commands).
 *
 * mediaProjection type ONLY when a consent grant is alive (the
 * legal start path). Headless restart has no grant: use
 * specialUse (no time cap). dataSync has the 6h/24h cap — worse.
 */
fun fgsTypeDecisionG4(consentGrantAlive: Boolean): String =
    if (consentGrantAlive) "mediaProjection" else "specialUse"

/** Shell command that recreates the service headlessly
 *  (blueprint §3 S3): `am start-foreground-service -n pkg/.Service
 *  --es action HEADLESS`. */
fun headlessIntentCommandG4(
    pkg: String = "com.sqcocbot.app",
    service: String = ".CaptureService",
): List<String> = listOf(
    "am", "start-foreground-service", "-n",
    "$pkg/$service", "--es", "action", ACTION_HEADLESS_G4,
)

/** Fallback when start-foreground-service is refused on the device
 *  (FGS-start restriction): plain `am start-service`. The service
 *  then promotes itself via startForeground. */
fun headlessFallbackCommandG4(
    pkg: String = "com.sqcocbot.app",
    service: String = ".CaptureService",
): List<String> = listOf(
    "am", "start-service", "-n",
    "$pkg/$service", "--es", "action", ACTION_HEADLESS_G4,
)

/**
 * G4 S3: app-side watchdog controller.
 *
 * Runs while CaptureService runs: every [POLL_INTERVAL_MS_G4] it asks
 * the shell side (the same UserService binder as screencap/input)
 * whether the app process is still alive. When the shell reports
 * death the SHUTDOWN side of the contract takes over — the shell
 * UserService itself loops `pidof` + `am start-foreground-service`
 * (see [ShellWatchdogRunner] below, which the service binds once at
 * start). This controller only tracks state + posts the bounded
 * failure notification (never an infinite restart loop).
 *
 * The controller is deliberately thin: the restart logic itself
 * lives shell-side (it must survive the app's death — that is the
 * whole point), so this class holds only the state machine mirror
 * and the notification path.
 */
class ShellWatchdog(
    private val onFailure: () -> Unit = {},
) {
    val state = WdStateG4()

    /** True while the watchdog can restart headlessly (G1 crash
     *  handler reads this — BotApp.shizukuWatchdogActive). */
    var active: Boolean = false
        private set

    /** One poll result from the shell side (alive = pidof found). */
    fun onPoll(alive: Boolean): WdTickG4 {
        val tick = watchdogTickG4(alive, active, state)
        if (tick.action == "notify_fail") {
            active = false // disarmed after notify
            onFailure()
        } else if (tick.action == "disarm") {
            active = false
        }
        return tick
    }

    /** Arm the watchdog (service start; paired with [disarm]). */
    fun arm() {
        active = true
        state.state = WD_ARMED_G4
        state.attempt = 0
        state.nextDelayMs = 0L
        state.notified = false
    }

    /** Disarm (service stop / user action; paired with [arm]). */
    fun disarm() {
        active = false
        state.state = WD_DISARMED_G4
    }
}