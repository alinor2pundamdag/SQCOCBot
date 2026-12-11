"""G4 Shizuku S3 headless-restart watchdog decisions (BLUEPRINT_V031 §3).

Pure logic mirrored 1:1 in Kotlin (WatchdogRestart.kt). The shell
side (Shizuku UserService, shell uid) survives OEM app-kills, so it
can restart the bot after MagicOS kills the app process — the
watchdog outlives the bot (REA §B.2 #3).

Backoff: exponential 1→2→4→…→60 s cap; the attempt counter RESETS
after a healthy run (the service reports itself healthy once it has
been up for HEALTHY_AFTER_MS), so transient kills do not exhaust
the retry budget. After MAX_RETRIES failed starts the watchdog
disarms and notifies (never an infinite restart loop — the user is
told, not silently pestered).

Headless mode = no MediaProjection extras → the service runs S1
screencap + S2 shell input, zero consent. The FGS-type decision for
the headless promotion on A14+ is a device experiment (documented
in ARCHITECTURE.md); the code path picks specialUse when the type
is available and mediaProjection only when a consent grant is alive.
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from typing import List, Optional

# Backoff ladder (ms): 1s, 2s, 4s, 8s, 16s, 32s, then the 60s cap.
BACKOFF_BASE_MS = 1000
BACKOFF_CAP_MS = 60000

# Max restart attempts before disarm+notify (bounded, never infinite).
MAX_RETRIES = 5

# The service counts as healthy (reset the attempt counter) after it
# has been up this long — a kill after a healthy run restarts from 1s.
HEALTHY_AFTER_MS = 90_000

# Shell-side poll interval for `pidof` (REA: ~10 s).
POLL_INTERVAL_MS = 10_000

# Headless intent action (blueprint §3 S3).
ACTION_HEADLESS = "HEADLESS"

# State machine kinds.
WD_ARMED = "armed"            # loop running, watchdog watching
WD_TRIGGERED = "triggered"    # service gone, restart due
WD_RESTARTING = "restarting"  # backoff attempt n in flight
WD_FAILED = "failed"          # max retries hit -> notify + disarm
WD_DISARMED = "disarmed"      # user/stop disarmed the watchdog


def backoff_ms(attempt: int, base_ms: int = BACKOFF_BASE_MS,
               cap_ms: int = BACKOFF_CAP_MS) -> int:
    """Exponential backoff for attempt n (0-based): base * 2^n capped.
    Negative/oversized attempts clamp into [base, cap]."""
    n = max(0, int(attempt))
    delay = base_ms * (2 ** min(n, 30))
    return min(delay, cap_ms)


def backoff_sequence(count: int, base_ms: int = BACKOFF_BASE_MS,
                     cap_ms: int = BACKOFF_CAP_MS) -> List[int]:
    """The first [count] backoff delays (test helper + doc)."""
    return [backoff_ms(i, base_ms, cap_ms) for i in range(max(0, int(count)))]


@dataclass
class WdState:
    """Watchdog state (armed/triggered/restarting/failed/disarmed)."""
    state: str = WD_DISARMED
    attempt: int = 0            # consecutive failed restarts
    next_delay_ms: int = 0      # backoff delay for the next attempt
    notified: bool = False      # failed-notify already posted (once)


@dataclass
class WdTick:
    """One poll tick decision (pure — the Kotlin loop injects the
    pid check + the sleep)."""
    action: str          # "wait" | "restart" | "notify_fail" | "disarm" | "none"
    delay_ms: int = 0    # backoff delay before THIS restart (0 = now)
    attempt: int = 0     # attempt index (1-based) used for the delay
    reason: str = ""     # statusText copy ("" = keep)


def watchdog_tick(alive: bool, armed: bool, state: WdState,
                  max_retries: int = MAX_RETRIES) -> WdTick:
    """Pure watchdog poll decision (the loop sleeps [delay] between
    polls, so every dead tick fires exactly one restart attempt).

    alive=True  -> reset (healthy run; next kill backs off from 1s).
    alive=False -> one restart attempt per dead tick, backoff delay
                   growing 1s→2s→4s…60s cap; after [max_retries]
                   attempts -> failed (notify once + disarm).
    armed=False -> nothing to do (disarmed).

    [max_retries] defaults to MAX_RETRIES (the app-side ladder); the
    H4 shell-side loop passes its own budget so the same pure decision
    serves both drivers.
    """
    if not armed:
        return WdTick("none", 0, state.attempt, "")
    if alive:
        # Healthy: reset the attempt counter (backoff starts fresh).
        state.state = WD_ARMED
        state.attempt = 0
        state.next_delay_ms = 0
        state.notified = False
        return WdTick("wait", 0, 0, "")
    # Dead: restart attempts are counted per dead tick; the delay
    # grows with the attempt index (capped). At the cap -> failed.
    if state.attempt >= max_retries:
        state.state = WD_FAILED
        if not state.notified:
            state.notified = True
            return WdTick("notify_fail", 0, state.attempt,
                          "Needs you: watchdog gave up restarting")
        state.state = WD_DISARMED
        return WdTick("disarm", 0, state.attempt, "")
    state.attempt += 1
    state.state = WD_RESTARTING
    state.next_delay_ms = backoff_ms(state.attempt - 1)
    return WdTick("restart", state.next_delay_ms, state.attempt, "")


def healthy_reset_decision(up_ms: int, threshold_ms: int = HEALTHY_AFTER_MS,
                           attempt: int = 0) -> bool:
    """True when the service has been up long enough to reset the
    backoff attempt counter (a kill after a healthy run backs off
    from 1s, not from the last failed ladder)."""
    return int(up_ms) >= int(threshold_ms) and attempt > 0


def fgs_type_decision(consent_grant_alive: bool) -> str:
    """FGS type for the (re)start promotion (BLUEPRINT §6 device
    experiment — the doc records the exact test commands).

    mediaProjection type ONLY when a consent grant is alive (the
    legal start path). Headless restart has no grant: use
    specialUse (no time cap; Play needs a justification form, but
    the app is sideloaded/F-Droid). dataSync has the 6h/24h cap,
    shortest allowed is a phone call — both worse than specialUse.
    """
    return "mediaProjection" if consent_grant_alive else "specialUse"


def headless_intent_components(pkg: str = "com.sqcocbot.app",
                               service: str = ".CaptureService") -> List[str]:
    """H1b (BLUEPRINT_V032 §4): shell command that recreates the
    service headlessly — PRIMARY is now plain `am start-service`
    (NO fgsRequired). The service self-promotes specialUse inside
    onStartCommand; a plain start carries no 5-second promotion
    deadline, so a refused/failed promotion can never detonate the
    ForegroundServiceDidNotStartInTimeException timeout class.
    (`am start-foreground-service` remains only as the last-resort
    fallback below — it re-introduces the deadline, used solely
    when plain start-service itself is refused.)"""
    return ["am", "start-service", "-n",
            f"{pkg}/{service}", "--es", "action", ACTION_HEADLESS]


def headless_fallback_components(pkg: str = "com.sqcocbot.app",
                                 service: str = ".CaptureService") -> List[str]:
    """Last resort when plain start-service is refused: FGS-family
    start (fgsRequired). Rare (the shell uid is exempt from the
    background-FGS-start restriction); the service's self-promotion
    inside the headless branch covers it."""
    return ["am", "start-foreground-service", "-n",
            f"{pkg}/{service}", "--es", "action", ACTION_HEADLESS]


# --------------------------------------------- controllers (G4 fix #2)

class ShellWatchdog:
    """App-side watchdog controller (state machine + notify hook).

    Mirror of the Kotlin ShellWatchdog: holds the WdState and fires
    on_failure ONCE when the restart budget is exhausted. The polling
    loop itself is [WatchdogDriver] below.
    """

    def __init__(self, on_failure=None):
        self.state = WdState()
        self.active = False
        self._on_failure = on_failure or (lambda: None)

    def on_poll(self, alive: bool) -> WdTick:
        tick = watchdog_tick(alive, self.active, self.state)
        if tick.action == "notify_fail":
            self.active = False  # disarmed after notify
            self._on_failure()
        elif tick.action == "disarm":
            self.active = False
        return tick

    def arm(self) -> None:
        self.active = True
        self.state.state = WD_ARMED
        self.state.attempt = 0
        self.state.next_delay_ms = 0
        self.state.notified = False

    def disarm(self) -> None:
        self.active = False
        self.state.state = WD_DISARMED


class WatchdogDriver:
    """G4 gate fix (#2 HIGH): the REAL watchdog driver — the app-side
    ticker that was missing in the first G4 cut (only the state
    machine existed; nothing polled).

    CaptureService runs [tick] every POLL_INTERVAL_MS: it asks the
    shell side (`pidof` via the UserService binder) whether the app
    process is alive, feeds the answer to ShellWatchdog.on_poll, and
    dispatches: "restart" -> schedule(restart) after the backoff
    delay; "notify_fail" -> the controller already fired on_failure;
    "disarm"/"none" -> nothing.

    KILL-SWITCH: [stop] disarms — a user-stopped bot is NEVER
    resurrected. [start] re-arms (paired).

    G5 note (a) restart result: the boolean the restart call returns
    is RECORDED ([last_restart_ok] / [last_restart_at_ms], read by
    the Settings watchdog card) instead of being discarded. The
    retry budget is still burned by DEAD POLLS, not by restart
    success — bounded behavior unchanged: a restart the shell
    accepted counts as one attempt even if the service fails to come
    back; the next dead poll burns the next slot.

    G5 note (b) healthy reset: [healthy_reset_decision] is now
    WIRED into [tick] (it used to be a pure function nobody called):
    a restarted service resets the backoff ladder only after being
    continuously up for HEALTHY_AFTER_MS (stricter than "any alive
    poll resets" — quick kill/restart cycles escalate the ladder
    instead of resetting it to 1 s). [up_ms] defaults permissive
    (always healthy) so callers without an uptime source — and the
    pre-G5 tests — keep the old behavior.

    Honest limit: an app-side ticker cannot observe its OWN process
    death — it covers service-level restarts while the process lives
    (full survive-a-kill needs the shell-side loop; device-experiment
    item). All collaborators are injectable for behavioral tests.
    """

    def __init__(self, watchdog: ShellWatchdog, poll_alive,
                 restart, schedule, up_ms=None):
        self.watchdog = watchdog
        self._poll_alive = poll_alive
        self._restart = restart
        self._schedule = schedule
        # Permissive default: always "healthy" (old behavior). CaptureService
        # wires the real uptime (ms since the driver was armed).
        self._up_ms = up_ms if up_ms is not None else (lambda: HEALTHY_AFTER_MS)
        # G5 note (a): recorded restart result for the status UI.
        self.last_restart_ok: Optional[bool] = None
        self.last_restart_at_ms: int = 0

    def tick(self) -> WdTick:
        if not self.watchdog.active:
            return WdTick("none", 0, self.watchdog.state.attempt, "")
        try:
            alive = self._poll_alive()
        except Exception:
            # Binder/dead-shizuku: unobservable — do not burn the
            # restart budget on it.
            alive = True
        # G5 note (b): a service that is back but not yet continuously
        # healthy keeps the ladder (no reset) until HEALTHY_AFTER_MS.
        if (alive and self.watchdog.state.attempt > 0
                and not healthy_reset_decision(self._up_ms(),
                                               attempt=self.watchdog.state.attempt)):
            return WdTick("wait", 0, self.watchdog.state.attempt, "healthy-wait")
        tick = self.watchdog.on_poll(alive)
        if tick.action == "restart":
            def _run():
                self.last_restart_ok = bool(self._restart())
                self.last_restart_at_ms = int(time.time() * 1000)
            self._schedule(tick.delay_ms, _run)
        return tick

    def start(self) -> None:
        self.watchdog.arm()

    def stop(self) -> None:
        self.watchdog.disarm()


# ------------------------------------------- H4 shell-side watchdog loop

class ShellWatchLoop:
    """H4 (BLUEPRINT_V032 §4): the REAL S3 watchdog — the shell-side
    poll loop (Kotlin mirror: ShellWatchLoop in ShizukuScreencapService.kt).

    Runs inside the Shizuku UserService process (shell uid, a SEPARATE
    process from the app): it SURVIVES an OEM kill of the app, so it can
    observe the app's death via `pidof` and recreate the service
    headlessly. The app-side WatchdogDriver cannot: its pidAlive poll
    targets its OWN process (REA #6 — always true, the restart branch
    was unreachable). The app-side driver is DEMOTED to a status mirror
    and stays the fallback when Shizuku is absent (honest: it cannot
    observe its own death).

    KILL-SWITCH (the user-stop disarm flag, PERSISTED): every tick
    checks the disarm file first — a user stop (CaptureService onDestroy)
    writes it through the binder, and the loop stops for good. The file
    persists across app restarts, so a stopped bot is NEVER resurrected
    (the flag is cleared only by the next watchdogArm). The Shizuku
    process can die independently of the app; a fresh arm starts a fresh
    loop, which is why no cross-session loop state is kept.

    Bounded: at most MAX_RETRIES restart attempts per arm, then the loop
    gives up (state FAILED — the app-side notification covers the user
    feedback; the shell side cannot post notifications).

    All collaborators are injectable (test mock shell executor):
      pid_alive(pkg)   -> bool      (`pidof` in the shell process)
      restart(pkg,svc) -> bool      (`am start-service` family)
      disarm_flag()    -> bool      (persisted user-stop flag)
      sleep(ms)        -> None      (poll pacing; 0 in tests)
    """

    def __init__(self, pkg: str, service: str,
                 pid_alive, restart, disarm_flag,
                 sleep=None,
                 interval_ms: int = POLL_INTERVAL_MS,
                 max_retries: int = MAX_RETRIES,
                 max_polls: int = 0):
        self.pkg = pkg
        self.service = service
        self._pid_alive = pid_alive
        self._restart = restart
        self._disarm_flag = disarm_flag
        self._sleep = sleep or (lambda _ms: None)
        self.interval_ms = interval_ms
        self.max_retries = max_retries
        # 0 = unlimited (production). Tests bound the loop with a cap.
        self.max_polls = max_polls
        self.state = WdState()
        self.armed = False
        self.polls = 0
        self.restarts = 0
        # Consecutive-alive uptime approximation (the shell loop cannot
        # read the service's real uptime): aliveStreakMs grows by one
        # poll interval per alive poll and resets on a dead poll — the
        # healthy-reset gate then needs HEALTHY_AFTER_MS of continuous
        # aliveness before the ladder resets (same G5 note-b semantics
        # as the app-side driver, shell-side approximation).
        self.alive_streak_ms = 0

    def arm(self) -> None:
        """(Re)arm: clears the persisted disarm flag and starts the
        loop state fresh (the caller starts the thread)."""
        self.armed = True
        self.state = WdState(state=WD_ARMED)
        self.polls = 0
        self.restarts = 0
        self.alive_streak_ms = 0

    def disarm(self) -> None:
        """User stop: persisted flag + loop off (a stopped bot is
        never resurrected)."""
        self.armed = False
        self.state.state = WD_DISARMED

    def run(self) -> None:
        """The loop body (runs on the watchdog thread). Exits on
        disarm, on the persisted user-stop flag, on [max_polls]
        (test bound; 0 = unlimited in production), or after the
        budget. Never raises: a shell hiccup is just another dead poll."""
        while self.armed:
            if self.max_polls and self.polls >= self.max_polls:
                return
            try:
                if self._disarm_flag():
                    self.armed = False
                    self.state.state = WD_DISARMED
                    return
                alive = bool(self._pid_alive(self.pkg))
                self.polls += 1
                self.alive_streak_ms = (
                    self.alive_streak_ms + self.interval_ms if alive else 0)
                # Healthy-reset (G5 note b): a service that is back but
                # not yet continuously healthy keeps the ladder.
                if (alive and self.state.attempt > 0
                        and not healthy_reset_decision(self.alive_streak_ms,
                                                       attempt=self.state.attempt)):
                    self._sleep(self.interval_ms)
                    continue
                tick = watchdog_tick(alive, self.armed, self.state,
                                     max_retries=self.max_retries)
                if tick.action == "restart":
                    self._sleep(tick.delay_ms)
                    if self._restart(self.pkg, self.service):
                        self.restarts += 1
                    # Budget is burned by DEAD POLLS, not by restart
                    # success (G5 note a): a restart the shell accepted
                    # counts as one attempt even if the service fails
                    # to come back.
                elif tick.action == "notify_fail":
                    # Budget spent. Mirror ShellWatchdog.on_poll:
                    # disarm, then let the loop exit. The shell side
                    # cannot post notifications — the app-side "watchdog
                    # gave up" notification covers user feedback.
                    self.armed = False
                    return
                elif tick.action == "disarm":
                    self.armed = False
                    return
                self._sleep(self.interval_ms)
            except Exception:
                # Unobservable shell state: keep polling, burn nothing
                # (mirrors WatchdogDriver's dead-binder behavior).
                self._sleep(self.interval_ms)