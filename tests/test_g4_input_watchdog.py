"""G4 Shizuku S2+S3 tests (BLUEPRINT_V031 §3, §5 item 4).

Covers:
- S2 input command generation: `input tap X Y` / `input swipe
  x1 y1 x2 y2 duration` exact strings, jitter applied (tap offset,
  swipe duration randomized in range), coordinate clamping, screen-
  off guard.
- Animation scales: put 0 (three keys), get-before-restore, restore
  returns the SAVED values (never a hard 1.0 clobber), null/garbage
  -> 1.0 platform default.
- Input-method pref gating: auto (Shizuku ready -> input, not ready
  -> a11y), explicit input (a11y fallback when Shizuku dead
  mid-run), explicit accessibility (never shell), unknown -> auto.
- S3 watchdog backoff: sequence 1/2/4/8/16/32/60-cap, max retries,
  disarm after notify (bounded, never infinite), healthy reset.
- Headless restart command generation (am start-foreground-service
  + fallback am start-service), FGS-type decision (specialUse when
  no grant, mediaProjection when grant alive).
- Kotlin wiring probes: ShellInput.kt / WatchdogRestart.kt /
  ShizukuScreencapService.kt (S2/S3 methods) / CaptureService.kt
  (headless start + animation restore + watchdog arm/disarm) /
  manifest (specialUse FGS type + permission) / gen_strings keys.
- Depth scan of the new Kotlin files.

Python mirrors: core/shell_input.py (S2), core/watchdog_restart.py
(S3). Kotlin mirrors: ShellInput.kt, WatchdogRestart.kt,
ShizukuScreencapService.kt, CaptureService.kt.
"""
from __future__ import annotations

import random
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.shell_input import (  # noqa: E402
    ANIM_KEYS,
    IN_ACCESSIBILITY,
    IN_AUTO,
    IN_INPUT,
    TAP_DURATION_MS,
    ShellInput,
    animations_get_commands,
    animations_off_commands,
    animations_restore_commands,
    clamp_px,
    input_decision,
    input_method_pref,
    parse_saved_scales,
    screen_input_allowed,
    swipe_command,
    tap_command,
)
from core.watchdog_restart import (  # noqa: E402
    ACTION_HEADLESS,
    BACKOFF_BASE_MS,
    BACKOFF_CAP_MS,
    HEALTHY_AFTER_MS,
    MAX_RETRIES,
    POLL_INTERVAL_MS,
    WD_ARMED,
    WD_DISARMED,
    WD_FAILED,
    WD_RESTARTING,
    WdState,
    backoff_ms,
    backoff_sequence,
    fgs_type_decision,
    headless_fallback_components,
    headless_intent_components,
    healthy_reset_decision,
    watchdog_tick,
)

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
MANIFEST = ROOT / "android" / "app" / "src" / "main" / "AndroidManifest.xml"
STRINGS_EN = ROOT / "android" / "app" / "src" / "main" / "res" / "values" / "strings.xml"
AIDL = ROOT / "android" / "app" / "src" / "main" / "aidl" / "com" / "sqcocbot" / "app" / "IShellScreencap.aidl"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------- S2 command builders

def test_tap_command_exact():
    assert tap_command(540, 960) == ["input", "tap", "540", "960"]
    assert tap_command(0, 0) == ["input", "tap", "0", "0"]


def test_swipe_command_exact():
    assert swipe_command(100, 200, 300, 400, 250) == [
        "input", "swipe", "100", "200", "300", "400", "250"]
    # Negative duration clamps to 0 (shell input rejects < 0).
    assert swipe_command(1, 2, 3, 4, -5)[-1] == "0"


def test_tap_duration_constant():
    assert TAP_DURATION_MS == 60


def test_clamp_px():
    assert clamp_px(-10, 1080, 1920) == (0, 0)
    assert clamp_px(5000, 1080, 1920) == (1079, 1919)
    assert clamp_px(540, 1080, 1920) == (540, 540)


