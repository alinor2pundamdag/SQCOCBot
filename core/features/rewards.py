"""Rewards: daily / star bonus / treasure hunt / free gift / graves (§3 #20).

Gates (app prefs, defaults per docs/SETTINGS_DEFAULTS.md): rwCollect,
rwDaily, rwFree (+ extras.shop_free_gift), rwGraves. Runs before/after
every task: claims what's available, closes leftover windows with their
own close button, always answers the rate prompt with "Never".
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class RewardsStep(FeatureStep):
    name = "rewards"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("rwCollect", False) or ctx.pref("rwDaily", False)
                    or ctx.pref("rwFree", False) or ctx.pref("rwGraves", False)
                    or ctx.get("extras.shop_free_gift", False)
                    or ctx.get("rewards.on", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        if ctx.pref("rwDaily", False):
            n = ctx.tap_template("daily_reward_button", 3)
            if n:
                taps += n
                actions.append("claim_daily")
                ctx.record_stat("daily_reward")
        if ctx.pref("rwCollect", False):
            n = ctx.tap_if_present("star_bonus_button")
            if n:
                taps += n
                actions.append("claim_star_bonus")
                ctx.record_stat("star_bonus")
            n = ctx.tap_template("treasure_hunt_button", 4)
            if n:
                taps += n
                actions.append("treasure_hunt")
        if ctx.pref("rwGraves", False):
            n = ctx.tap_template("grave_button", 5)
            if n:
                taps += n
                actions.append("clear_graves")
        if ctx.pref("rwFree", False) or ctx.get("extras.shop_free_gift", False):
            n = ctx.tap_if_present("shop_free_gift_button")
            if n:
                taps += n
                actions.append("claim_free_gift")
                ctx.record_stat("free_gift")
        # Rate prompt: always "Never".
        n = ctx.tap_if_present("rate_never_button")
        if n:
            taps += n
            actions.append("rate_never")
        # Leftover windows: close with their own close button.
        n = ctx.tap_template("popup_close", 3)
        if n:
            taps += n
            actions.append("close_leftover")
        return StepResult(self.name, "done", actions=actions, taps=taps)
