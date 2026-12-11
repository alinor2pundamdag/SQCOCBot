"""Matcher-driven bot loop: idle -> scan -> act -> verify.

Device input is injectable: any object with screenshot()/tap(x,y)/
swipe(x1,y1,x2,y2) works. Tests use MockDevice (no real taps).
"""
from __future__ import annotations

import enum
from dataclasses import dataclass, field
from typing import Callable

from .matcher import find_template


class State(enum.Enum):
    IDLE = "idle"
    SCAN = "scan"
    ACT = "act"
    VERIFY = "verify"
    DONE = "done"
    ERROR = "error"


@dataclass
class StepResult:
    template: str
    found: bool
    x: int = -1
    y: int = -1
    score: float = -1.0
    verified: bool = False


@dataclass
class MockDevice:
    """In-memory device for tests: serves a fixed screenshot, records input."""
    screen: object = None  # PIL.Image | np.ndarray | path
    taps: list = field(default_factory=list)
    swipes: list = field(default_factory=list)

    def screenshot(self):
        return self.screen

    def tap(self, x: int, y: int) -> None:
        self.taps.append((int(x), int(y)))

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 300) -> None:
        self.swipes.append((int(x1), int(y1), int(x2), int(y2), int(duration_ms)))


class BotLoop:
    """Scan templates in order; on hit, tap its center, then verify.

    templates: ordered mapping name -> template (path/PIL/ndarray).
    verify_gone: after acting, template should disappear (default True).
    actions: optional name -> callable(device, x, y, w, h) overriding tap.
    """

    def __init__(self, device, templates: dict, threshold: float = 0.8,
                 verify_gone: bool = True, actions: dict | None = None,
                 matcher: Callable = find_template, template_size: dict | None = None):
        self.device = device
        self.templates = dict(templates)
        self.threshold = threshold
        self.verify_gone = verify_gone
        self.actions = actions or {}
        self.matcher = matcher
        self.template_size = template_size or {}
        self.state = State.IDLE
        self.history: list[tuple[State, str]] = []
        self.results: list[StepResult] = []

    def _go(self, state: State, note: str = "") -> None:
        self.state = state
        self.history.append((state, note))

    def _size(self, name: str, tpl) -> tuple[int, int]:
        if name in self.template_size:
            return self.template_size[name]
        try:
            from .matcher import to_gray
            g = to_gray(tpl)
            return int(g.shape[1]), int(g.shape[0])
        except Exception:
            return 0, 0

    def run_once(self) -> StepResult | None:
        """One scan->act->verify pass over all templates. First hit wins."""
        self._go(State.SCAN)
        screen = self.device.screenshot()
        if screen is None:
            self._go(State.ERROR, "no screenshot")
            return None
        for name, tpl in self.templates.items():
            found, x, y, score = self.matcher(screen, tpl, self.threshold)
            if not found:
                self.results.append(StepResult(name, False, x, y, score))
                continue
            w, h = self._size(name, tpl)
            cx, cy = x + w // 2, y + h // 2
            self._go(State.ACT, name)
            act = self.actions.get(name)
            if act:
                act(self.device, cx, cy, w, h)
            else:
                self.device.tap(cx, cy)
            self._go(State.VERIFY, name)
            screen2 = self.device.screenshot()
            f2, *_ = self.matcher(screen2, tpl, self.threshold) \
                if screen2 is not None else (False, -1, -1, -1.0)
            verified = (not f2) if self.verify_gone else f2
            res = StepResult(name, True, x, y, score, verified)
            self.results.append(res)
            self._go(State.DONE if verified else State.ERROR,
                     f"{name} verified={verified}")
            return res
        self._go(State.IDLE, "nothing found")
        return None

    def run(self, max_cycles: int = 1) -> list[StepResult]:
        out = []
        for _ in range(max_cycles):
            r = self.run_once()
            if r is not None:
                out.append(r)
            self._go(State.IDLE, "cycle end")
        return out