# ------------------------------------------------- S2 jitter + screen-off

class _Recorder:
    """Mock shell executor: records every argv list."""

    def __init__(self, ok=True):
        self.calls = []
        self.ok = ok

    def __call__(self, argv):
        self.calls.append(list(argv))
        return self.ok


def test_shell_input_tap_jitter_applied():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=6,
                    rng=random.Random(42))
    assert si.tap(540, 960) is True
    assert len(rec.calls) == 1
    cmd = rec.calls[0]
    assert cmd[:2] == ["input", "tap"]
    x, y = int(cmd[2]), int(cmd[3])
    # Jittered within ±6 of the requested center.
    assert abs(x - 540) <= 6 and abs(y - 960) <= 6
    # And the tap is NOT always the exact center (jitter is real).
    rec2 = _Recorder()
    si2 = ShellInput(rec2, 1080, 1920, jitter_px=6,
                     rng=random.Random(7))
    si2.tap(540, 960)
    c = rec2.calls[0]
    moved = int(c[2]) != 540 or int(c[3]) != 960
    assert moved


def test_shell_input_tap_jitter_off_is_exact():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0)
    si.tap(540, 960)
    assert rec.calls[0] == ["input", "tap", "540", "960"]


def test_shell_input_swipe_duration_in_range():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0,
                    swipe_min_ms=120, swipe_max_ms=380,
                    rng=random.Random(1))
    for _ in range(20):
        si.swipe(100, 200, 300, 400)  # duration None -> randomized
    durations = [int(c[-1]) for c in rec.calls]
    assert all(120 <= d <= 380 for d in durations)
    # Randomized: not all identical.
    assert len(set(durations)) > 1


def test_shell_input_swipe_explicit_duration_honored():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0,
                    swipe_min_ms=120, swipe_max_ms=380)
    si.swipe(100, 200, 300, 400, 250)
    assert rec.calls[0][-1] == "250"


def test_shell_input_clamps_coordinates():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0)
    si.tap(-50, -50)
    assert rec.calls[0] == ["input", "tap", "0", "0"]
    si.tap(5000, 5000)
    assert rec.calls[1] == ["input", "tap", "1079", "1919"]


def test_shell_input_screen_off_guard():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0,
                    screen_on_provider=lambda: False)
    assert si.tap(10, 10) is False
    assert si.swipe(1, 2, 3, 4) is False
    assert rec.calls == []  # nothing injected while screen off
    assert "Screen off" in si.last_reason


def test_shell_input_screen_on_allows():
    rec = _Recorder()
    si = ShellInput(rec, 1080, 1920, jitter_px=0,
                    screen_on_provider=lambda: True)
    assert si.tap(10, 10) is True
    assert len(rec.calls) == 1


def test_screen_input_allowed():
    assert screen_input_allowed(True) is True
    assert screen_input_allowed(False) is False


# ------------------------------------------------- S2 animation scales

def test_animations_off_commands():
    cmds = animations_off_commands()
    assert len(cmds) == 3
    for cmd, key in zip(cmds, ANIM_KEYS):
        assert cmd == ["settings", "put", "global", key, "0"]


def test_animations_get_commands():
    cmds = animations_get_commands()
    assert len(cmds) == 3
    for cmd, key in zip(cmds, ANIM_KEYS):
        assert cmd == ["settings", "get", "global", key]


def test_animations_restore_returns_saved_values():
    saved = ["0.5", "1", "0.25"]
    cmds = animations_restore_commands(saved)
    assert len(cmds) == 3
    for cmd, key, val in zip(cmds, ANIM_KEYS, saved):
        assert cmd == ["settings", "put", "global", key, val]
    # A non-zero saved scale is NOT clobbered to 1.0.
    assert cmds[0][-1] == "0.5"


