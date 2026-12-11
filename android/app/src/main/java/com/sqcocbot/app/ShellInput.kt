package com.sqcocbot.app

import kotlin.random.Random

/**
 * G4 Shizuku S2 (BLUEPRINT_V031 §3): shell-input decisions —
 * mirror of core/shell_input.py (pure decisions one-for-one).
 *
 * The key win: `input tap/swipe` runs through the Shizuku
 * UserService with the shell uid's INJECT_EVENTS permission, so
 * taps keep landing even when MagicOS turned the Accessibility-
 * Service off after a kill (REA §B.2 #2). The app stays 100%
 * functional WITHOUT Shizuku: every input method falls back to
 * the accessibility service (the G1-G3 behavior, untouched).
 *
 * Jitter/delay risk-reduction (F4/F5) applies here too: offsets
 * are computed with the SAME Hardening logic and handed to `input`
 * as plain pixel coordinates — the shell sees no randomness of its
 * own, the fingerprint story is identical to a11y injection.
 *
 * Animations: while shell input is active the three animation
 * scales are set to 0 and the PREVIOUS values are restored when
 * input mode ends (service disable/stop) — never clobber a user's
 * non-zero scales with a hard 1.0.
 */

// Input-method pref values (prefs.inputMethod; G5 settings UI).
const val IN_AUTO_G4 = "auto"
const val IN_INPUT_G4 = "input"
const val IN_ACCESSIBILITY_G4 = "accessibility"

// (G4 gate fix #6: TAP_DURATION_MS_G4 removed — dead code. `input tap`
// takes NO duration argument, so the a11y 60 ms tap constant had no
// call site; the swipe duration comes from the JitterDevice range.)

// Animation scale keys (settings put global <key> 0 while active).
val ANIM_KEYS_G4 = listOf(
    "window_animation_scale",
    "transition_animation_scale",
    "animator_animation_scale",
)

/** Resolution of prefs.inputMethod into the input path to use. */
data class InputDecision(
    val useShell: Boolean,
    val useA11y: Boolean,
    val reason: String, // "" = keep
)

/** Honest pref parse: unknown/empty -> auto (never crash on a
 *  hand-edited settings file). */
fun inputMethodPref(raw: String?): String = when (raw) {
    IN_AUTO_G4, IN_INPUT_G4, IN_ACCESSIBILITY_G4 -> raw
    else -> IN_AUTO_G4
}

/**
 * auto: shell input when Shizuku is ready, else accessibility
 * (progressive enhancement — a11y is the zero-dependency floor).
 * input: shell FIRST (the whole point: taps survive the OEM a11y-off
 * kill); when Shizuku is not ready mid-run, fall back to
 * accessibility instead of dropping taps.
 * accessibility: a11y only (never shell).
 */
fun inputDecision(
    pref: String?,
    shizukuReady: Boolean,
    a11yOn: Boolean,
): InputDecision = when (inputMethodPref(pref)) {
    IN_ACCESSIBILITY_G4 -> InputDecision(false, true, "")
    IN_INPUT_G4 -> if (shizukuReady) {
        InputDecision(true, false, "")
    } else {
        InputDecision(false, a11yOn, "")
    }
    else -> if (shizukuReady) {
        InputDecision(true, false, "")
    } else {
        InputDecision(false, true, "")
    }
}

/** Screen-off guard: injected taps while the screen is off land on
 *  the Keyguard — skip while off (same rule as the S1 guard). */
fun screenInputAllowed(screenOn: Boolean): Boolean = screenOn

/** Clamp a coordinate into the display (negative -> 0; shell
 *  `input` rejects negative coordinates). */
fun clampPx(v: Int, w: Int, h: Int): Pair<Int, Int> =
    v.coerceIn(0, (w - 1).coerceAtLeast(0)) to
    v.coerceIn(0, (h - 1).coerceAtLeast(0))

