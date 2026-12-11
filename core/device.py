"""Injectable device interface + MockDevice for tests.

Real devices (Android CaptureService/Accessibility, desktop ADB, ...) only
need screenshot()/tap()/swipe(); wait_for() is provided here on top of the
template matcher so every backend behaves the same in tests and on device.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Callable, Protocol

from .matcher import find_template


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
