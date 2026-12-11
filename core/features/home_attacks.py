"""Home attacks / Farming (checklist §3 #9) — gate: attacks.on (default OFF).

Searches for a base (Next button), then deploys the selected strategy:
- drag/edrag: general strategies — deploy troops from the edge points.
- recorded: replays an attack plan (see attack_record.AttackPlan).
Battle end rules live in battle_conditions (early-end checks are applied
by the caller between deploy phases via BattleConditionsStep).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult

STRATEGIES = ("drag", "edrag", "recorded", "general")


class HomeAttacksStep(FeatureStep):
    name = "attacks"
    gate_path = "attacks.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        per_turn = int(ctx.get("attacks.per_turn", 1) or 0)
        strategy = ctx.get("attacks.strategy", "drag") or "drag"
        taps += ctx.tap_if_present("battle_button")
        if taps:
            actions.append("open_battle")
        taps += ctx.tap_if_present("find_match_button")
        if taps:
            actions.append("find_match")
        # F3 (OCR-second): loot on the search screen. When a minimum
        # loot target is configured and OCR reads below it, skip this
        # base (next) instead of deploying blind. Unreadable -> deploy
        # as before (guess-last, logged).
        loot = ctx.ocr_amount("loot")
        if loot is not None:
            actions.append(f"ocr_loot={loot}")
            ctx.record_stat("loot_read", amount=loot)
            target = int(ctx.get("attacks.min_loot", 0) or 0)
            if target and loot < target:
                actions.append("skip_low_loot")
                return StepResult(self.name, "done", actions=actions, taps=taps,
                                  detail=f"loot={loot} below min_loot={target}")
        attacks = 0
        while attacks < per_turn:
            n = ctx.tap_if_present("attack_button")
            if n == 0:
                break
            taps += n
            actions.append("start_attack")
            if strategy == "recorded":
                deployed = self._replay_recorded(ctx)
            else:
                deployed = self._deploy_general(ctx, strategy)
            taps += deployed
            attacks += 1
            ctx.record_stat("home_attack", strategy=strategy)
            # Back home between attacks when the home marker returns.
            ctx.tap_if_present("return_home_button")
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"attacks={attacks} strategy={strategy}")

    def _deploy_general(self, ctx: StepContext, strategy: str) -> int:
        taps = 0
        for tpl in ("deploy_point_left", "deploy_point_right", "deploy_point_top"):
            taps += ctx.tap_template(tpl, 3)
            actions_note = f"deploy:{strategy}:{tpl}"
            ctx.record_stat("deploy", note=actions_note)
        # Spells/heroes when their buttons are present.
        taps += ctx.tap_if_present("spell_button")
        taps += ctx.tap_if_present("hero_ability_button")
        return taps

    def _replay_recorded(self, ctx: StepContext) -> int:
        plan = ctx.settings.get("_attack_plan") if isinstance(ctx.settings, dict) else None
        if plan is None:
            return 0
        taps = 0
        for action in getattr(plan, "actions", []):
            kind = action.get("kind", "tap")
            if kind == "tap":
                ctx.device.tap(int(action.get("x", 0)), int(action.get("y", 0)))
                taps += 1
            elif kind == "swipe":
                ctx.device.swipe(int(action.get("x1", 0)), int(action.get("y1", 0)),
                                 int(action.get("x2", 0)), int(action.get("y2", 0)),
                                 int(action.get("duration_ms", 300)))
        return taps
