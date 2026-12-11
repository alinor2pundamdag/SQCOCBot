"""G4 gate-fix tests (CHECKEREA G4 FAIL items 1-6, BLUEPRINT_V031 §3).

BEHAVIORAL tests (not string-presence — that was the blind spot):
- #1 BLOCKER headless reachability: drives decide_on_start with the
  headless intent shape (no EXTRA_DATA/RESULT_CODE) -> needs_consent
  False -> the consent guard passes -> startHeadless path taken; the
  consent path guard (G1 #1) stays intact.
- #2 HIGH watchdog driver: drives WatchdogDriver.tick with an
  injected poll/restart/schedule -> poll detects death -> restart x5
  (backoff ladder) -> notify once -> disarm; stop() disarms (a stopped
  bot is never resurrected); healthy poll resets the ladder; a raising
  poll (dead binder) burns no budget.
- #3 MEDIUM exec exit code: shell_exec_ok truth table (0 ok, non-zero
  fail, -1 binder-fail fail) — failed taps no longer report success.
- #4 MEDIUM per-gesture re-decision: gesture_uses_a11y routing +
  simulated mid-run Shizuku death -> the NEXT tap routes to a11y.
- #5 MEDIUM restore-anim order: anim_restore_plan (binder alive ->
  restore; dead -> persist, scales never lost) + anim_saved_source
  (persisted scales win over a stuck-0 capture on next start).
- #6 LOW: decide_crash echoes the watchdog flag (shell_side_restart),
  dead TAP_DURATION_MS_G4 const removed, shell_input.py midpoint-clamp
  dead code removed.

Kotlin wiring probes for each fix (order/structure where behavior
lives in the service). Mirrors: core/crash.py, core/watchdog_restart.py,
core/shell_input.py.
"""
from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.crash import decide_on_start  # noqa: E402
from core.shell_input import (  # noqa: E402
    anim_restore_plan,
    anim_saved_source,
    gesture_uses_a11y,
    shell_exec_ok,
    ANIM_PERSIST,
    ANIM_RESTORE,
    ANIM_NONE,
)
from core.watchdog_restart import (  # noqa: E402
    BACKOFF_BASE_MS,
    MAX_RETRIES,
    WD_DISARMED,
    ShellWatchdog,
    WatchdogDriver,
)
from core.crash import decide_crash  # noqa: E402

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
AIDL = ROOT / "android" / "app" / "src" / "main" / "aidl" / "com" / "sqcocbot" / "app" / "IShellScreencap.aidl"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------- #1 headless reachability

def test_headless_intent_skips_consent_guard():
    """BEHAVIORAL (#1 BLOCKER): the watchdog restart intent carries NO
    projection extras (data_ok/result_code_ok False). Old signature:
    needs_consent=True -> regrantAndStop() BEFORE the headless check
    -> startHeadless unreachable. New: headless=True -> needs_consent
    False, promote_fgs False (specialUse promotion stays in the branch),
    sticky, no stopSelf -> the consent guard passes and the headless
    branch is reached."""
    d = decide_on_start(action=None, data_ok=False, result_code_ok=False,
                        alive=False, headless=True)
    assert d.needs_consent is False, "headless must not demand consent"
    assert d.promote_fgs is False, "no mediaProjection promotion headless"
    assert d.stop_self is False and d.regrant_notif is False
    assert d.start_result == "START_STICKY"


def test_headless_with_tray_action_still_guarded():
    """headless=True + a tray action -> the action path wins (the
    headless short-circuit only applies to action=None)."""
    d = decide_on_start(action="stop", data_ok=False, result_code_ok=False,
                        alive=True, headless=True)
    assert d.has_action is True and d.needs_consent is False


def test_consent_path_guard_intact():
    """G1 #1 regression: non-headless null intent STILL needs consent
    (the mediaProjection-without-grant crash must not reopen)."""
    d = decide_on_start(action=None, data_ok=False, result_code_ok=False,
                        alive=False)
    assert d.needs_consent is True and d.promote_fgs is False
    assert d.stop_self is True and d.regrant_notif is True


