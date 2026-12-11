"""Forge claim/craft + Capital give (checklist §3 #17).

Gates (app prefs, all default OFF): cpForgeClaim (collect finished
Capital Gold), cpForgeCraft (turn spare resources into Capital Gold when
storages are almost full — never gems), cpContrib (contribute Capital
Gold to the clan's current upgrade).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class ForgeStep(FeatureStep):
    name = "forge"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("cpForgeClaim", False) or ctx.pref("cpForgeCraft", False)
                    or ctx.pref("cpContrib", False)
                    or ctx.get("forge.on", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        taps += ctx.tap_if_present("forge_button")
        if taps:
            actions.append("open_forge")
        if ctx.pref("cpForgeClaim", False):
            n = ctx.tap_template("forge_claim_button", 5)
            if n:
                taps += n
                actions.append("claim_forge")
                ctx.record_stat("forge_claimed", taps=n)
        if ctx.pref("cpForgeCraft", False):
            # Only craft when the "storages almost full" marker is visible.
            full, *_ = ctx.find("storages_almost_full_marker")
            if full or "storages_almost_full_marker" not in ctx.templates:
                n = ctx.tap_if_present("forge_craft_button")
                if n:
                    taps += n
                    c = ctx.tap_if_present("forge_craft_confirm_button")
                    taps += c
                    actions.append("craft_capital_gold")
                    ctx.record_stat("forge_crafted")
        if ctx.pref("cpContrib", False):
            n = ctx.tap_if_present("capital_contribute_button")
            if n:
                taps += n
                c = ctx.tap_if_present("capital_contribute_confirm_button")
                taps += c
                actions.append("contribute_capital_gold")
                ctx.record_stat("capital_contributed")
        return StepResult(self.name, "done", actions=actions, taps=taps)
