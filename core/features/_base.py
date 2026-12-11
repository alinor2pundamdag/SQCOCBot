"""Shared plumbing for every feature step.

A FeatureStep is settings-gated (gate_path into the effective bot settings),
matcher-driven (templates come from ctx.templates, loaded from assets/ by the
caller), and device-injected (ctx.device). execute() enforces the gate so a
step can never act while its setting is off — tests assert zero taps then.
"""
from __future__ import annotations

import logging
from dataclasses import dataclass, field

from ..matcher import find_template, to_gray
from ..settings_schema import get_path

log = logging.getLogger(__name__)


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
    ocr: object = None         # OcrReader | None (F3: OCR-second sensing)
    thresholds: dict = field(default_factory=dict)  # name -> calibrated threshold
    ocr_rects: dict = field(default_factory=dict)   # region name -> rect_norm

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
        # F3: calibrated per-template threshold wins over the global one.
        thr = float(self.thresholds.get(name, self.threshold))
        found, x, y, score = find_template(screen, tpl, thr)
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

    # -- F3 OCR-second sensing (template-first, OCR-second, guess-last) --
    def ocr_enabled(self) -> bool:
        return bool(self.pref("ocrOn", True)) and self.ocr is not None

    def ocr_lines(self, region: str | None = None):
        """OCR lines for the current frame, cropped to a calibrated
        region rect when one exists (full-screen fallback otherwise).
        Returns [] when OCR is gated off/unavailable (logged once by
        the reader) — callers then fall through to their guess path."""
        if not self.ocr_enabled():
            return []
        screen = self.device.screenshot()
        if screen is None:
            return []
        rect = self.ocr_rects.get(region) if region else None
        try:
            return self.ocr.read_lines(screen, rect)
        except Exception as exc:  # never crash a step on OCR
            log.warning("ocr read failed (%s): %s", region, exc)
            return []

    def ocr_amount(self, region: str | None = None) -> int | None:
        from ..ocr import first_amount
        return first_amount(self.ocr_lines(region))

    def ocr_duration(self, region: str | None = None) -> int | None:
        from ..ocr import first_duration
        return first_duration(self.ocr_lines(region))

    def ocr_percent(self, region: str | None = None) -> float | None:
        from ..ocr import first_percent
        return first_percent(self.ocr_lines(region))

    def ocr_count_pair(self, region: str | None = None):
        from ..ocr import first_count_pair
        return first_count_pair(self.ocr_lines(region))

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
