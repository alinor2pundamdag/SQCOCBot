"""G4 Shizuku S2 shell-input decisions (BLUEPRINT_V031 §3).

Pure logic mirrored 1:1 in Kotlin (ShellInput.kt). The key win:
`input tap/swipe` runs through the Shizuku UserService with the
shell uid's INJECT_EVENTS permission, so taps keep landing even
when MagicOS turned the AccessibilityService off after a kill
(REA §B.2 #2 — the a11y-off-after-kill path). The app stays 100%
functional WITHOUT Shizuku: every input method falls back to the
accessibility service (the G1-G3 behavior, untouched).

Jitter/delay risk-reduction (F4/F5) applies here too: offsets are
computed with the SAME Hardening/JitterDevice logic and handed to
`input` as plain pixel coordinates — the shell sees no randomness
of its own, the fingerprint story is identical to a11y injection.

Animations: while shell input is active the three animation scales
are set to 0 (taps land on the settled screen) and the PREVIOUS
values are restored when input mode ends (service disable/stop) —
never clobber a user's non-zero scales with a hard 1.0.
"""
from __future__ import annotations

import random
from dataclasses import dataclass
from typing import Callable, List, Optional, Sequence

# ------------------------------------------------- S2 input methods

IN_AUTO = "auto"
IN_INPUT = "input"
IN_ACCESSIBILITY = "accessibility"

# Screen-off guard (same rule as S1 screencap): `input` injected
# while the screen is off hits the Keyguard — require screen on.
INPUT_SCREEN_OFF_MSG = "Screen off — input paused"


def input_method_pref(raw: Optional[str]) -> str:
    """Honest pref parse: anything unknown/empty -> auto (never crash
    on a hand-edited settings file)."""
    if raw in (IN_AUTO, IN_INPUT, IN_ACCESSIBILITY):
        return raw
    return IN_AUTO


@dataclass
class InputDecision:
    use_shell: bool
    use_a11y: bool
    reason: str  # "" = keep; otherwise the statusText copy


def input_decision(pref: Optional[str], shizuku_ready: bool,
                   a11y_on: bool) -> InputDecision:
    """Resolve prefs.inputMethod into the input path to use.

    auto: shell input when Shizuku is ready, else accessibility
    (progressive enhancement — a11y is the zero-dependency floor).
    input: shell FIRST (the whole point: taps survive the OEM
    a11y-off kill); when Shizuku is not ready mid-run, fall back
    to accessibility instead of dropping taps.
    accessibility: a11y only (never shell).
    """
    method = input_method_pref(pref)
    if method == IN_ACCESSIBILITY:
        return InputDecision(False, True, "")
    if method == IN_INPUT:
        if shizuku_ready:
            return InputDecision(True, False, "")
        # Shizuku dead/absent mid-run: a11y fallback (never silent).
        return InputDecision(False, a11y_on, "")
    # auto: shell when ready, a11y otherwise.
    if shizuku_ready:
        return InputDecision(True, False, "")
    return InputDecision(False, True, "")


def screen_input_allowed(screen_on: bool) -> bool:
    """Screen-off guard: injected taps while the screen is off land
    on the Keyguard — skip while off (the existing ACTION_SCREEN_
    ON/OFF receiver feeds the flag, same as the S1 guard)."""
    return bool(screen_on)


# ------------------------------------------------- command builders

# `input` gesture durations (ms): tap ~60 (a11y parity), swipe
# randomized by the caller (JitterDevice range 120-380).
TAP_DURATION_MS = 60


def clamp_px(v: int, w: int, h: int) -> tuple[int, int]:
    """Clamp a coordinate into the display; negatives clamp to 0
    (shell `input` rejects negative coordinates)."""
    x = max(0, min(int(v), max(0, w - 1)))
    y = max(0, min(int(v), max(0, h - 1)))
    return x, y


def tap_command(x: int, y: int) -> List[str]:
    """`input tap X Y` (INJECT_EVENTS via shell uid)."""
    return ["input", "tap", str(int(x)), str(int(y))]