def test_kotlin_headless_detection_before_guard():
    """Kotlin probe: headless is detected BEFORE decideOnStart and
    passed into it; the consent guard line is unchanged; the headless
    branch still requires Shizuku (re-grant when absent)."""
    src = kt("CaptureService.kt")
    i_headless = src.index("val headless = intent?.getBooleanExtra(EXTRA_HEADLESS_G4")
    i_decision = src.index("val d = decideOnStart(")
    i_guard = src.index("if (d.needsConsent) return regrantAndStop()")
    assert i_headless < i_decision < i_guard
    assert "headless = headless," in src
    # Headless branch: Shizuku gate + startHeadless (never promote
    # mediaProjection without a grant).
    m = re.search(r"if \(headless\) \{(.*?)\n            \}\n", src, re.S)
    assert m, "headless branch missing"
    body = m.group(1)
    assert "ShizukuBridge.isReady(" in body
    assert "return regrantAndStop()" in body
    assert "return startHeadless()" in body
    # The Kotlin decideOnStart has the headless parameter.
    ch = kt("CrashHandler.kt")
    assert "headless: Boolean = false," in ch
    assert "if (headless && action == null)" in ch


# ------------------------------------------------- #2 watchdog driver

class _Sched:
    """Injectable scheduler: records (delayMs, action) pairs."""

    def __init__(self):
        self.jobs = []

    def __call__(self, delay_ms, action):
        self.jobs.append((delay_ms, action))

    def run_all(self):
        for _, action in self.jobs:
            action()
        self.jobs.clear()


def _driver(alive_state, failures):
    wd = ShellWatchdog(on_failure=lambda: failures.append("notify"))
    drv = WatchdogDriver(
        watchdog=wd,
        poll_alive=lambda: alive_state["alive"],
        restart=lambda: (alive_state.setdefault("restarts", []).append(1), True)[1],
        schedule=_Sched(),
    )
    return wd, drv


def test_driver_death_restarts_then_notify_then_disarm():
    """BEHAVIORAL (#2): poll detects death -> restart attempts with the
    backoff ladder -> after MAX_RETRIES the 6th dead tick notifies ONCE
    -> the 7th disarms (bounded, never infinite)."""
    alive = {"alive": False}
    failures = []
    wd, drv = _driver(alive, failures)
    drv.start()
    restart_ticks = []
    for _ in range(MAX_RETRIES):
        t = drv.tick()
        assert t.action == "restart"
        restart_ticks.append(t.delay_ms)
    # Backoff ladder honoured through the driver's schedule().
    assert restart_ticks == [BACKOFF_BASE_MS * 2 ** i for i in range(MAX_RETRIES)]
    # Scheduled restarts actually fire the restart action.
    drv._schedule.run_all()
    assert len(alive["restarts"]) == MAX_RETRIES
    # Budget spent -> notify once (and the controller disarms itself:
    # active=false, so the driver goes quiet — never an infinite loop).
    t = drv.tick()
    assert t.action == "notify_fail"
    assert failures == ["notify"]
    assert wd.active is False
    t2 = drv.tick()
    assert t2.action == "none"
    t3 = drv.tick()
    assert t3.action == "none"


def test_driver_stop_disarms_no_resurrection():
    """BEHAVIORAL (#2 KILL-SWITCH): user stop -> driver.stop() -> dead
    polls do NOTHING (a stopped bot is never resurrected)."""
    alive = {"alive": False}
    failures = []
    wd, drv = _driver(alive, failures)
    drv.start()
    drv.stop()
    for _ in range(10):
        t = drv.tick()
        assert t.action == "none"
    assert "restarts" not in alive
    assert failures == []
    assert wd.state.state == WD_DISARMED


def test_driver_healthy_resets_ladder():
    """BEHAVIORAL (#2): a healthy poll resets the attempt counter —
    after a partial ladder + recovery, the next dead tick backs off
    from the base again."""
    alive = {"alive": False}
    failures = []
    wd, drv = _driver(alive, failures)
    drv.start()
    for _ in range(3):
        drv.tick()
    assert wd.state.attempt == 3
    alive["alive"] = True
    t = drv.tick()
    assert t.action == "wait" and wd.state.attempt == 0
    alive["alive"] = False
    t2 = drv.tick()
    assert t2.action == "restart" and t2.delay_ms == BACKOFF_BASE_MS


def test_driver_dead_binder_burns_no_budget():
    """BEHAVIORAL (#2): poll raising (binder dead / Shizuku gone) is
    treated as unobservable-alive — the restart budget is NOT burned
    by a broken watchdog channel."""
    failures = []
    wd = ShellWatchdog(on_failure=lambda: failures.append("notify"))

    def boom():
        raise RuntimeError("binder dead")

    drv = WatchdogDriver(watchdog=wd, poll_alive=boom,
                         restart=lambda: True, schedule=_Sched())
    drv.start()
    for _ in range(10):
        t = drv.tick()
        assert t.action == "wait"  # unobservable -> healthy path
    assert wd.state.attempt == 0
    assert failures == []


