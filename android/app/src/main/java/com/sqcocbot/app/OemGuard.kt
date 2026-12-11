package com.sqcocbot.app

/**
 * G2 OEM kill-mitigation decisions (BLUEPRINT_V031 §2c, REA #2 HIGH).
 * Mirror of core/oem.py — constants and logic one-for-one.
 *
 * REA #2: on Honor/MagicOS the App Launch manager (not DoZE) kills the
 * app, and MagicOS turns the AccessibilityService off after a kill —
 * taps become no-ops. v0.3.0's isBatteryWhitelisted only checked DoZE
 * and returned true: false reassurance. This module drives the honest
 * multi-check OEM status (ok / missing / unknown per check, no single
 * "whitelisted" claim) and the 2s a11y monitor that pauses the loop
 * when the service is off (never dead-tap).
 */

// OEM app-launch manager packages (best-effort, probed; unknown when
// absent). Xiaomi autostart activity probed the same way.
const val HONOR_LAUNCH_PKG_G2 = "com.hihonor.systemmanager"
const val HUAWEI_LAUNCH_PKG_G2 = "com.huawei.systemmanager"
const val MIUI_AUTOSTART_ACTIVITY_G2 =
    "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity"

// 2s a11y poll while the service runs (REA #2).
const val A11Y_POLL_INTERVAL_MS_G2: Long = 2000L

const val CHECK_DOZE_G2 = "doze"
const val CHECK_LAUNCH_G2 = "launch"
const val CHECK_A11Y_G2 = "a11y"
const val CHECK_AUTOSTART_G2 = "autostart"

const val CHECK_OK_G2 = "ok"
const val CHECK_MISSING_G2 = "missing"
const val CHECK_UNKNOWN_G2 = "unknown"

const val MON_RUNNING_G2 = "running"
const val MON_ALERT_G2 = "alert"
const val MON_WARN_G2 = "warn"

const val SUM_ALL_OK_G2 = "all_ok"
const val SUM_PARTIAL_G2 = "partial"
const val SUM_UNAVAILABLE_G2 = "unavailable"
const val SUM_A11Y_OFF_G2 = "a11y_off"

// Status-card copy (identical in core/oem.py).
const val OEM_ALL_OK_TEXT_G2 =
    "All background-kill checks pass: battery unrestricted, app launch " +
        "allowed, accessibility on. The bot should survive OEM cleanup."
const val OEM_PARTIAL_TEXT_G2 =
    "Only part is allowed — the phone may still kill the bot mid-run. " +
        "Fix the missing checks below."
const val OEM_UNAVAILABLE_TEXT_G2 =
    "This phone does not expose the app-launch setting to apps — checked " +
        "what it does. Use the manual guide to be sure."
const val OEM_A11Y_OFF_TEXT_G2 =
    "Accessibility service is OFF — bot taps are dead until it is " +
        "re-enabled. The bot is paused; tap to re-enable accessibility."

// Accessibility-off re-enable notification (identical in core/oem.py).
const val A11Y_NOTIF_TITLE_G2 = "Accessibility off — taps are dead"
const val A11Y_NOTIF_TEXT_G2 =
    "The phone turned SQCOCBot accessibility off. The bot is paused; tap " +
        "to re-enable it."

// G4 S3: watchdog-gave-up notification (mirror of g4_wd_failed copy).
const val WD_FAILED_TITLE_G4 = "Restart watchdog gave up"
const val WD_FAILED_TEXT_G4 =
    "The bot could not restart after being killed — Shizuku may be off. " +
        "Open Shizuku, tap Start, then start the bot again."

/** Result of one OEM check. */
data class OemCheckResult(
    val check: String, // CHECK_*_G2
    val state: String, // CHECK_*_G2
    val detail: String, // human-readable status line
)

/** Honest OEM status: per-check state + summary + display order. */
data class OemStatus(
    val doze: String, // ok / missing / unknown
    val launch: String, // ok / missing / unknown
    val a11y: String, // ok / missing (live)
    val autostart: String, // ok / missing / unknown (UI-visible only)
    val summary: String, // SUM_*_G2
    val allOk: Boolean, // every DETECTABLE check ok
    val checks: List<OemCheckResult>,
)

/** Status-card kind. a11y off is the headline (dead taps). */
fun summarizeOem(doze: String, launch: String, a11y: String, autostart: String): String {
    if (a11y != CHECK_OK_G2) return SUM_A11Y_OFF_G2
    val detectable = listOf(doze, launch, autostart).filter { it != CHECK_UNKNOWN_G2 }
    if (detectable.any { it == CHECK_MISSING_G2 }) return SUM_PARTIAL_G2
    if (detectable.isEmpty()) return SUM_UNAVAILABLE_G2
    return SUM_ALL_OK_G2
}