/** `input tap X Y` (INJECT_EVENTS via shell uid). */
fun tapCommand(x: Int, y: Int): List<String> =
    listOf("input", "tap", x.toString(), y.toString())

/** `input swipe x1 y1 x2 y2 duration` (duration >= 0). */
fun swipeCommand(
    x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long,
): List<String> = listOf(
    "input", "swipe",
    x1.toString(), y1.toString(),
    x2.toString(), y2.toString(),
    durationMs.coerceAtLeast(0L).toString(),
)

/** `settings put global <key> 0` for all three animation scales. */
fun animationsOffCommands(): List<List<String>> =
    ANIM_KEYS_G4.map { listOf("settings", "put", "global", it, "0") }

/** `settings get global <key>` per scale — values captured BEFORE
 *  the first disable, so restore returns the user's own values. */
fun animationsGetCommands(): List<List<String>> =
    ANIM_KEYS_G4.map { listOf("settings", "get", "global", it) }

/** Restore the saved scales. An unparseable/missing saved value
 *  falls back to 1.0 (the platform default). */
fun animationsRestoreCommands(saved: List<String>): List<List<String>> =
    ANIM_KEYS_G4.mapIndexed { i, key ->
        val v = saved.getOrNull(i)?.trim().orEmpty()
        listOf("settings", "put", "global", key, if (v.isEmpty()) "1" else v)
    }

/** Parse `settings get global` output into restorable values.
 *  'null' (unset), garbage, or a non-float -> 1.0 (platform
 *  default). A real numeric scale (e.g. 0.5) is preserved. */
fun parseSavedScales(lines: List<String>): List<String> {
    return ANIM_KEYS_G4.map { key ->
        val idx = ANIM_KEYS_G4.indexOf(key)
        val s = lines.getOrNull(idx)?.trim()?.lowercase().orEmpty()
        val numeric = s.toDoubleOrNull() != null
        if (s.isEmpty() || s == "null" || !numeric) "1" else s
    }
}

/**
 * Shell-side input device (mirror of ShellInput in core/shell_input.py).
 *
 * Wraps an executor (the UserService binder in the service; an
 * injectable lambda in tests) and applies the SAME F4/F5 jitter as
 * the a11y path: tap center offset ±jitterPx, swipe duration
 * randomized in [swipeMinMs, swipeMaxMs] when the caller passes
 * null, endpoints clamped to the display. Coordinates are clamped
 * before the command is built (negative coords are rejected).
 *
 * screenOn gate: taps/swipes are DROPPED (reason recorded) while
 * the screen is off — the guard the a11y path gets from the monitor.
 */
class ShellInput(
    private val exec: (List<String>) -> Boolean,
    private val width: Int,
    private val height: Int,
    private val jitterPx: Int = 6,
    private val swipeMinMs: Long = 120L,
    private val swipeMaxMs: Long = 380L,
    private val rng: Random = Random.Default,
    private val screenOn: () -> Boolean = { true },
) {
    var lastReason: String = ""
        private set

    private val w = width.coerceAtLeast(1)
    private val h = height.coerceAtLeast(1)

    fun tap(x: Int, y: Int): Boolean {
        if (!screenOn()) {
            lastReason = "Screen off — input paused"
            return false
        }
        val (dx, dy) = Hardening.jitterOffset(rng, jitterPx)
        val cx = clampPx(x + dx, w, h).first
        val cy = clampPx(y + dy, w, h).second
        lastReason = ""
        return exec(tapCommand(cx, cy))
    }

    fun swipe(
        x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long? = null,
    ): Boolean {
        if (!screenOn()) {
            lastReason = "Screen off — input paused"
            return false
        }
        val dur = durationMs ?: Hardening.swipeDurationMs(
            rng, swipeMinMs.toInt(), swipeMaxMs.toInt()
        ).toLong()
        val (ax, ay) = clampPx(x1, w, h)
        val (bx, by) = clampPx(x2, w, h)
        lastReason = ""
        return exec(swipeCommand(ax, ay, bx, by, dur))
    }
}