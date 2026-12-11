"""Injectable device interface + MockDevice for tests.

Real devices (Android CaptureService/Accessibility, desktop ADB, ...) only
need screenshot()/tap()/swipe(); wait_for() is provided here on top of the
template matcher so every backend behaves the same in tests and on device.
"""
from __future__ import annotations

import logging
import random
from dataclasses import dataclass, field
from typing import Callable, Protocol

from .matcher import find_template

log = logging.getLogger(__name__)


# ---------------------------------------------------------------------------
# F5 risk-reduction (BLUEPRINT_V03 §9): tap jitter, variable stroke
# durations, randomized inter-step delays, stop-on-anomaly. Pure logic
# here (seeded RNG injectable for tests); Kotlin mirror is
# Hardening.kt (JitterDevice / AnomalyTracker / delayRangeMs).
# Honest scope: reduces the timing/position fingerprint only — it is
# NOT evasion and cannot guarantee no-ban (ToS risk remains, §9/§13).
# ---------------------------------------------------------------------------

def clamp_range(lo: int, hi: int) -> tuple[int, int]:
    """Inclusive (lo, hi) with lo<=hi; negatives clamp to 0."""
    lo = max(0, int(lo)); hi = max(0, int(hi))
    return (lo, hi) if lo <= hi else (hi, lo)


def jitter_offset(rng: random.Random, jitter_px: int) -> tuple[int, int]:
    """Uniform offset in [-jitter_px, +jitter_px] per axis; 0 = off."""
    j = max(0, int(jitter_px))
    if j == 0:
        return (0, 0)
    return (rng.randint(-j, j), rng.randint(-j, j))


def swipe_duration_ms(rng: random.Random, lo_ms: int, hi_ms: int) -> int:
    """Randomized swipe stroke duration in [lo, hi] (inclusive)."""
    lo, hi = clamp_range(lo_ms, hi_ms)
    return rng.randint(lo, hi)


def delay_ms(rng: random.Random, lo_ms: int, hi_ms: int) -> int:
    """Randomized inter-step delay in [lo, hi] (inclusive)."""
    lo, hi = clamp_range(lo_ms, hi_ms)
    return rng.randint(lo, hi)


class JitterDevice:
    """Device wrapper applying F5 jitter + variable swipe durations.

    tap(): center offset by uniform ±jitter_px (0 = exact center).
    swipe(): midpoint offset by ±jitter_px (endpoints untouched, so the
    gesture still lands where intended) and duration randomized in
    [swipe_min_ms, swipe_max_ms] when the caller passes duration_ms=None
    (the default); an explicit duration is honored as-is.
    screenshot()/wait_for() pass through untouched.
    """

    def __init__(self, inner, jitter_px: int = 6, swipe_min_ms: int = 120,
                 swipe_max_ms: int = 380, rng: random.Random | None = None):
        self.inner = inner
        self.jitter_px = max(0, int(jitter_px))
        self.swipe_min_ms, self.swipe_max_ms = clamp_range(swipe_min_ms, swipe_max_ms)
        self.rng = rng or random.Random()

    def screenshot(self):
        return self.inner.screenshot()

    def tap(self, x: int, y: int) -> None:
        dx, dy = jitter_offset(self.rng, self.jitter_px)
        self.inner.tap(int(x) + dx, int(y) + dy)

    def swipe(self, x1: int, y1: int, x2: int, y2: int,
              duration_ms: int | None = None) -> None:
        if duration_ms is None:
            duration_ms = swipe_duration_ms(self.rng, self.swipe_min_ms,
                                            self.swipe_max_ms)
        dx, dy = jitter_offset(self.rng, self.jitter_px)
        mx = (int(x1) + int(x2)) // 2 + dx
        my = (int(y1) + int(y2)) // 2 + dy
        # Two-segment path via the jittered midpoint when the device
        # supports it; fall back to a single straight swipe.
        mid = getattr(self.inner, "swipe_via", None)
        if callable(mid):
            mid(int(x1), int(y1), mx, my, int(x2), int(y2), int(duration_ms))
        else:
            self.inner.swipe(int(x1), int(y1), int(x2), int(y2), int(duration_ms))

    def wait_for(self, template, timeout_s: float = 5.0, threshold: float = 0.8):
        return self.inner.wait_for(template, timeout_s, threshold)


