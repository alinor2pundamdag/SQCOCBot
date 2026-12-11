"""Donations (checklist §3 #5) — gate: donate.on (default OFF, spending).

Serves clan-chat requests in donate.order direction (bottom_first = newest
at the bottom, swipe up between donations; top_first = oldest, swipe down),
bounded by donate.max_taps. Gem donations only when donate.gem_donations
is on (default OFF — never automatic gems).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class DonateStep(FeatureStep):
    name = "donate"
    gate_path = "donate.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        max_taps = int(ctx.get("donate.max_taps", 120) or 0)
        order = ctx.get("donate.order", "bottom_first")
        gem = bool(ctx.get("donate.gem_donations", False))
        # Open clan chat if its button is known.
        taps += ctx.tap_if_present("clan_chat_button")
        donated = 0
        while donated < max_taps:
            tpl = "gem_donate_button" if gem else "donate_button"
            n = ctx.tap_template(tpl, 1)
            if n == 0 and gem:  # fall back to a normal donate tap
                n = ctx.tap_template("donate_button", 1)
            if n == 0:
                break
            donated += n
            taps += n
            actions.append("donate" if not gem else "gem_donate")
            ctx.record_stat("donated", gem=gem)
            # Scroll chat toward the next request.
            if order == "bottom_first":
                ctx.device.swipe(400, 600, 400, 300, 250)
            else:
                ctx.device.swipe(400, 300, 400, 600, 250)
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"donated={donated}")
