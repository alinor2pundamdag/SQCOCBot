"""Hero equipment (checklist §3 #8) — gate: upgrades.on (equip group).

Equips the best owned gear/pet loadout per hero when the gear screen is
open: taps each hero's gear slot then the first available replacement.
Equipment upgrades are instant (ores, no builder) and bounded by
upgrades.settings.max_per_run like building upgrades.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class HeroGearStep(FeatureStep):
    name = "hero_gear"
    gate_path = "upgrades.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        taps += ctx.tap_if_present("hero_gear_button")
        if taps:
            actions.append("open_hero_gear")
        # F3 (OCR-second): ore balance read; logged for stats. The
        # swap taps stay template-driven (guess-last when unreadable).
        ore = ctx.ocr_amount("ore")
        if ore is not None:
            actions.append(f"ocr_ore={ore}")
            ctx.record_stat("ore_read", amount=ore)
        max_per_run = int(ctx.get("upgrades.settings.max_per_run", 3) or 0)
        swapped = 0
        while swapped < max_per_run:
            n = ctx.tap_template("gear_swap_button", 1)
            if n == 0:
                break
            taps += n
            c = ctx.tap_if_present("gear_confirm_button")
            taps += c
            swapped += 1
            actions.append("swap_gear")
            ctx.record_stat("gear_swapped")
            if c == 0:
                break
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"swapped={swapped}")