def test_animations_restore_null_falls_back_to_one():
    # `settings get` prints "null" when unset -> platform default 1.0.
    saved = parse_saved_scales(["null", "1", "garbage"])
    assert saved == ["1", "1", "1"]
    cmds = animations_restore_commands(saved)
    assert all(c[-1] == "1" for c in cmds)


def test_parse_saved_scales_short_input():
    # Fewer lines than keys -> missing entries default to "1".
    assert parse_saved_scales(["0.5"]) == ["0.5", "1", "1"]
    assert parse_saved_scales([]) == ["1", "1", "1"]


def test_anim_key_set():
    assert ANIM_KEYS == ("window_animation_scale",
                         "transition_animation_scale",
                         "animator_animation_scale")


# ------------------------------------------------- S2 method pref gating

def test_input_method_pref_parse():
    assert input_method_pref(IN_AUTO) == IN_AUTO
    assert input_method_pref(IN_INPUT) == IN_INPUT
    assert input_method_pref(IN_ACCESSIBILITY) == IN_ACCESSIBILITY
    assert input_method_pref("turbo") == IN_AUTO
    assert input_method_pref("") == IN_AUTO
    assert input_method_pref(None) == IN_AUTO


def test_input_decision_auto_shizuku_ready_uses_input():
    d = input_decision(IN_AUTO, shizuku_ready=True, a11y_on=True)
    assert (d.use_shell, d.use_a11y) == (True, False)


def test_input_decision_auto_not_ready_uses_a11y():
    # The zero-dependency floor: a11y always works.
    d = input_decision(IN_AUTO, shizuku_ready=False, a11y_on=True)
    assert (d.use_shell, d.use_a11y) == (False, True)


def test_input_decision_explicit_input_falls_back_to_a11y():
    # Shizuku dies mid-run: explicit "input" must not drop taps.
    d = input_decision(IN_INPUT, shizuku_ready=False, a11y_on=True)
    assert (d.use_shell, d.use_a11y) == (False, True)
    # Shizuku ready: shell (the whole point — survives a11y-off kill).
    d2 = input_decision(IN_INPUT, shizuku_ready=True, a11y_on=False)
    assert (d2.use_shell, d2.use_a11y) == (True, False)


def test_input_decision_explicit_accessibility_never_shell():
    d = input_decision(IN_ACCESSIBILITY, shizuku_ready=True, a11y_on=True)
    assert (d.use_shell, d.use_a11y) == (False, True)


def test_input_decision_unknown_pref_is_auto():
    d = input_decision("bogus", shizuku_ready=True, a11y_on=True)
    assert d.use_shell is True  # auto + ready -> shell


# ------------------------------------------------- S3 backoff sequence

def test_backoff_sequence_exponential_capped():
    seq = backoff_sequence(8)
    assert seq == [1000, 2000, 4000, 8000, 16000, 32000, 60000, 60000]
    assert BACKOFF_BASE_MS == 1000 and BACKOFF_CAP_MS == 60000


def test_backoff_ms_clamps():
    assert backoff_ms(-3) == BACKOFF_BASE_MS
    assert backoff_ms(100) == BACKOFF_CAP_MS


def test_watchdog_initial_state_disarmed():
    st = WdState()
    assert st.state == WD_DISARMED
    # Not armed -> nothing happens even when dead.
    t = watchdog_tick(False, armed=False, state=st)
    assert t.action == "none"


def test_watchdog_healthy_resets():
    st = WdState(state=WD_ARMED)
    t = watchdog_tick(True, armed=True, state=st)
    assert t.action == "wait"
    assert st.attempt == 0 and st.state == WD_ARMED


def test_watchdog_restart_backoff_sequence():
    st = WdState(state=WD_ARMED)
    delays = []
    for _ in range(MAX_RETRIES):
        t = watchdog_tick(False, armed=True, state=st)
        assert t.action == "restart"
        delays.append(t.delay_ms)
    # Exponential ladder, first attempts.
    assert delays[:5] == [1000, 2000, 4000, 8000, 16000]
    assert st.attempt == MAX_RETRIES


