"""H4+H5+H6 tests (BLUEPRINT_V032 §4-§7).

H4 — the REAL S3 watchdog (shell-side):
- BEHAVIORAL: ShellWatchLoop (core mirror of the Shizuku-side loop)
  driven with a MOCK shell executor: dead polls -> restart x5 (backoff
  ladder 1s->60s cap) -> notify_fail -> loop exits (bounded, never
  infinite); disarm flag honored EVERY tick (user stop -> no restart,
  loop exits); healthy-reset gate (streak < threshold keeps the
  ladder); a raising pid_alive burns no budget; custom max_retries
  budget flows through watchdog_tick.
- Kotlin wiring probes: AIDL armWatchdog/disarmWatchdog, the loop in
  ShizukuScreencapService, CaptureService arm/disarm pairing,
  watchdogTickG4 maxRetries param, app-side driver demoted (KDoc).

H5 — hygiene:
- h3_allow_notif startActivity guarded x2 (Onboarding + Pages3):
  try/catch -> ACTION_APPLICATION_DETAILS_SETTINGS fallback ->
  manual-copy string (never a silent death).
- OemSteps: "Lock in recents" guide + "I did it" confirm
  (oemRecentsConfirmedH5 persisted flag).
- stale capture/watchdog thread quit on rebind + projection?.stop()
  on double-start (existing H2 #7 guards — structure probes).
- h3_allow_notif_manual + h5_* strings present x17 langs.

H6 — release:
- versionCode 5 / versionName 0.3.2 (test_f6_release has the probe;
  here: README v0.3.2 section + cert note, BUILD.md, FGS_TYPE_MATRIX).

Mirrors: core/watchdog_restart.py (ShellWatchLoop + watchdog_tick
max_retries). Kotlin mirrors: ShizukuScreencapService.kt,
WatchdogRestart.kt, CaptureService.kt, ui/Onboarding.kt, ui/Pages3.kt,
ui/OemSteps.kt.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.watchdog_restart import (  # noqa: E402
    BACKOFF_BASE_MS,
    BACKOFF_CAP_MS,
    MAX_RETRIES,
    POLL_INTERVAL_MS,
    HEALTHY_AFTER_MS,
    WD_ARMED,
    WD_DISARMED,
    WD_FAILED,
    ShellWatchLoop,
    watchdog_tick,
    WdState,
)

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
AIDL = ROOT / "android" / "app" / "src" / "main" / "aidl" / "com" / "sqcocbot" / "app" / "IShellScreencap.aidl"
RES = ROOT / "android" / "app" / "src" / "main" / "res"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------- H4: shell-side loop (behavioral)

class MockShell:
    """Mock shell executor for the loop: scripted pidof answers +
    restart recording + persisted disarm flag."""

    def __init__(self, alive_script=None, restart_ok=True, disarm=False):
        self.alive_script = list(alive_script or [])  # per-poll answers
        self.restart_ok = restart_ok
        self.disarm = disarm
        self.polls = 0
        self.restarts = 0
        self.slept = []

    def pid_alive(self, pkg):
        self.polls += 1
        if self.alive_script:
            return self.alive_script.pop(0)
        return True

    def restart(self, pkg, service):
        self.restarts += 1
        return self.restart_ok

    def disarm_flag(self):
        return self.disarm

    def sleep(self, ms):
        self.slept.append(ms)


def make_loop(mock, **kw):
    loop = ShellWatchLoop(
        "com.sqcocbot.app", ".CaptureService",
        pid_alive=mock.pid_alive, restart=mock.restart,
        disarm_flag=mock.disarm_flag, sleep=mock.sleep, **kw)
    loop.arm()
    return loop


def test_shell_loop_dead_polls_restart_x5_then_give_up():
    """BEHAVIORAL (H4): the app is dead the whole time -> exactly
    MAX_RETRIES restart attempts (one per dead tick, backoff ladder),
    then notify_fail -> loop EXITS (bounded, never infinite)."""
    mock = MockShell(alive_script=[False] * 10)
    loop = make_loop(mock)
    loop.run()
    assert mock.restarts == MAX_RETRIES, "restart budget must be exactly MAX_RETRIES"
    assert loop.polls == MAX_RETRIES + 1, "one dead poll per attempt + the give-up poll"
    assert loop.state.state == WD_FAILED
    assert not loop.armed, "budget spent -> loop disarmed"


def test_shell_loop_backoff_ladder_bounded():
    """Backoff delays follow 1s,2s,4s,8s,16s (capped at 60s) and the
    loop sleeps the interval between polls — nothing unbounded."""
    mock = MockShell(alive_script=[False] * 6)
    loop = make_loop(mock)
    loop.run()
    restart_slept = [d for d in mock.slept if d in (1000, 2000, 4000, 8000, 16000)]
    assert restart_slept[:5] == [1000, 2000, 4000, 8000, 16000]
    assert all(d <= BACKOFF_CAP_MS for d in mock.slept), "no delay above the cap"
    assert all(d <= BACKOFF_CAP_MS for d in restart_slept)
    # Interval polls happened between attempts.
    assert mock.slept.count(POLL_INTERVAL_MS) >= MAX_RETRIES


def test_shell_loop_disarm_flag_honored_every_tick():
    """KILL-SWITCH: the persisted disarm flag is checked EVERY tick —
    a user-stopped bot is never resurrected (no restart, loop exits
    on the very first tick even though the app looks dead)."""
    mock = MockShell(alive_script=[False] * 5, disarm=True)
    loop = make_loop(mock)
    loop.run()
    assert mock.restarts == 0, "disarm flag must block every restart"
    assert loop.polls == 0, "flag checked BEFORE the pid poll"
    assert not loop.armed
    assert loop.state.state == WD_DISARMED


def test_shell_loop_disarm_mid_run():
    """Disarm flips mid-loop (user stops while the bot was dead): the
    loop exits at the next tick boundary without further restarts."""
    mock = MockShell(alive_script=[False, False, True])
    loop = make_loop(mock)

    # First run: 2 dead polls -> 2 restarts, then the flag flips.
    def flip_after(n):
        def disarm():
            return mock.polls > n
        return disarm

    mock.disarm_flag = flip_after(2)
    loop2 = ShellWatchLoop(
        "com.sqcocbot.app", ".CaptureService",
        pid_alive=mock.pid_alive, restart=mock.restart,
        disarm_flag=mock.disarm_flag, sleep=mock.sleep, max_polls=4)
    loop2.arm()
    loop2.run()
    assert mock.restarts == 2, "exactly the pre-disarm dead polls restarted"
    assert not loop2.armed


def test_shell_loop_healthy_poll_resets_ladder():
    """Alive after restarts -> ladder resets (next kill backs off from
    1s); with the streak gate a QUICK kill/restart keeps the ladder."""
    # Healthy from the start: no restarts at all (bounded by the cap).
    mock = MockShell(alive_script=[True] * 3)
    loop = make_loop(mock, max_polls=3)
    loop.run()
    assert mock.restarts == 0
    assert loop.state.attempt == 0

    # Dead x2 (ladder at 2) -> alive but streak < HEALTHY_AFTER_MS:
    # the ladder must NOT reset (healthy-wait). Streak = polls *
    # interval (90s / 10s = 9 polls needed to reset).
    mock2 = MockShell(alive_script=[False, False, True])
    loop2 = make_loop(mock2, interval_ms=10_000, max_polls=3)
    loop2.run()
    # 2 dead polls -> 2 restarts; 3rd poll alive but streak 10s < 90s
    # -> healthy-wait (no reset) and the cap ends the loop.
    assert mock2.restarts == 2
    assert loop2.state.attempt == 2, "ladder kept during healthy-wait"


def test_shell_loop_healthy_reset_after_long_streak():
    """After HEALTHY_AFTER_MS of continuous aliveness the attempt
    counter resets (a kill after a healthy run backs off from 1s)."""
    mock = MockShell(alive_script=[False, False] + [True] * 20)
    loop = make_loop(mock, interval_ms=10_000, max_polls=12)
    loop.run()
    # 2 dead polls -> 2 restarts; then alive polls accumulate the
    # streak; once >= HEALTHY_AFTER_MS (9 polls at 10s) the next tick
    # resets the ladder.
    assert mock.restarts == 2
    assert loop.state.attempt == 0, "healthy streak must reset the ladder"
    assert loop.state.state == WD_ARMED


def test_shell_loop_raising_pid_burns_no_budget():
    """A raising pid_alive (dead binder / shell hiccup) is an
    unobservable state: keep polling, burn no restart budget (the
    exception skips watchdog_tick entirely, so attempt stays 0)."""
    calls = {"n": 0}

    def flaky_pid(pkg):
        calls["n"] += 1
        if calls["n"] <= 3:
            raise RuntimeError("binder dead")
        return True  # unobservable phase resolves to healthy

    mock = MockShell()
    mock.pid_alive = flaky_pid
    # Bound the loop via the disarm flag once the raising phase passed.
    mock.disarm_flag = lambda: calls["n"] > 4
    loop = ShellWatchLoop(
        "com.sqcocbot.app", ".CaptureService",
        pid_alive=mock.pid_alive, restart=mock.restart,
        disarm_flag=mock.disarm_flag, sleep=mock.sleep)
    loop.arm()
    loop.run()
    assert calls["n"] >= 4
    assert mock.restarts == 0, "unobservable (raising) polls must burn no budget"
    assert loop.state.attempt == 0, "raising polls must not touch the ladder"


def test_shell_loop_custom_budget():
    """max_retries flows through watchdog_tick (the shell loop passes
    its own budget; the pure decision honors it)."""
    mock = MockShell(alive_script=[False] * 5)
    loop = make_loop(mock, max_retries=2)
    loop.run()
    assert mock.restarts == 2
    assert loop.state.state == WD_FAILED


def test_watchdog_tick_max_retries_param():
    """Pure decision: custom budget (default stays MAX_RETRIES)."""
    st = WdState()
    # Default budget: 5 restarts then notify_fail.
    for _ in range(MAX_RETRIES):
        t = watchdog_tick(False, True, st)
        assert t.action == "restart"
    t = watchdog_tick(False, True, st)
    assert t.action == "notify_fail"
    # Custom budget: 2 restarts then notify_fail.
    st2 = WdState()
    assert watchdog_tick(False, True, st2, max_retries=2).action == "restart"
    assert watchdog_tick(False, True, st2, max_retries=2).action == "restart"
    assert watchdog_tick(False, True, st2, max_retries=2).action == "notify_fail"


# ------------------------------------------------- H4: Kotlin wiring probes

def test_aidl_h4_methods():
    src = AIDL.read_text(encoding="utf-8")
    assert "void armWatchdog(String pkg, String service);" in src
    assert "void disarmWatchdog();" in src


def test_kotlin_shell_watch_loop_present():
    src = kt("ShizukuScreencapService.kt")
    assert "class ShellWatchLoop" in src
    assert "override fun armWatchdog(pkg: String, service: String)" in src
    assert "override fun disarmWatchdog()" in src
    # The loop checks the persisted disarm flag EVERY tick.
    assert "disarmFlag()" in src
    # Bounded ladder constants reused from the shared module.
    assert "MAX_RETRIES_G4" in src and "POLL_INTERVAL_MS_G4" in src
    # Am start-service family primary (H1b), FGS family last resort.
    assert '"am", "start-service"' in src
    assert "DISARM_FILE_G4" in src


def test_kotlin_capture_service_arms_and_disarms_shell_loop():
    src = kt("CaptureService.kt")
    assert "shellService?.armWatchdog(packageName" in src
    assert "shellService?.disarmWatchdog()" in src
    # Pairing: arm in startWatchdogIfEnabled, disarm in onDestroy.
    i_arm = src.index("shellService?.armWatchdog(")
    i_start = src.index("private fun startWatchdogIfEnabled()")
    assert i_arm > i_start, "armWatchdog lives inside startWatchdogIfEnabled"
    i_disarm = src.index("shellService?.disarmWatchdog()")
    i_destroy = src.index("override fun onDestroy()")
    assert i_disarm > i_destroy, "disarmWatchdog lives inside onDestroy"


def test_kotlin_watchdog_tick_max_retries_param():
    src = kt("WatchdogRestart.kt")
    assert "maxRetries: Int = MAX_RETRIES_G4" in src
    assert "state.attempt >= maxRetries" in src


def test_kotlin_app_side_driver_demoted_kdoc():
    """H4 honesty: the app-side driver KDoc says it is the fallback +
    status mirror, and the REAL loop is the shell side."""
    src = kt("WatchdogRestart.kt")
    assert "SHELL-SIDE loop" in src or "shell-side loop" in src
    assert "status mirror" in src
    cap = kt("CaptureService.kt")
    assert "DEMOTED to status mirror" in cap


# ------------------------------------------------- H5: hygiene probes

def test_h5_notif_settings_guarded_onboarding():
    src = kt("ui/Onboarding.kt")
    assert "ACTION_APP_NOTIFICATION_SETTINGS" in src
    assert "ACTION_APPLICATION_DETAILS_SETTINGS" in src, "fallback missing"
    assert "h3_allow_notif_manual" in src, "manual-copy fallback missing"
    # The guard wraps the notification-settings startActivity.
    i_guard = src.index("try {")
    i_notif = src.index("ACTION_APP_NOTIFICATION_SETTINGS")
    assert i_guard < i_notif


def test_h5_notif_settings_guarded_pages3():
    src = kt("ui/Pages3.kt")
    assert "ACTION_APP_NOTIFICATION_SETTINGS" in src
    assert "ACTION_APPLICATION_DETAILS_SETTINGS" in src, "fallback missing"
    assert "h3_allow_notif_manual" in src, "manual-copy fallback missing"
    i_guard = src.index("try {")
    i_notif = src.index("ACTION_APP_NOTIFICATION_SETTINGS")
    assert i_guard < i_notif


def test_h5_oem_recents_lock_and_confirm():
    src = kt("ui/OemSteps.kt")
    assert "h5_lock_recents" in src
    assert "h5_lock_recents_done" in src, '"I did it" confirm missing'
    assert "oemRecentsConfirmedH5" in src, "persisted confirm flag missing"
    # Guide shows while unconfirmed; confirm button after.
    assert "oemRecentsConfirmed(ctx)" in src


def test_h5_stale_threads_quit_on_rebind():
    """Existing H2 #7 guards (structure probes — H5 verification)."""
    src = kt("CaptureService.kt")
    # capture thread: quit stale before re-create (startScreencapLoop).
    i_stop = src.index("private fun stopScreencapLoop()")
    seg = src[i_stop:i_stop + 400]
    assert "quitSafely()" in seg
    # watchdog thread: quit stale before re-create.
    i_wd = src.index("private fun startWatchdogIfEnabled()")
    seg_wd = src[i_wd:i_wd + 1200]
    assert "watchdogThread?.quitSafely()" in seg_wd