class AnomalyTracker:
    """Stop-on-anomaly (F5 §9): K consecutive unknown-screen scans ->
    pause + notify, never blind-tap.

    A scan is "unknown" when a step that ran reports status
    "not_found" (no template matched where the step expected one).
    Any other status (done/skipped/failed) resets the streak — a
    gate-off skip is not an anomaly. K=0 disables the tracker.
    """

    def __init__(self, k: int = 3):
        self.k = max(0, int(k))
        self.streak = 0

    def observe(self, status: str) -> bool:
        """Feed one step status; True when the anomaly threshold trips."""
        if self.k == 0:
            return False
        if status == "not_found":
            self.streak += 1
        else:
            self.streak = 0
        return self.streak >= self.k

    def reset(self) -> None:
        self.streak = 0


class Device(Protocol):
    def screenshot(self): ...
    def tap(self, x: int, y: int) -> None: ...
    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 300) -> None: ...
    def wait_for(self, template, timeout_s: float = 5.0): ...


def wait_for_template(device, template, timeout_s: float = 5.0,
                      threshold: float = 0.8, max_polls: int = 20):
    """Poll screenshot() until template appears. Returns (found,x,y,score)."""
    polls = max(1, min(max_polls, int(timeout_s / 0.5) + 1))
    for _ in range(polls):
        screen = device.screenshot()
        if screen is None or template is None:
            return (False, -1, -1, -1.0)
        found, x, y, score = find_template(screen, template, threshold)
        if found:
            return (True, x, y, score)
    return (False, -1, -1, -1.0)


@dataclass
class MockDevice:
    """In-memory device for tests: serves a fixed screenshot (or a queue of
    screens, one per screenshot() call), records every input.

    screens: if set, screenshot() pops the front while >1 remain, then keeps
    returning the last one. on_tap: optional callback(device, x, y) invoked
    after recording a tap (tests use it to mutate the screen, e.g. erase the
    tapped patch so bounded loops terminate like a real UI would).
    """
    screen: object = None
    screens: list = field(default_factory=list)
    taps: list = field(default_factory=list)
    swipes: list = field(default_factory=list)
    waits: list = field(default_factory=list)
    on_tap: Callable | None = None

    def screenshot(self):
        if self.screens:
            if len(self.screens) > 1:
                return self.screens.pop(0)
            return self.screens[0]
        return self.screen

    def tap(self, x: int, y: int) -> None:
        self.taps.append((int(x), int(y)))
        if self.on_tap is not None:
            self.on_tap(self, int(x), int(y))

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 300) -> None:
        self.swipes.append((int(x1), int(y1), int(x2), int(y2), int(duration_ms)))

    def wait_for(self, template, timeout_s: float = 5.0, threshold: float = 0.8):
        self.waits.append(float(timeout_s))
        return wait_for_template(self, template, timeout_s, threshold)


# ------------------------- H1a (BLUEPRINT_V032 §4): notif permission gate

NOTIF_ASK = "ask"
NOTIF_GRANTED = "granted"
NOTIF_OFF = "off"


def notif_permission_decision(api_level: int, granted: bool, asked_before: bool) -> str:
    """Pure decision for the POST_NOTIFICATIONS runtime request.

    A13+ (API 33) gates notifications behind a runtime permission; an
    unrequested permission is DENIED by default and every app
    notification is hidden (FGS, re-grant, crash, a11y-off — the
    entire G1-G5 safety net becomes invisible, REA cause #1).

    - api < 33            -> "granted" (no runtime gate exists).
    - granted             -> "granted" (nothing to do).
    - denied + asked once -> "off"     (never nag after a decline).
    - denied + never ask  -> "ask".

    Mirror: Hardening.notifPermissionDecision (Kotlin) +
    MainActivity requestNotificationPermission + Onboarding button.
    """
    if api_level < 33:
        return NOTIF_GRANTED
    if granted:
        return NOTIF_GRANTED
    if asked_before:
        return NOTIF_OFF
    return NOTIF_ASK
