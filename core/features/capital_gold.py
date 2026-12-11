"""Capital Gold upgrades (checklist §3 #16) — gate: capital_gold.on / prefs.

Spends Capital Gold on the clan's next upgrade (Capital Hall first when
configured). Default OFF: this is a spending step.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class CapitalGoldStep(FeatureStep):
    name = "capital_gold"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.get("capital_gold.on", False)
                    or ctx.get("capital_gold.upgrades", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        if ctx.get("capital_gold.target", "hall_first") == "hall_first":
            n = ctx.tap_if_present("capital_hall_upgrade_button")
            if n:
                taps += n
                actions.append("capital_hall_first")
        n = ctx.tap_if_present("capital_upgrade_button")
        if n:
            taps += n
            c = ctx.tap_if_present("capital_upgrade_confirm_button")
            taps += c
            actions.append("capital_gold_upgrade")
            ctx.record_stat("capital_gold_spent")
        return StepResult(self.name, "done", actions=actions, taps=taps)