def test_watchdog_max_retries_then_notify_then_disarm():
    st = WdState(state=WD_ARMED)
    for _ in range(MAX_RETRIES):
        watchdog_tick(False, armed=True, state=st)
    # Next dead tick: budget exhausted -> notify once.
    t = watchdog_tick(False, armed=True, state=st)
    assert t.action == "notify_fail"
    assert st.state == WD_FAILED and st.notified is True
    # And the one after: disarm (never an infinite loop).
    t2 = watchdog_tick(False, armed=True, state=st)
    assert t2.action == "disarm"
    assert st.state == WD_DISARMED


def test_watchdog_healthy_run_resets_backoff():
    st = WdState(state=WD_ARMED)
    for _ in range(3):
        watchdog_tick(False, armed=True, state=st)
    assert st.attempt == 3
    # A healthy run (service came back up) resets the ladder.
    watchdog_tick(True, armed=True, state=st)
    assert st.attempt == 0
    # Next kill backs off from 1s again.
    t = watchdog_tick(False, armed=True, state=st)
    assert t.delay_ms == BACKOFF_BASE_MS


def test_healthy_reset_decision():
    assert healthy_reset_decision(HEALTHY_AFTER_MS, attempt=2) is True
    assert healthy_reset_decision(HEALTHY_AFTER_MS - 1, attempt=2) is False
    assert healthy_reset_decision(HEALTHY_AFTER_MS, attempt=0) is False


def test_watchdog_poll_interval():
    assert POLL_INTERVAL_MS == 10_000


# ------------------------------------------------- S3 headless restart

def test_headless_intent_components():
    # H1b (BLUEPRINT_V032 §4): PRIMARY is now plain am start-service
    # (no fgsRequired) — the service self-promotes specialUse, so a
    # refused promotion can never detonate the FGS-timeout class.
    cmd = headless_intent_components()
    assert cmd == ["am", "start-service", "-n",
                   "com.sqcocbot.app/.CaptureService",
                   "--es", "action", ACTION_HEADLESS]
    assert ACTION_HEADLESS == "HEADLESS"


def test_headless_fallback_components():
    cmd = headless_fallback_components()
    # Last resort only (plain start refused): FGS family.
    assert cmd[1] == "start-foreground-service"
    assert cmd[-1] == ACTION_HEADLESS


def test_fgs_type_decision():
    # No grant (headless) -> specialUse (no time cap).
    assert fgs_type_decision(False) == "specialUse"
    # Grant alive (legal start path) -> mediaProjection.
    assert fgs_type_decision(True) == "mediaProjection"


# ------------------------------------------------- Kotlin wiring probes

def test_kotlin_shell_input_mirror():
    src = kt("ShellInput.kt")
    for const in ('IN_AUTO_G4 = "auto"', 'IN_INPUT_G4 = "input"',
                  'IN_ACCESSIBILITY_G4 = "accessibility"'):
        assert const in src
    # G4 gate fix #6: the dead TAP_DURATION_MS_G4 const DECLARATION is
    # gone (`input tap` takes no duration; it had no call site).
    assert "const val TAP_DURATION_MS_G4" not in src
    for fn in ("fun inputMethodPref(", "fun inputDecision(",
               "fun screenInputAllowed(", "fun clampPx(",
               "fun tapCommand(", "fun swipeCommand(",
               "fun animationsOffCommands(", "fun animationsGetCommands(",
               "fun animationsRestoreCommands(", "fun parseSavedScales(",
               "class ShellInput("):
        assert fn in src
    # Real `input` command strings.
    assert '"input", "tap"' in src
    assert '"input", "swipe"' in src
    # Animation keys (all three).
    for key in ANIM_KEYS:
        assert f'"{key}"' in src


