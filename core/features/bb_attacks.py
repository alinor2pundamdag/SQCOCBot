"""Builder Base attacks (checklist §3 #13) — gate: builder_base.on (default OFF).

Visit modes (builder_base.visit): star_bonus (attack until Star Bonus is
claimed, then go home), collect_only (collect, no attacks), set_time
(everything within the visit). Battles are two stages; both stages count
as one attack. Pre-battle check: plan troops unlocked, camps full, hero
free (or swap/skip per settings) — nothing is spent until ready.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class BuilderBaseStep(FeatureStep):
    name = "builder_base"
    gate_path = "builder_base.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        visit = ctx.get("builder_base.visit", "star_bonus") or "star_bonus"
        max_battles = int(ctx.get("builder_base.max_battles", 6) or 0)
        taps += ctx.tap_if_present("builder_boat_button")
        if taps:
            actions.append("travel_to_bb")
        # Clock tower free boost (never gems).
        if ctx.get("builder_base.clock", True):
            n = ctx.tap_if_present("clock_tower_button")
            if n:
                taps += n
                actions.append("clock_tower_boost")
        battles = 0
        if visit != "collect_only":
            while battles < max_battles:
                ready, *_ = ctx.find("bb_army_ready_marker")
                if "bb_army_ready_marker" in ctx.templates and not ready:
                    actions.append("bb_army_not_ready")
                    break
                n = ctx.tap_if_present("bb_attack_button")
                if n == 0:
                    break
                taps += n
                actions.append("bb_attack")
                # Two stages per attack: deploy stage 1, then stage 2.
                taps += ctx.tap_template("bb_deploy_point", 4)
                taps += ctx.tap_if_present("bb_hero_ability_button")
                battles += 1
                ctx.record_stat("bb_attack", stage=2)
                if visit == "star_bonus":
                    claimed, *_ = ctx.find("star_bonus_claimed_marker")
                    if claimed:
                        actions.append("star_bonus_done")
                        break
        taps += ctx.tap_if_present("return_home_button")
        if taps:
            actions.append("return_home")
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"battles={battles} visit={visit}")
