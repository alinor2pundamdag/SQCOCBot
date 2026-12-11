"""G2 OEM kill-mitigation decisions (BLUEPRINT_V031 §2c, REA #2 HIGH).

Pure decision logic mirrored 1:1 in Kotlin (OemGuard.kt +
Hardening.kt OEM helpers + ui/OemSteps.kt shared flow +
CaptureService A11yMonitor wiring).

REA #2: on Honor/MagicOS the app is killed by the App Launch manager
(DoZE exemption does NOT cover it), and MagicOS turns the
AccessibilityService off after a kill — taps become no-ops while the
service object still looks alive. v0.3.0's `isBatteryWhitelisted`
only checked DoZE (`isIgnoringBatteryOptimizations`) and returned
true — false reassurance while MagicOS still killed the app.

Honesty rules (G2 task 2):
  - No single "whitelisted" claim when only DoZE is checked.
  - Every check reports ok / missing / unknown (undetectable on this
    OEM = unknown, with a manual guide; never a fake ✓).
  - The bot pauses when the a11y service is off (never dead-tap).
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Optional

# OEM app-launch manager packages (best-effort, probed via
# packageManager.resolveActivity — unknown when absent).
HONOR_LAUNCH_PKG = "com.hihonor.systemmanager"
HUAWEI_LAUNCH_PKG = "com.huawei.systemmanager"
# Xiaomi autostart manager activity (probed too; unknown when absent).
MIUI_AUTOSTART_ACTIVITY = "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity"

# Accessibility monitor cadence while the service runs (REA #2: poll
# every ~2s; MagicOS disables the a11y service after a kill).
A11Y_POLL_INTERVAL_MS = 2000

CHECK_DOZE = "doze"
CHECK_LAUNCH = "launch"
CHECK_A11Y = "a11y"
CHECK_AUTOSTART = "autostart"

# Result of one OEM check.
OK = "ok"
MISSING = "missing"
UNKNOWN = "unknown"

# a11y monitor decisions.
MON_RUNNING = "running"
MON_ALERT = "alert"   # was on, now off -> pause + re-enable prompt
MON_WARN = "warn"     # off since the start -> warn once, no pause loop

# OEM status summary kinds (drives the status-card copy).
SUM_ALL_OK = "all_ok"
SUM_PARTIAL = "partial"
SUM_UNAVAILABLE = "unavailable"
SUM_A11Y_OFF = "a11y_off"

# Status-card copy (identical in Kotlin OemGuard.kt).
OEM_ALL_OK_TEXT = ("All background-kill checks pass: battery "
                   "unrestricted, app launch allowed, accessibility on. "
                   "The bot should survive OEM cleanup.")
OEM_PARTIAL_TEXT = ("Only part is allowed — the phone may still kill "
                    "the bot mid-run. Fix the missing checks below.")
OEM_UNAVAILABLE_TEXT = ("This phone does not expose the app-launch "
                        "setting to apps — checked what it does. Use "
                        "the manual guide to be sure.")
OEM_A11Y_OFF_TEXT = ("Accessibility service is OFF — bot taps are dead "
                     "until it is re-enabled. The bot is paused; tap to "
                     "re-enable accessibility.")

# Accessibility-off re-enable notification (identical in Kotlin).
A11Y_NOTIF_TITLE = "Accessibility off — taps are dead"
A11Y_NOTIF_TEXT = ("The phone turned SQCOCBot accessibility off. The "
                   "bot is paused; tap to re-enable it.")


# ------------------------------------------------------------- OEM checks

@dataclass
class OemCheckResult:
    check: str      # CHECK_* constant
    state: str      # OK / MISSING / UNKNOWN
    detail: str     # human-readable status line (UI copy)


@dataclass
class OemStatus:
    doze: str                    # OK / MISSING / UNKNOWN
    launch: str                  # OK / MISSING / UNKNOWN
    a11y: str                    # OK / MISSING (live, not stale)
    autostart: str               # OK / MISSING / UNKNOWN (UI-visible only)
    summary: str                 # SUM_* constant
    all_ok: bool                 # every DETECTABLE check is OK
    checks: list                 # list[OemCheckResult], display order


def summarize(doze: str, launch: str, a11y: str, autostart: str) -> str:
    """Status-card kind. a11y off is the headline (dead taps)."""
    if a11y != OK:
        return SUM_A11Y_OFF
    detectable = [s for s in (doze, launch, autostart) if s != UNKNOWN]
    if any(s == MISSING for s in detectable):
        return SUM_PARTIAL
    if not detectable:
        return SUM_UNAVAILABLE
    return SUM_ALL_OK


def oem_status(doze: str, launch: str, a11y: str, autostart: str) -> OemStatus:
    """Pure OEM status from raw check states.

    all_ok counts ONLY detectable checks (never claims success when a
    check is unknown — honest by construction). Unknown does not block
    all_ok when the other detectable checks pass (progressive
    enhancement: the app works, the guide covers the rest).

    G3 (G2 LOW guard): all_ok requires at least ONE real detectable
    check beyond the live a11y probe — with doze/launch/autostart all
    unknown it is NOT all_ok (vacuous-true removed: "a11y alone"
    proves nothing about background-kill survival; the summary card
    already says "unavailable" in that case).
    """
    summary = summarize(doze, launch, a11y, autostart)
    detectable = [s for s in (doze, launch, autostart) if s != UNKNOWN]
    all_ok = (a11y == OK
              and bool(detectable)
              and all(s == OK for s in detectable))
    checks = [
        OemCheckResult(CHECK_DOZE, doze, ""),
        OemCheckResult(CHECK_LAUNCH, launch, ""),
        OemCheckResult(CHECK_A11Y, a11y, ""),
        OemCheckResult(CHECK_AUTOSTART, autostart, ""),
    ]
    return OemStatus(doze=doze, launch=launch, a11y=a11y, autostart=autostart,
                     summary=summary, all_ok=all_ok, checks=checks)


# --------------------------------------------------------- a11y monitor

@dataclass
class A11yDecision:
    notify: bool      # post the re-enable notification
    pause: bool       # requestPause the loop (never dead-tap)
    status_text: str  # BotUiState.statusText update ("" = keep)


def a11y_monitor_decision(prev_on: Optional[bool], cur_on: bool) -> A11yDecision:
    """2s a11y poll decision (CaptureService A11yMonitor).

    Fires only on TRANSITIONS (never repeat-spam while off):
    - prev None (first tick) + still on -> no-op (running).
    - prev None (first tick) + off -> WARN once (notification only;
      the user was already warned at startup, no pause loop).
    - prev on, now off -> ALERT: pause + re-enable prompt (the bot
      must not keep tapping into a disabled service — REA #2
      dead-tap).
    - prev off, still off -> no-op (already warned/paused; the loop
      stays parked until the user re-enables and resumes).
    - prev off, now on -> no-op (recovery; the pause decision already
      fired and the user resumes manually).
    """
    if cur_on:
        return A11yDecision(False, False, "")
    if prev_on is True:
        # was on, now off -> alert (pause + re-enable prompt)
        return A11yDecision(True, True, "Needs you: accessibility off")
    if prev_on is None:
        # first tick already off -> warn once (no pause loop)
        return A11yDecision(True, False, "")
    # prev off, still off -> no-op (already warned/paused)
    return A11yDecision(False, False, "")


# ------------------------------------------------------- intent chain

def oem_intents() -> list:
    """Ordered intent chain for the OEM guide button (best-effort).

    Every entry is (name, kind, pkg_or_action). The UI walks the list
    and starts the first one that resolves; when none resolve the
    manual guide text is the fallback (never a fake success).
    """
    return [
        ("honor_launch", "pkg", HONOR_LAUNCH_PKG),
        ("miui_autostart", "cmp", MIUI_AUTOSTART_ACTIVITY),
        ("huawei_launch", "pkg", HUAWEI_LAUNCH_PKG),
        ("battery_settings", "action",
         "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"),
    ]


def first_resolvable(intents: list, resolve) -> Optional[str]:
    """Name of the first intent `resolve(name, kind, pkg_or_action)`
    accepts, else None (caller falls back to the manual guide)."""
    for name, kind, target in intents:
        if resolve(name, kind, target):
            return name
    return None


def launch_status_text(state: str) -> str:
    """Per-check status line for the launch check (UI copy)."""
    if state == OK:
        return "App launch: allowed (detected)"
    if state == MISSING:
        return "App launch: NOT allowed — the phone will kill the bot"
    return ("App launch: cannot detect on this phone — follow the "
            "manual guide")


def autostart_status_text(state: str) -> str:
    if state == OK:
        return "Autostart: allowed (detected)"
    if state == MISSING:
        return "Autostart: blocked — the bot may not restart itself"
    return "Autostart: no manager app found — guide covers it"


def doze_status_text(state: str) -> str:
    if state == OK:
        return "Battery: unrestricted (DoZE exempt)"
    if state == MISSING:
        return "Battery: restricted — the bot may be force-stopped"
    return "Battery: unknown on this phone"