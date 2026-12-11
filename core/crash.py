"""G1 crash fixes: pure decision logic mirrored 1:1 in Kotlin.

Python mirror (this module) + Kotlin mirrors:
  - CrashHandler.kt (start decision, action-alive decision,
    re-grant/crash notification copy, crash policy + log formatting).
  - CaptureService.kt (onStartCommand wiring, FramePool, wake
    refresh), BootReceiver.kt (flag staleness), Hardening.kt
    (wake refresh constants), BotApp.kt (crash handler).

Honesty note (BLUEPRINT_V031 §2b): the handler NEVER promises an
automatic restart — the process restarts only on user tap (the crash
notification) or next boot; there is no auto-restart loop, by design.
The system "keeps stopping" dialog cannot be suppressed 100% when the
main thread dies (the framework may still show it after the handler
chain), so the guarantee is: log + notify + tap-to-relaunch + no
crash-loop; the bot-loop thread additionally gets an in-thread guard
so loop crashes never reach the process handler at all.
"""
from __future__ import annotations

import json
import time
from dataclasses import dataclass
from typing import Optional

WAKELOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000   # 4h max (F4 §8)
WAKE_REFRESH_MARGIN_MS = 10 * 60 * 1000    # refresh 10min before expiry
STALE_BOOT_MS = 60 * 60 * 1000             # boot flag stale after 1h

# Re-grant notification copy (identical in Kotlin).
REGRAIN_TITLE = "Screen capture needed"
REGRAIN_TEXT = ("SQCOCBot lost screen capture — tap to re-grant "
                "screen capture and resume")
CRASH_TITLE = "SQCOCBot crashed"


# ----------------------------------------------------------------- #1 guard

@dataclass
class StartDecision:
    """Result of the onStartCommand decision (#1 null-intent guard)."""

    promote_fgs: bool           # call startForeground (mediaProjection type)
    needs_consent: bool         # True: no valid projection data present
    start_result: str           # "START_STICKY" | "START_NOT_STICKY"
    stop_self: bool             # stopSelf() right now
    regrant_notif: bool         # post "re-grant capture" notification
    has_action: bool            # known tray action delivered


def decide_on_start(action: Optional[str], data_ok: bool, result_code_ok: bool,
                    alive: bool, headless: bool = False) -> StartDecision:
    """Pure decision for CaptureService.onStartCommand.

    Order proof (#1 HIGH): a sticky re-creation with a null Intent (no
    data, no action) returns NEEDS_CONSENT + START_NOT_STICKY +
    stop_self + regrant_notif, with promote_fgs False — startForeground
    with TYPE_MEDIA_PROJECTION is NEVER called without a projection
    grant (the v0.3.0 crash path — promotion before the data guard —
    is dead).

    #4 action sync: a tray action on a dead service (no loop) behaves
    exactly like the sticky path (re-grant prompt, no zombie).

    G4 gate fix (#1 BLOCKER): the HEADLESS restart intent carries NO
    projection extras, so without the `headless` flag the decision
    answered needs_consent=True and regrant_and_stop() fired BEFORE
    the headless branch — start_headless() was unreachable.
    headless=True skips the consent guard (no consent needed); the
    promotion TYPE decision stays inside the service branches (the
    headless branch promotes specialUse, never mediaProjection here).
    """
    if headless and action is None:
        # Headless restart: zero consent; no promotion from this
        # decision (the headless branch promotes specialUse itself).
        return StartDecision(False, False, "START_STICKY", False, False, False)
    if action == "stop":
        # Request-only contract: BotUiState.stop() + loop-thread stopSelf.
        return StartDecision(False, False, "START_STICKY", False, False, True)
    if action in ("pause", "resume", "end_battle"):
        if not alive:
            # Tray action on a dead service: never promote an FGS that
            # can never capture; prompt to re-grant instead (#4).
            return StartDecision(False, True, "START_NOT_STICKY", True, True, True)
        return StartDecision(False, False, "START_STICKY", False, False, True)
    # No tray action -> this is a (re)start with projection extras.
    if not data_ok or not result_code_ok:
        # Sticky restart / null Intent: NO FGS promotion (never
        # TYPE_MEDIA_PROJECTION without a grant), prompt to re-grant.
        return StartDecision(False, True, "START_NOT_STICKY", True, True, False)
    return StartDecision(True, False, "START_STICKY", False, False, False)


# --------------------------------------------------------------- #3 handler

@dataclass
class CrashDecision:
    """Result of the uncaught-exception policy (BotApp handler)."""

    log_and_notify: bool        # append crash.log + post notification
    relaunch_on_tap: bool       # notification taps MainActivity
    auto_restart: bool          # always False — documented honest policy
    shell_side_restart: bool    # True: G4 watchdog may headless-restart


