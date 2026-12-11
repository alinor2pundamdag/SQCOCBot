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
        # F3 (OCR-second): capital gold balance read before spending;
        # a zero/unreadable balance still falls through to the
        # template taps (guess-last), but a positive read is logged.
        gold = ctx.ocr_amount("capital_gold")
        if gold is not None:
            actions.append(f"ocr_capital_gold={gold}")
            ctx.record_stat("capital_gold_read", amount=gold)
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
