package com.sqcocbot.app

/**
 * G5 Shizuku S4 (BLUEPRINT_V031 §3): boot coordination — mirror of
 * core/boot_coord.py (pure decisions one-for-one).
 *
 * Flow: BootReceiver checks wdBoot + the G1 #7 fresh wasRunning
 * flag, then picks the notification copy from the Shizuku state
 * (master gate prefs.shizukuEnabled + a live probe):
 *  - gate OFF / stale flag -> the classic re-grant prompt (G1 flow);
 *  - gate ON + ready       -> headless-offer copy;
 *  - gate ON + off         -> guide copy (start Shizuku first).
 * For the two Shizuku paths the receiver sets the pending_boot_start
 * flag (timestamp + version, same freshness rules as G1 #7);
 * MainActivity consumes it on first launch (re-probing Shizuku — it
 * may have come up between boot and the tap): ready -> headless
 * offer dialog; off -> guide dialog; stale/absent -> cleared.
 *
 * Honesty rule: the receiver NEVER starts the service by itself —
 * notify-only. Capture starts on an explicit user action (the
 * dialog's Start button). No auto-capture without consent.
 */

// Freshness window for the pending-boot flag (same rule as G1 #7).
const val BOOT_FLAG_MAX_AGE_MS_G5 = 3_600_000L

// BootReceiver notification kinds (mirror of core/boot_coord.py).
const val BOOT_NONE_G5 = "none"
const val BOOT_REARM_G5 = "rearm_notify"
const val BOOT_HEADLESS_G5 = "headless_offer"
const val BOOT_GUIDE_G5 = "guide"

// MainActivity consumption kinds.
const val CONSUME_NONE_G5 = "none"
const val CONSUME_HEADLESS_G5 = "headless_offer"
const val CONSUME_GUIDE_G5 = "guide"

/**
 * Freshness of the pending_boot_start flag: "absent" | "fresh" |
 * "stale". Stale = no timestamp, older than maxAgeMs, or written by
 * a different app version (same rules as the G1 #7 wasRunning flag).
 */
fun bootFlagStateG5(
    pending: Boolean,
    atMs: Long?,
    ver: String?,
    nowMs: Long,
    curVer: String?,
    maxAgeMs: Long = BOOT_FLAG_MAX_AGE_MS_G5,
): String {
    if (!pending) return "absent"
    if (atMs == null || atMs <= 0L) return "stale"
    val age = nowMs - atMs
    val versionChanged = curVer != null && ver != null && ver != curVer
    if (age > maxAgeMs || age < 0L || versionChanged) return "stale"
    return "fresh"
}

/**
 * BootReceiver notification decision (mirror of boot_start_decision).
 * wdBoot off / not running / stale flag / Shizuku gate OFF -> the
 * classic re-arm prompt; gate ON + ready -> headless offer; gate ON
 * + off -> guide.
 */
fun bootStartDecisionG5(
    wdBoot: Boolean,
    wasRunning: Boolean,
    wasRunningFresh: Boolean,
    shizukuEnabled: Boolean,
    shizukuReady: Boolean,
): String = when {
    !wdBoot -> BOOT_NONE_G5
    !wasRunning || !wasRunningFresh -> BOOT_REARM_G5
    !shizukuEnabled -> BOOT_REARM_G5
    shizukuReady -> BOOT_HEADLESS_G5
    else -> BOOT_GUIDE_G5
}

/**
 * MainActivity first-launch consumption decision (mirror of
 * boot_consume_decision). Absent/stale flag OR the gate turned OFF
 * after boot -> "none" (cleared silently); otherwise the RE-PROBED
 * Shizuku state decides: ready -> headless offer dialog; off ->
 * guide dialog.
 */
fun bootConsumeDecisionG5(
    flagState: String,
    shizukuEnabled: Boolean,
    shizukuReady: Boolean,
): String = when {
    flagState != "fresh" || !shizukuEnabled -> CONSUME_NONE_G5
    shizukuReady -> CONSUME_HEADLESS_G5
    else -> CONSUME_GUIDE_G5
}