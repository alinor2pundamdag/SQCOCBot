"""Shared plumbing for every feature step.

A FeatureStep is settings-gated (gate_path into the effective bot settings),
matcher-driven (templates come from ctx.templates, loaded from assets/ by the
caller), and device-injected (ctx.device). execute() enforces the gate so a
step can never act while its setting is off — tests assert zero taps then.
"""
from __future__ import annotations

from dataclasses import dataclass, field

from ..matcher import find_template, to_gray
from ..settings_schema import get_path


@dataclass
class StepResult:
    step: str
    status: str = "done"  # done | skipped | failed | not_found
    actions: list = field(default_factory=list)
    taps: int = 0
    detail: str = ""

    @property
    def ok(self) -> bool:
        return self.status == "done"


@dataclass
class StepContext:
    device: object
    settings: dict
    templates: dict = field(default_factory=dict)
    threshold: float = 0.8
    account: str | None = None
    village_profiles: object = None
    stats: object = None       # StatsBook | None
    checkpoint: object = None  # Checkpoint | None

    def get(self, path: str, default=None):
        return get_path(self.settings, path, default)

    def pref(self, name: str, default=False):
        prefs = self.settings.get("_prefs", {}) if isinstance(self.settings, dict) else {}
        return prefs.get(name, default)

    def find(self, name: str):
        """(found, x, y, score, w, h) for template `name` on a fresh screenshot."""
        tpl = self.templates.get(name)
        if tpl is None:
            return (False, -1, -1, -1.0, 0, 0)
        screen = self.device.screenshot()
        if screen is None:
            return (False, -1, -1, -1.0, 0, 0)
        found, x, y, score = find_template(screen, tpl, self.threshold)
        w = h = 0
        if found:
            try:
                g = to_gray(tpl)
                h, w = int(g.shape[0]), int(g.shape[1])
            except Exception:
                pass
        return (found, x, y, score, w, h)

    def tap_template(self, name: str, max_taps: int = 1) -> int:
        """Tap the template center until it disappears (or cap). Returns taps."""
        n = 0
        while n < max_taps:
            found, x, y, _s, w, h = self.find(name)
            if not found:
                break
            self.device.tap(x + w // 2, y + h // 2)
            n += 1
        return n

    def tap_if_present(self, name: str) -> int:
        return self.tap_template(name, 1)

    def record_stat(self, kind: str, **kw) -> None:
        if self.stats is not None:
            try:
                self.stats.record(kind, account=self.account, **kw)
            except Exception:
                pass


class FeatureStep:
    name = "step"
    gate_path: str | None = None  # dotted bot-settings path; None = always on

    def gate(self, ctx: StepContext) -> bool:
        if self.gate_path is None:
            return True
        return bool(ctx.get(self.gate_path, False))

    def run(self, ctx: StepContext) -> StepResult:
        raise NotImplementedError

    def execute(self, ctx: StepContext) -> StepResult:
        if not self.gate(ctx):
            return StepResult(self.name, "skipped",
                              detail=f"gate off: {self.gate_path}")
        return self.run(ctx)
