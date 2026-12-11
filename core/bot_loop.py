"""Matcher-driven bot loop: idle -> scan -> act -> verify.

Device input is injectable: any object with screenshot()/tap(x,y)/
swipe(x1,y1,x2,y2) works. Tests use MockDevice (no real taps).
"""
from __future__ import annotations

import enum
from dataclasses import dataclass
from typing import Callable

from .device import MockDevice  # re-exported: existing imports keep working
from .matcher import find_template
from .settings_map import merge_settings
from .settings_schema import get_path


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


class BotLoop:
    """Scan templates in order; on hit, tap its center, then verify.

    templates: ordered mapping name -> template (path/PIL/ndarray).
    verify_gone: after acting, template should disappear (default True).
    actions: optional name -> callable(device, x, y, w, h) overriding tap.
    """

    def __init__(self, device, templates: dict, threshold: float = 0.8,
                 verify_gone: bool = True, actions: dict | None = None,
                 matcher: Callable = find_template, template_size: dict | None = None,
                 settings_store=None, village_settings: dict | None = None,
                 gates: dict | None = None, village_profiles=None,
                 account: str | None = None):
        self.device = device
        self.settings_store = settings_store  # SettingsStore; re-read every step
        self.village_settings = village_settings  # static overrides (highest, legacy)
        # Phase B gate fix: per-village settings are loaded from VillageProfiles
        # on EVERY step (raw file, no defaults) so mid-run edits apply and the
        # loaded village's file wins over app prefs — no static dict.
        self.village_profiles = village_profiles  # VillageProfiles | None
        self.account = account  # currently loaded village account | None
        self.gates = gates or {}  # template name -> bot.json dotted path gating it
        self.effective_settings: dict = {}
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

    def _village_overlay(self) -> dict:
        """Per-step village settings: VillageProfiles raw file for the loaded
        account wins; static village_settings dict is the fallback."""
        if self.village_profiles is not None and self.account:
            try:
                return self.village_profiles.load_settings_raw(self.account)
            except Exception:
                return dict(self.village_settings or {})
        return dict(self.village_settings or {})

    def load_settings(self) -> dict:
        """Re-read settings files (no cross-step cache), merge prefs>village."""
        village = self._village_overlay()
        if self.settings_store is None:
            self.effective_settings = merge_settings({}, None, village)
        else:
            all_ = self.settings_store.reload_all()
            raw_app = self.settings_store.load_raw("app")  # unset prefs don't stomp bot.json
            self.effective_settings = merge_settings(all_["bot"], raw_app, village)
        return self.effective_settings

    def _gated_off(self, name: str) -> bool:
        path = self.gates.get(name)
        return bool(path) and not get_path(self.effective_settings, path, False)

    def run_once(self) -> StepResult | None:
        """One scan->act->verify pass over all templates. First hit wins."""
        self.load_settings()  # every step start: pick up mid-run edits
        self._go(State.SCAN)
        screen = self.device.screenshot()
        if screen is None:
            self._go(State.ERROR, "no screenshot")
            return None
        for name, tpl in self.templates.items():
            if self._gated_off(name):
                continue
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