def test_h5_projection_stop_on_double_start():
    """Existing H2 #7 guard: projection?.stop() before re-getMedia-
    Projection on double-start (structure probe)."""
    src = kt("CaptureService.kt")
    i_stop = src.index("projection?.stop()")
    i_get = src.index("mpm.getMediaProjection(")
    assert i_stop < i_get, "old projection must be stopped before re-grant"


def test_h5_strings_present_all_langs():
    en = (RES / "values" / "strings.xml").read_text(encoding="utf-8")
    for key in ("h3_allow_notif_manual", "h5_lock_recents",
                "h5_lock_recents_desc", "h5_lock_recents_manual",
                "h5_lock_recents_done", "h5_lock_recents_done_info"):
        assert f'name="{key}"' in en, f"missing string {key}"
    # 17 langs generated.
    langs = [p for p in RES.iterdir() if p.is_dir() and p.name.startswith("values-")]
    assert len(langs) == 16  # + en = 17
    for d in langs:
        s = (d / "strings.xml").read_text(encoding="utf-8")
        assert 'name="h5_lock_recents"' in s, f"{d.name} missing h5 keys"


# ------------------------------------------------- H6: release probes

def test_h6_readme_v032_section():
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    assert "**v0.3.2**" in readme
    assert "Crash-report export" in readme or "crash-report export" in readme
    assert "Share" in readme, "share usage missing"
    assert "1E:51:2E:12" in readme, "cert fingerprint missing"
    assert "IN PLACE" in readme