def swipe_command(x1: int, y1: int, x2: int, y2: int,
                  duration_ms: int) -> List[str]:
    """`input swipe x1 y1 x2 y2 duration` (duration >= 0)."""
    d = max(0, int(duration_ms))
    return ["input", "swipe", str(int(x1)), str(int(y1)),
            str(int(x2)), str(int(y2)), str(d)]


# ------------------------------------------------- animation scales

ANIM_KEYS = ("window_animation_scale", "transition_animation_scale",
             "animator_animation_scale")


def animations_off_commands() -> List[List[str]]:
    """`settings put global <key> 0` for all three animation scales."""
    return [["settings", "put", "global", k, "0"] for k in ANIM_KEYS]


def animations_get_commands() -> List[List[str]]:
    """`settings get global <key>` per scale — the values captured
    BEFORE the first disable, so restore returns the user's own
    values (never a hard 1.0 clobber)."""
    return [["settings", "get", "global", k] for k in ANIM_KEYS]


def animations_restore_commands(saved: Sequence[str]) -> List[List[str]]:
    """Restore the saved scales. An unparseable/missing saved value
    falls back to 1.0 (the platform default) so a botched capture
    still leaves the phone usable."""
    cmds: List[List[str]] = []
    for i, key in enumerate(ANIM_KEYS):
        val = saved[i] if i < len(saved) else ""
        cmds.append(["settings", "put", "global", key,
                     val if val.strip() else "1"])
    return cmds


def parse_saved_scales(stdout_lines: Sequence[str]) -> List[str]:
    """Parse `settings get global` output into restorable values.
    'null' (unset), garbage, or a non-float -> '1' (platform default).
    A real numeric scale (e.g. '0.5') is preserved verbatim."""
    out: List[str] = []
    for line in stdout_lines:
        s = (line or "").strip().lower()
        if not s or s == "null":
            out.append("1")
            continue
        try:
            float(s)
            out.append(s)
        except ValueError:
            out.append("1")
    while len(out) < len(ANIM_KEYS):
        out.append("1")
    return out[:len(ANIM_KEYS)]


# ------------------------------------- G4 gate-fix decisions (#3-#5)

def shell_exec_ok(exit_code: int) -> bool:
    """G4 fix #3: `input` success = exit code 0 (empty stdout is
    fine). The old `exec(...) != null` check was true for every live
    binder, so a FAILED tap reported success; the binder now returns
    the real exit code (-1 = call itself failed)."""
    return int(exit_code) == 0


def gesture_uses_a11y(use_shell: bool, shell_result: bool) -> bool:
    """G4 fix #4 (mirror of the CaptureService tapper/swiper routing):
    a11y carries the gesture when the per-gesture decision says no
    shell OR the shell exec failed — never a silent drop. The decision
    is re-evaluated per gesture, so a mid-run Shizuku death routes the
    NEXT tap to a11y (and a failed exec falls back on the SAME one)."""
    return (not use_shell) or (not shell_result)


def anim_saved_source(persisted: Optional[Sequence[str]],
                      captured: Sequence[str]) -> List[str]:
    """G4 fix #5: scales persisted by a previous stop whose binder was
    dead WIN over the live `settings get` capture — the device still
    holds the stuck 0.0 scales from that session, so capturing them
    would 'restore' zeros. Persisted entry (3 values) present -> use
    it; otherwise the fresh capture."""
    if persisted and len(persisted) == len(ANIM_KEYS):
        return [str(v) for v in persisted]
    return [str(v) for v in captured]


ANIM_RESTORE = "restore"   # binder alive: put the saved scales back
ANIM_PERSIST = "persist"   # binder dead: save them for the next start
ANIM_NONE = "none"         # nothing saved: nothing to do