def test_kotlin_watchdog_driver_wired():
    """Kotlin probe: the real driver exists and CaptureService wires
    the ticker (poll -> onPoll -> restartHeadless with backoff), with
    paired teardown + kill-switch in onDestroy."""
    wsrc = kt("WatchdogRestart.kt")
    assert "class WatchdogDriver(" in wsrc
    for fn in ("fun tick():", "fun start()", "fun stop()"):
        assert fn in wsrc
    src = kt("CaptureService.kt")
    assert "WatchdogDriver(" in src
    # Ticker: poll on the interval + dispatch through the driver.
    assert "watchdogDriver.tick()" in src
    assert "postDelayed(this, POLL_INTERVAL_MS_G4)" in src
    assert "svc.pidAlive(packageName)" in src
    assert "svc.restartHeadless(packageName," in src
    # Kill-switch + teardown paired in onDestroy.
    m = re.search(r"override fun onDestroy\(\) \{(.*?)\n    \}", src, re.S)
    assert m
    body = m.group(1)
    assert "watchdogDriver.stop()" in body
    assert "watchdogHandler?.removeCallbacksAndMessages(null)" in body
    assert "watchdogThread?.quitSafely()" in body


# ------------------------------------------------- #3 exec exit code

def test_shell_exec_ok_truth_table():
    assert shell_exec_ok(0) is True       # `input` success (empty stdout)
    assert shell_exec_ok(1) is False      # command failed
    assert shell_exec_ok(-1) is False     # binder/call failed


def test_kotlin_exec_checked_wired():
    """Kotlin probe: AIDL carries execChecked; the UserService returns
    the exit code (-1 on failure); the gesture exec checks == 0
    (the old `exec(...) != null` was always true for a live binder)."""
    aidl = AIDL.read_text(encoding="utf-8")
    assert "int execChecked(in String[] argv);" in aidl
    sss = kt("ShizukuScreencapService.kt")
    assert "override fun execChecked(argv: Array<String>): Int" in sss
    assert "proc.waitFor()" in sss and "-1" in sss
    src = kt("CaptureService.kt")
    assert "svc.execChecked(cmd.toTypedArray()) == 0" in src
    assert "svc.exec(cmd.toTypedArray()) != null" not in src


# ------------------------------------------------- #4 per-gesture re-decision

def test_gesture_routing_truth_table():
    assert gesture_uses_a11y(True, True) is False   # shell carried it
    assert gesture_uses_a11y(True, False) is True   # exec failed -> a11y
    assert gesture_uses_a11y(False, True) is True   # decision says a11y
    assert gesture_uses_a11y(False, False) is True


def test_midrun_death_routes_next_tap_to_a11y():
    """BEHAVIORAL (#4): simulate a run where Shizuku dies mid-run —
    the per-gesture decision flips and the NEXT tap goes to a11y
    (the old fixed-at-loop-start shellInput dropped taps silently)."""
    shizuku_ready = {"ready": True}
    a11y_taps = []

    def decide():
        # mirror of inputDecision(auto, ready, a11y_on=True)
        return shizuku_ready["ready"]

    def tap(x, y):
        use_shell = decide()
        shell_result = use_shell and shizuku_ready["ready"]
        if not gesture_uses_a11y(use_shell, shell_result):
            return "shell"
        a11y_taps.append((x, y))
        return "a11y"

    assert tap(1, 1) == "shell"
    shizuku_ready["ready"] = False  # Shizuku dies mid-run
    assert tap(2, 2) == "a11y"
    assert a11y_taps == [(2, 2)]