def test_h6_build_md_v032():
    build = (ROOT / "docs" / "BUILD.md").read_text(encoding="utf-8")
    assert "**0.3.2**" in build
    assert "versionCode 5" in build
    assert "1E:51:2E:12" in build


def test_h6_fgs_type_matrix_doc():
    doc = (ROOT / "docs" / "FGS_TYPE_MATRIX.md").read_text(encoding="utf-8")
    assert "am start-foreground-service" in doc
    assert "am start-service" in doc
    assert "specialUse" in doc
    assert "Force stop" in doc or "force-stop" in doc


def test_h6_no_simplicitybot_shipped():
    """Brand scrub: zero 'simplicitybot' in SHIPPED code (android/,
    core/, tools/, assets/) — tests may reference the brand in guard
    assertions (existing convention, e.g. test_design_system)."""
    hits = []
    for base in ("android", "core", "tools", "assets"):
        for p in (ROOT / base).rglob("*"):
            if p.is_file() and p.suffix in (".kt", ".py", ".xml", ".json", ".md"):
                try:
                    if "simplicitybot" in p.read_text(encoding="utf-8", errors="ignore").lower():
                        hits.append(str(p.relative_to(ROOT)))
                except Exception:
                    pass
    assert not hits, f"simplicitybot leaks: {hits}"