def anim_restore_plan(binder_alive: bool, has_saved: bool) -> str:
    """G4 fix #5 (mirror of CaptureService.restoreAnimations): the old
    code nulled savedAnimScales BEFORE the binder check — a dead binder
    at stop lost the user's scales forever (stuck at 0). Restore-first-
    then-null when alive; persist for the next start when dead."""
    if not has_saved:
        return ANIM_NONE
    return ANIM_RESTORE if binder_alive else ANIM_PERSIST


# ------------------------------------------------- ShellInput (jitter)

class ShellInput:
    """Device-side input over the shell `input` command.

    Wraps an executor (the UserService binder in Kotlin; an injectable
    callable in tests) and applies the SAME F4/F5 jitter as the
    a11y path: tap center offset ±jitter_px, swipe duration randomized
    in [swipe_min_ms, swipe_max_ms] when the caller passes None
    (endpoints are clamped only — `input swipe` has no midpoint
    argument; the JitterDevice wrapper adds the swipe midpoint
    jitter). Coordinates are clamped to the display before the
    command is built (negative coords are rejected by `input`).

    screen_on gate: taps/swipes are DROPPED (logged reason) while the
    screen is off — the guard the a11y path gets from the monitor.
    """

    def __init__(self, exec_fn: Callable[[List[str]], bool],
                 width: int, height: int,
                 jitter_px: int = 6,
                 swipe_min_ms: int = 120, swipe_max_ms: int = 380,
                 rng: Optional[random.Random] = None,
                 screen_on_provider: Optional[Callable[[], bool]] = None):
        self.exec_fn = exec_fn
        self.width = max(1, int(width))
        self.height = max(1, int(height))
        self.jitter_px = max(0, int(jitter_px))
        self.swipe_min_ms, self.swipe_max_ms = _clamp_range(
            swipe_min_ms, swipe_max_ms)
        self.rng = rng or random.Random()
        self._screen_on_provider = screen_on_provider
        self.last_reason = ""

    def _screen_on(self) -> bool:
        if self._screen_on_provider is None:
            return True
        return bool(self._screen_on_provider())

    def tap(self, x: int, y: int) -> bool:
        if not self._screen_on():
            self.last_reason = INPUT_SCREEN_OFF_MSG
            return False
        dx, dy = _jitter_offset(self.rng, self.jitter_px)
        cx, _ = clamp_px(int(x) + dx, self.width, self.height)
        _, cy = clamp_px(int(y) + dy, self.width, self.height)
        cmd = tap_command(cx, cy)
        return self.exec_fn(cmd)

    def swipe(self, x1: int, y1: int, x2: int, y2: int,
              duration_ms: Optional[int] = None) -> bool:
        if not self._screen_on():
            self.last_reason = INPUT_SCREEN_OFF_MSG
            return False
        if duration_ms is None:
            duration_ms = _swipe_duration_ms(self.rng, self.swipe_min_ms,
                                             self.swipe_max_ms)
        # `input swipe` is a straight line between the endpoints —
        # there is no midpoint argument, so the clamp is endpoint-only
        # (jitter for swipes lives in the randomized duration and the
        # JitterDevice midpoint offset, not here). Mirrors ShellInput.kt.
        ax, ay = clamp_px(int(x1), self.width, self.height)
        bx, by = clamp_px(int(x2), self.width, self.height)
        cmd = swipe_command(ax, ay, bx, by, int(duration_ms))
        return self.exec_fn(cmd)


# ------------------------------------------- local helpers (mirror)

def _clamp_range(lo: int, hi: int) -> tuple[int, int]:
    lo = max(0, int(lo)); hi = max(0, int(hi))
    return (lo, hi) if lo <= hi else (hi, lo)


def _jitter_offset(rng: random.Random, jitter_px: int) -> tuple[int, int]:
    j = max(0, int(jitter_px))
    if j == 0:
        return (0, 0)
    return (rng.randint(-j, j), rng.randint(-j, j))


def _swipe_duration_ms(rng: random.Random, lo_ms: int, hi_ms: int) -> int:
    lo, hi = _clamp_range(lo_ms, hi_ms)
    return rng.randint(lo, hi)