def decide_crash(shizuku_watchdog: bool) -> CrashDecision:
    """Crash-handler policy decision.

    Always: log the crash + post the tap-to-relaunch notification,
    then return so the process dies naturally (the framework may still
    show its dialog — honest limit). The handler itself NEVER
    auto-restarts (documented policy, not a gap): the flag is echoed
    as [CrashDecision.shell_side_restart] — the G4 app-side watchdog
    ticker (CaptureService) performs the headless restart while the
    service lives; a full process kill without the watchdog restarts
    only on user tap or next boot.
    """
    return CrashDecision(
        log_and_notify=True,
        relaunch_on_tap=True,
        auto_restart=False,
        shell_side_restart=shizuku_watchdog,
    )


def crash_log_line(thread: str, exc_name: str, exc_msg: str, at: float) -> str:
    """One JSON line for filesDir/crash.log (mirror of Kotlin format)."""
    return json.dumps({
        "at": at,
        "category": "crash",
        "exception": exc_name,
        "level": "error",
        "text": exc_msg,
        "thread": thread,
    }, separators=(",", ":"), sort_keys=True)


def crash_notify_text(exc_msg: str) -> str:
    """Notification body for the crash notice (mirror of Kotlin)."""
    return "SQCOCBot crashed — tap to reopen. Last: " + exc_msg


# ------------------------------------------------------------------ #5 wake

@dataclass
class WakeDecision:
    """Result of the wake-lock keep-alive tick (mirror: Kotlin
    wake_refresh_decision + CaptureService loop-thread ticker)."""

    re_acquired: bool
    refreshed_at_ms: int        # 0 keeps the previous value


def wake_refresh_decision(held: bool, eligible: bool, now_ms: int,
                          last_refresh_ms: int, enabled: bool) -> WakeDecision:
    """Re-acquire while the loop runs, before the 4h timeout expires.

    Rules (Honor 200 Pro: the 4h silent expiry used to stall the loop):
      - wakeLock pref off / unavailable lock -> no-op.
      - not held (released / never acquired) -> no-op.
      - first tick counts as the refresh anchor (last_refresh_ms=0).
      - re-acquire only when the loop is eligible to refresh and
        now - last_refresh >= TIMEOUT - MARGIN (screen-on re-acquire
        goes through the same gate: a fresh lock is left alone).
    """
    if not enabled or not held:
        return WakeDecision(False, last_refresh_ms)
    if last_refresh_ms == 0:
        return WakeDecision(True, now_ms)
    if eligible and now_ms - last_refresh_ms >= (
            WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS):
        return WakeDecision(True, now_ms)
    return WakeDecision(False, last_refresh_ms)


def wake_tick_ms() -> int:
    """How often the loop-thread wake ticker evaluates (5 min)."""
    return 5 * 60 * 1000


# --------------------------------------------------------------- #6 pooling

@dataclass
class FramePoolDecision:
    """Result of FramePool.acquire (mirror: Kotlin FramePool)."""

    frame: Optional[object]     # pooled frame or None (pool empty)
    allocated: bool             # fresh allocation happened
    reuses: int                 # total reuse count
    allocations: int            # total allocation count


class FramePool:
    """#6: single-mutable-bitmap capture pool.

    The capture loop (Kotlin: FramePool in CaptureService.kt) recycles
    the previous frame back into the pool; the bot loop reads
    latestFrame without any per-frame allocation churn. Python mirror
    with the same API shape (frame objects are opaque; tests assert
    alloc/reuse accounting).
    """

    def __init__(self, frame_factory=None):
        self._factory = frame_factory or (lambda: object())
        self._pool: list[object] = []
        self.reuses = 0
        self.allocations = 0

    def acquire(self) -> FramePoolDecision:
        if self._pool:
            self.reuses += 1
            return FramePoolDecision(self._pool.pop(), False, self.reuses,
                                     self.allocations)
        self.allocations += 1
        return FramePoolDecision(self._factory(), True, self.reuses,
                                 self.allocations)

    def recycle(self, frame) -> None:
        if frame is not None and len(self._pool) < 1:
            self._pool.append(frame)

    def release_all(self) -> None:
        self._pool.clear()

    @property
    def pooled(self) -> int:
        return len(self._pool)


# ---------------------------------------------------------- #7 boot freshness

@dataclass
class BootDecision:
    """Result of the boot-receiver staleness check (mirror: Kotlin
    BootReceiver.bootDecision)."""

    re_arm: bool                # post the re-arm notification
    stale: bool                 # flag expired / version changed
    version_changed: bool
    clear_flag: bool            # recordRunning(false) — no phantom


def boot_decision(flag_on: bool, age_ms: Optional[int], version_changed: bool,
                  wd_boot: bool) -> BootDecision:
    """wasRunning flag freshness (#7).

    - flag off, or wdBoot off -> nothing to do.
    - flag fresh (<1h, same version) -> re-arm (notify-only, honest:
      MediaProjection consent never survives a reboot).
    - stale or app-version-changed -> clear the flag; re-arm is
      notify-only as before, but a >1h-old or cross-version "was
      running" is a phantom, not a promise — no auto-start ever.
    """
    if not flag_on or not wd_boot:
        return BootDecision(False, False, version_changed, False)
    stale = version_changed or age_ms is None or age_ms > STALE_BOOT_MS
    if stale:
        return BootDecision(True, True, version_changed, True)
    return BootDecision(True, False, version_changed, False)