/**
 * Pure OEM status from raw check states.
 *
 * allOk counts ONLY detectable checks (never claims success when a
 * check is unknown — honest by construction). Unknown does not block
 * allOk when the other detectable checks pass.
 *
 * G3 (G2 LOW guard): allOk requires at least ONE real detectable
 * check beyond the live a11y probe — with doze/launch/autostart all
 * unknown it is NOT allOk (vacuous-true removed; the summary card
 * already says "unavailable" in that case).
 */
fun oemStatusRaw(doze: String, launch: String, a11y: String, autostart: String): OemStatus {
    val summary = summarizeOem(doze, launch, a11y, autostart)
    val detectable = listOf(doze, launch, autostart).filter { it != CHECK_UNKNOWN_G2 }
    val allOk = a11y == CHECK_OK_G2 && detectable.isNotEmpty() &&
        detectable.all { it == CHECK_OK_G2 }
    val checks = listOf(
        OemCheckResult(CHECK_DOZE_G2, doze, ""),
        OemCheckResult(CHECK_LAUNCH_G2, launch, ""),
        OemCheckResult(CHECK_A11Y_G2, a11y, ""),
        OemCheckResult(CHECK_AUTOSTART_G2, autostart, ""),
    )
    return OemStatus(doze, launch, a11y, autostart, summary, allOk, checks)
}

/** 2s a11y poll decision (CaptureService A11yMonitor). */
data class A11yDecision(
    val notify: Boolean, // post the re-enable notification
    val pause: Boolean, // requestPause the loop (never dead-tap)
    val statusText: String, // BotUiState update ("" = keep)
)

/**
 * Fires only on TRANSITIONS (never repeat-spam while off):
 *   - prevOn null (first tick) + on -> no-op (running).
 *   - prevOn null (first tick) + off -> WARN once (notify only; the
 *     user was warned at startup, no pause loop).
 *   - prevOn on, now off -> ALERT (pause + re-enable prompt; never
 *     dead-tap — REA #2).
 *   - prevOn off, still off -> no-op (already warned/paused).
 *   - prevOn off, now on -> no-op (recovery; user resumes manually).
 */
fun a11yMonitorDecision(prevOn: Boolean?, curOn: Boolean): A11yDecision = when {
    curOn -> A11yDecision(false, false, "")
    prevOn == true -> A11yDecision(true, true, "Needs you: accessibility off")
    prevOn == null -> A11yDecision(true, false, "")
    else -> A11yDecision(false, false, "")
}

/** One entry of the OEM intent chain (best-effort, probe each). */
data class OemIntentSpec(val name: String, val kind: String, val target: String)

/** Ordered intent chain for the OEM guide button; manual guide fallback. */
fun oemIntents(): List<OemIntentSpec> = listOf(
    OemIntentSpec("honor_launch", "pkg", HONOR_LAUNCH_PKG_G2),
    OemIntentSpec("miui_autostart", "cmp", MIUI_AUTOSTART_ACTIVITY_G2),
    OemIntentSpec("huawei_launch", "pkg", HUAWEI_LAUNCH_PKG_G2),
    OemIntentSpec(
        "battery_settings", "action",
        "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"
    ),
)

/** First resolvable intent name, else null (caller: manual guide). */
fun firstResolvable(
    intents: List<OemIntentSpec>,
    resolve: (OemIntentSpec) -> Boolean,
): String? {
    for (spec in intents) if (resolve(spec)) return spec.name
    return null
}

/** Per-check status lines (UI copy, mirror of core/oem.py). */
fun launchStatusText(state: String): String = when (state) {
    CHECK_OK_G2 -> "App launch: allowed (detected)"
    CHECK_MISSING_G2 -> "App launch: NOT allowed — the phone will kill the bot"
    else -> "App launch: cannot detect on this phone — follow the manual guide"
}

fun autostartStatusText(state: String): String = when (state) {
    CHECK_OK_G2 -> "Autostart: allowed (detected)"
    CHECK_MISSING_G2 -> "Autostart: blocked — the bot may not restart itself"
    else -> "Autostart: no manager app found — guide covers it"
}

fun dozeStatusText(state: String): String = when (state) {
    CHECK_OK_G2 -> "Battery: unrestricted (DoZE exempt)"
    CHECK_MISSING_G2 -> "Battery: restricted — the bot may be force-stopped"
    else -> "Battery: unknown on this phone"
}