def test_kotlin_per_gesture_decision():
    """Kotlin probe: the tapper/swiper closures call
    shellInputForGesture() per gesture (re-running inputDecision) and
    fall back to a11y on a failed shell exec — same gesture."""
    src = kt("CaptureService.kt")
    assert "fun shellInputForGesture(): ShellInput?" in src
    m = re.search(r"fun shellInputForGesture\(\): ShellInput\? \{(.*?)\n        \}",
                  src, re.S)
    assert m
    body = m.group(1)
    assert "inputDecision(" in body
    assert "ShizukuBridge.isReady(" in body
    assert "BotAccessibilityService.isEnabled(" in body
    # Tapper + swiper route through it with a11y fallback.
    tapper = re.search(r"tapper = \{ x, y ->(.*?)\n            \},", src, re.S)
    assert tapper and "shellInputForGesture()" in tapper.group(1)
    assert "sh.tap(x.toInt(), y.toInt())" in tapper.group(1)
    swiper = re.search(r"swiper = \{ x1, y1, x2, y2, ms ->(.*?)\n            \},",
                       src, re.S)
    assert swiper and "shellInputForGesture()" in swiper.group(1)
    # a11y monitor uses the live decision too (no stale shellActive).
    assert "shellInputForGesture() != null && screenOn" in src


# ------------------------------------------------- #5 restore-anim order

def test_anim_restore_plan_truth_table():
    assert anim_restore_plan(False, True) == ANIM_PERSIST  # binder dead
    assert anim_restore_plan(True, True) == ANIM_RESTORE   # binder alive
    assert anim_restore_plan(False, False) == ANIM_NONE    # nothing saved


def test_anim_saved_source_persisted_wins():
    """BEHAVIORAL (#5): after a binder-dead stop, the persisted scales
    win over the stuck-0 live capture on the next start (user values
    are never lost)."""
    persisted = ["0.5", "1", "0.25"]
    captured = ["0", "0", "0"]  # device still holds the stuck zeros
    assert anim_saved_source(persisted, captured) == persisted
    # No persistence -> fresh capture is used.
    assert anim_saved_source(None, captured) == captured
    assert anim_saved_source([], captured) == captured


def test_kotlin_restore_first_then_null():
    """Kotlin probe: restoreAnimations restores (or persists) BEFORE
    clearing savedAnimScales; the binder-dead path persists to prefs;
    the next start consumes the persisted scales (takePersisted*)."""
    src = kt("CaptureService.kt")
    m = re.search(r"private fun restoreAnimations\(\) \{(.*?)\n    \}", src, re.S)
    assert m
    body = m.group(1)
    # Binder check happens before any nulling; both paths clear.
    i_svc = body.index("val svc = shellService")
    first_null = body.index("savedAnimScales = null")
    assert i_svc < first_null
    assert "persistSavedAnimScales(saved)" in body
    assert "takePersistedAnimScales()" in src
    # The start path prefers the persisted scales.
    m2 = re.search(r"val persisted = takePersistedAnimScales\(\)(.*?)savedAnimScales = saved",
                   src, re.S)
    assert m2 and "parseSavedScales(" in m2.group(1)


# ------------------------------------------------- #6 LOW cleanups

def test_decide_crash_echoes_watchdog_flag():
    """#6: the param is no longer ignored — it is echoed as
    shell_side_restart (the restart executor is the driver, not the
    crash handler; auto_restart stays False)."""
    d1 = decide_crash(shizuku_watchdog=True)
    d0 = decide_crash(shizuku_watchdog=False)
    assert d1.shell_side_restart is True and d0.shell_side_restart is False
    assert d1.auto_restart is False and d0.auto_restart is False
    assert d1.log_and_notify is True and d1.relaunch_on_tap is True


def test_kotlin_low_fixes():
    ch = kt("CrashHandler.kt")
    assert "shellSideRestart = shizukuWatchdog," in ch
    si = kt("ShellInput.kt")
    assert "const val TAP_DURATION_MS_G4" not in si
    py = (ROOT / "core" / "shell_input.py").read_text(encoding="utf-8")
    # Midpoint-clamp dead code gone (the informational mx/my clamps
    # that were discarded with `_ =`). The tap clamp `cx, _ =` stays.
    assert "mx = " not in py and "my = " not in py
    assert "\n        _ = clamp_px(" not in py


# ------------------------------------------------- depth scan (gate fixes)

def _block_comment_depth(src):
    depth = 0
    i = 0
    n = len(src)
    while i < n:
        if src.startswith("/*", i):
            depth += 1
            i += 2
            continue
        if src.startswith("*/", i):
            depth -= 1
            i += 2
            continue
        i += 1
    return depth


def test_gatefix_kotlin_block_comments_balanced():
    for name in ("CaptureService.kt", "CrashHandler.kt",
                 "WatchdogRestart.kt", "ShellInput.kt",
                 "ShizukuScreencapService.kt"):
        depth = _block_comment_depth(kt(name))
        assert depth == 0, f"{name}: unbalanced block comments (depth {depth})"