"""Collect resources (checklist §3 #2) — gate: collect.on (default ON)."""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult

COLLECTORS = ("collector_gold", "collector_elixir", "collector_dark", "loot_cart")


class CollectStep(FeatureStep):
    name = "collect"
    gate_path = "collect.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        # F3 verify (template-first): OCR the resource counters when
        # available; the value is recorded for stats, taps stay
        # template-driven (FULL* tap-only group).
        res = ctx.ocr_amount("resources")
        if res is not None:
            actions.append(f"ocr_resources={res}")
            ctx.record_stat("resources_read", amount=res)
        for tpl_name in COLLECTORS:
            if tpl_name not in ctx.templates:
                continue
            n = ctx.tap_template(tpl_name, 10)
            if n:
                taps += n
                actions.append(f"collect:{tpl_name}x{n}")
                ctx.record_stat("collect", collector=tpl_name, taps=n)
        return StepResult(self.name, "done", actions=actions, taps=taps)
