package com.sqcocbot.app

import java.io.File

/**
 * G3 Shizuku S1 (BLUEPRINT_V031 §3): screencap capture source —
 * mirror of core/screencap.py (pure decisions one-for-one).
 *
 * How it works: the Shizuku UserService (ShizukuScreencapService,
 * shell uid 2000) runs `screencap` and writes the payload to
 * /data/local/tmp; this side reads the file and validates it before
 * the Bitmap decode (raw RGBA must be exactly w*h*4 bytes — a
 * rotation/stride mismatch degrades to one PNG attempt, then the
 * caller's fallback chain). The api 13.x artifact removed
 * Shizuku.newProcess, so the shell runs inside the UserService.
 *
 * Latency budget (REA §B.2): ~0.2-0.4 s/frame round-trip — fine for
 * the 0.5-1 s scan loop, not 60 fps. The screencap loop polls every
 * [SCREENCAP_INTERVAL_MS_G3] and the [FrameLatency] tracker keeps a
 * rolling window against the budget.
 *
 * Screen-off guard: screencap grabs the Keyguard when the screen is
 * off, so the loop only captures while the screen is on (the existing
 * ACTION_SCREEN_ON/OFF receiver in CaptureService feeds the flag).
 */

// Capture-method pref values (prefs.captureMethod; G5 settings UI).
const val CAP_AUTO_G3 = "auto"
const val CAP_SCREENCAP_G3 = "screencap"
const val CAP_PROJECTION_G3 = "projection"

// Latency budget per frame (ms) and poll interval.
const val LATENCY_BUDGET_MIN_MS_G3 = 200L
const val LATENCY_BUDGET_MAX_MS_G3 = 400L
const val SCREENCAP_INTERVAL_MS_G3 = 300L

// Mid-run failure threshold before the fallback chain kicks in.
const val SCREENCAP_FAIL_THRESHOLD_G3 = 3

// Raw payload format constants.
const val RAW_BYTES_PER_PX_G3 = 4
const val FMT_RAW_G3 = "raw"
const val FMT_PNG_G3 = "png"

// screencapFailureDecision results.
const val SC_KEEP_G3 = "keep"
const val SC_SWITCH_G3 = "switch_projection"
const val SC_PAUSE_G3 = "pause"

/** Resolution of prefs.captureMethod into the sources to use. */
data class CaptureDecision(
    val useScreencap: Boolean,
    val useProjection: Boolean,
    val pause: Boolean,     // no usable source -> pause + prompt
    val reason: String,     // statusText copy ("" = keep)
)

/** Honest pref parse: unknown/empty -> auto (never crash on a
 *  hand-edited settings file). */
fun captureMethodPref(raw: String?): String = when (raw) {
    CAP_AUTO_G3, CAP_SCREENCAP_G3, CAP_PROJECTION_G3 -> raw
    else -> CAP_AUTO_G3
}

/**
 * Chain (G3 task spec): screencap when Shizuku is ready ->
 * MediaProjection when a grant exists -> none (pause + prompt).
 * An explicit pref sets the PRIORITY order; the other source still
 * works as fallback so the bot never pauses while a source exists.
 * (BLUEPRINT §3 listed projection-first for auto; the G3 task order
 * wins — screencap needs no consent and survives OEM kills.)
 */
fun captureDecision(
    pref: String?,
    shizukuReady: Boolean,
    projectionOk: Boolean,
): CaptureDecision {
    val order = when (captureMethodPref(pref)) {
        CAP_PROJECTION_G3 -> listOf(CAP_PROJECTION_G3, CAP_SCREENCAP_G3)
        else -> listOf(CAP_SCREENCAP_G3, CAP_PROJECTION_G3) // auto + screencap
    }
    for (name in order) {
        val available = if (name == CAP_SCREENCAP_G3) shizukuReady else projectionOk
        if (available) {
            return if (name == CAP_SCREENCAP_G3) {
                CaptureDecision(true, false, false, "")
            } else {
                CaptureDecision(false, true, false, "")
            }
        }
    }
    return CaptureDecision(false, false, true, "Needs you: no capture source")
}

