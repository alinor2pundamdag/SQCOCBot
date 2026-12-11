"""G5 Shizuku S4 (BLUEPRINT_V031 §3): boot coordination decisions.

Pure logic mirrored 1:1 in Kotlin (BootCoordination.kt).

Flow on BOOT_COMPLETED:
  1. BootReceiver checks wdBoot + the wasRunning flag with its G1 #7
     freshness (timestamp + version). Not re-arming -> nothing.
  2. Re-arming -> the Shizuku master gate (prefs.shizukuEnabled) and
     a live Shizuku probe pick the notification copy:
       - gate OFF (or flag stale) -> the classic re-grant prompt
         (MediaProjection consent path, unchanged since G1);
       - gate ON, Shizuku ready  -> headless-offer copy: tapping the
         notification opens the app, which OFFERS a headless start
         (screencap needs no capture consent);
       - gate ON, Shizuku off    -> guide copy: start Shizuku first
         (tap Start in the app, or trusted-Wi-Fi auto-start on
         Android 13+), then resume.
  3. For the two Shizuku paths the receiver ALSO sets the
     pending_boot_start flag (timestamp + version, same freshness
     rules as G1 #7). MainActivity consumes it on first launch:
     fresh + ready -> headless-offer dialog; fresh + off -> guide
     dialog; stale/absent -> cleared silently.

Honesty rule: the boot receiver NEVER starts the service by itself —
it only notifies. Capture starts on an explicit user action (the
dialog's Start button). No auto-capture without consent, Shizuku or
not; with Shizuku ready the consent that IS needed (MediaProjection)
is simply not needed at all.
"""
from __future__ import annotations

# Freshness window for the pending-boot flag — same rule as the G1 #7
# wasRunning flag (a flag older than this, or written by a different
# app version, is stale: cleared, never offered).
BOOT_FLAG_MAX_AGE_MS = 3_600_000  # 1 h

# BootReceiver notification kinds (mirror of the Kotlin constants).
BOOT_NONE = "none"              # wdBoot off / not re-arming: nothing
BOOT_REARM = "rearm_notify"     # classic re-grant-capture prompt (G1)
BOOT_HEADLESS = "headless_offer"  # Shizuku ready: offer headless start
BOOT_GUIDE = "guide"            # Shizuku off: guide to start it first

# MainActivity consumption kinds (mirror of the Kotlin constants).
CONSUME_NONE = "none"           # absent/stale flag (or gate off): clear
CONSUME_HEADLESS = "headless_offer"  # offer the headless start dialog
CONSUME_GUIDE = "guide"         # offer the start-Shizuku guide dialog


def boot_flag_state(pending: bool, at_ms: int | None, ver: str | None,
                    now_ms: int, cur_ver: str | None,
                    max_age_ms: int = BOOT_FLAG_MAX_AGE_MS) -> str:
    """Freshness of the pending_boot_start flag: 'absent' | 'fresh' |
    'stale'. Stale = no timestamp, older than max_age_ms, or written
    by a different app version (same rules as G1 #7 wasRunning)."""
    if not pending:
        return "absent"
    if not at_ms or int(at_ms) <= 0:
        return "stale"
    age = int(now_ms) - int(at_ms)
    version_changed = cur_ver is not None and ver is not None and ver != cur_ver
    if age > max_age_ms or age < 0 or version_changed:
        return "stale"
    return "fresh"


def boot_start_decision(wd_boot: bool, was_running: bool,
                        was_running_fresh: bool,
                        shizuku_enabled: bool, shizuku_ready: bool) -> str:
    """BootReceiver notification decision.

    wdBoot off / bot not running / stale wasRunning flag -> the
    classic re-arm prompt (rearm_notify; the G1 flow, unchanged).
    Shizuku gate OFF -> same classic prompt (the user never opted
    in; do not push Shizuku on them at boot).
    Gate ON + ready -> headless_offer. Gate ON + off -> guide.
    """
    if not wd_boot:
        return BOOT_NONE
    if not was_running or not was_running_fresh:
        return BOOT_REARM
    if not shizuku_enabled:
        return BOOT_REARM
    if shizuku_ready:
        return BOOT_HEADLESS
    return BOOT_GUIDE


def boot_consume_decision(flag_state: str, shizuku_enabled: bool,
                          shizuku_ready: bool) -> str:
    """MainActivity first-launch consumption decision.

    Absent/stale flag -> 'none' (cleared silently, no dialog). The
    Shizuku state is re-probed HERE (it may have come up between the
    boot notification and the tap — trusted-Wi-Fi auto-start):
    ready -> headless offer dialog; not ready -> guide dialog. The
    gate OFF at consume time (user turned Shizuku off after boot)
    also means 'none' — never nag for an opted-out path.
    """
    if flag_state != "fresh" or not shizuku_enabled:
        return CONSUME_NONE
    if shizuku_ready:
        return CONSUME_HEADLESS
    return CONSUME_GUIDE