def test_kotlin_watchdog_restart_mirror():
    src = kt("WatchdogRestart.kt")
    for const in ("BACKOFF_BASE_MS_G4 = 1000L", "BACKOFF_CAP_MS_G4 = 60000L",
                  "MAX_RETRIES_G4 = 5", "HEALTHY_AFTER_MS_G4 = 90_000L",
                  "POLL_INTERVAL_MS_G4 = 10_000L",
                  'ACTION_HEADLESS_G4 = "HEADLESS"',
                  'WD_ARMED_G4 = "armed"', 'WD_FAILED_G4 = "failed"',
                  'WD_DISARMED_G4 = "disarmed"'):
        assert const in src
    for fn in ("fun backoffMsG4(", "fun backoffSequenceG4(",
               "fun watchdogTickG4(", "fun healthyResetDecisionG4(",
               "fun fgsTypeDecisionG4(", "fun headlessIntentCommandG4(",
               "fun headlessFallbackCommandG4(", "class ShellWatchdog("):
        assert fn in src
    assert "start-foreground-service" in src and "start-service" in src
    assert "specialUse" in src and "mediaProjection" in src


def test_kotlin_capture_service_g4_wiring():
    src = kt("CaptureService.kt")
    # S2: input decision + shell input device + animation save/restore.
    assert "inputDecision(" in src
    assert "ShellInput(" in src
    assert "startShellInputIfEnabled()" in src
    assert "restoreAnimations()" in src
    assert "animationsOffCommands()" in src
    assert "animationsRestoreCommands(" in src
    assert "parseSavedScales(" in src
    # S3: watchdog driver arm/disarm paired (G4 gate fix #2: the
    # real poll driver replaced the arm-only stub) + headless start.
    assert "watchdogDriver.start()" in src and "watchdogDriver.stop()" in src
    assert "startHeadless()" in src
    assert "EXTRA_HEADLESS_G4" in src
    assert "postWatchdogFailedNotification(" in src
    assert "shizukuWatchdogActive" in src
    # Headless start requires Shizuku (no consent, screencap needed).
    assert 'return regrantAndStop()' in src
    # specialUse promotion for headless.
    assert "FOREGROUND_SERVICE_TYPE_SPECIAL_USE" in src
    # a11y monitor must not pause while shell input is active.
    assert "shellActive" in src


def test_manifest_g4_special_use():
    root = ET.parse(MANIFEST).getroot()
    src = MANIFEST.read_text(encoding="utf-8")
    # specialUse FGS permission + type on CaptureService.
    assert "FOREGROUND_SERVICE_SPECIAL_USE" in src
    app = root.find("application")
    NS = "{http://schemas.android.com/apk/res/android}"
    svc = None
    for s in app.findall("service"):
        if s.get(NS + "name") == ".CaptureService":
            svc = s
            break
    assert svc is not None
    types = svc.get(NS + "foregroundServiceType")
    assert "specialUse" in types and "mediaProjection" in types


def test_g4_strings_present():
    src = STRINGS_EN.read_text(encoding="utf-8")
    for key in ("g4_wd_title", "g4_wd_desc", "g4_wd_failed",
                "g4_input_title", "g4_input_desc", "g4_anim_note"):
        assert f'name="{key}"' in src, f"missing string {key}"


def test_aidl_g4_methods():
    src = AIDL.read_text(encoding="utf-8")
    assert "String exec(in String[] argv);" in src
    assert "boolean pidAlive(String pkg);" in src
    assert "String restartHeadless(String pkg, String service);" in src


# ------------------------------------------------- depth scan (G4)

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


def test_g4_kotlin_block_comments_balanced():
    for name in ("ShellInput.kt", "WatchdogRestart.kt"):
        depth = _block_comment_depth(kt(name))
        assert depth == 0, f"{name}: unbalanced block comments (depth {depth})"