/** Mid-run screencap health: keep below the threshold; at it switch
 *  to projection when a grant exists, else pause + prompt. */
fun screencapFailureDecision(
    consecutiveFailures: Int,
    threshold: Int,
    projectionAvailable: Boolean,
): String = when {
    consecutiveFailures < threshold -> SC_KEEP_G3
    projectionAvailable -> SC_SWITCH_G3
    else -> SC_PAUSE_G3
}

/** Raw-vs-PNG format adaptation: two raw failures (stride/size
 *  mismatch, e.g. rotation) -> stay on PNG for the rest of the run. */
fun screencapFormatDecision(rawFailures: Int): String =
    if (rawFailures >= 2) FMT_PNG_G3 else FMT_RAW_G3

/** Screen-off guard: screencap captures the Keyguard when off. */
fun screenCaptureAllowed(screenOn: Boolean): Boolean = screenOn

/** Validate one screencap payload before Bitmap decode
 *  (mirror of decode_plan): "ok" / "bad" / "empty". */
fun decodePlan(fmt: String, byteCount: Int, width: Int, height: Int): String {
    if (byteCount <= 0) return "empty"
    if (fmt == FMT_RAW_G3) {
        val expected = width * height * RAW_BYTES_PER_PX_G3
        return if (byteCount == expected) "ok" else "bad"
    }
    // PNG: 8-byte magic; smallest real screencap PNG >> 100 bytes.
    return if (byteCount >= 8) "ok" else "bad"
}

/** Shell command run inside the Shizuku UserService (shell uid). */
fun screencapCommand(fmt: String): List<String> =
    if (fmt == FMT_PNG_G3) listOf("screencap", "-p") else listOf("screencap")

/** Rolling latency window (mirror of LatencyTracker). No samples ->
 *  withinBudget false (unknown, honest). */
class FrameLatency(
    private val budgetMinMs: Long = LATENCY_BUDGET_MIN_MS_G3,
    private val budgetMaxMs: Long = LATENCY_BUDGET_MAX_MS_G3,
    private val window: Int = 20,
) {
    private val samples = ArrayDeque<Long>()

    fun record(latencyMs: Long) {
        samples.addLast(latencyMs)
        while (samples.size > window) samples.removeFirst()
    }

    val lastMs: Long get() = samples.lastOrNull() ?: 0L

    val avgMs: Long
        get() = if (samples.isEmpty()) 0L else samples.sum() / samples.size

    val withinBudget: Boolean
        get() = samples.isNotEmpty() &&
            avgMs in budgetMinMs..budgetMaxMs
}

/** One decoded screencap payload (bytes kept; the caller decodes into
 *  the FramePool bitmap — raw goes through copyPixelsFromBuffer, PNG
 *  through BitmapFactory). */
data class ScreencapFrame(
    val bytes: ByteArray,
    val format: String, // FMT_RAW_G3 / FMT_PNG_G3
    val latencyMs: Long,
)

/**
 * The screencap round-trip: binder call (UserService writes the file)
 * -> read file -> validate. Returns null on ANY failure (the capture
 * loop counts it); never throws. [clock] is injectable for the latency
 * measurement scaffolding (fake delay injection in tests).
 */
class ShellScreencap(
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** One capture attempt in [fmt]; null when unusable. */
    fun capture(service: IShellScreencap, width: Int, height: Int, fmt: String): ScreencapFrame? {
        val t0 = clock()
        val path = try {
            service.capture(if (fmt == FMT_PNG_G3) 1 else 0, width, height)
        } catch (t: Throwable) {
            ""
        }
        if (path.isEmpty()) return null
        val bytes = try {
            File(path).readBytes()
        } catch (t: Throwable) {
            return null
        }
        if (decodePlan(fmt, bytes.size, width, height) != "ok") return null
        return ScreencapFrame(bytes, fmt, clock() - t0)
    }
}