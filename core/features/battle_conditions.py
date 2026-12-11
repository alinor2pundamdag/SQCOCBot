"""Battle conditions / speed / end rules (checklist §3 #12).

Early-end rules (a_end*): end the battle when the loot target is reached,
when no troops are left, or after 3 stars. Fast-forward (spd_ff) is tapped
when the game offers it. Ranked battles never use early-end (rk_full).
Conditions are read from settings each call (no cache).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


def should_end_battle(ctx: StepContext, *, loot_gained: int = 0,
                      troops_left: int = 1, stars: int = 0,
                      ranked: bool = False) -> bool:
    if ranked:
        return False  # ranked always plays to the end
    target = ctx.get("attacks.end_loot_target", 0) or 0
    if target and loot_gained >= int(target):
        return True
    if ctx.get("attacks.end_when_no_troops", False) and troops_left <= 0:
        return True
    if ctx.get("attacks.end_after_3stars", False) and stars >= 3:
        return True
    return False


class BattleConditionsStep(FeatureStep):
    name = "battle_conditions"
    gate_path = None  # always evaluated; acts only when a rule fires

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        if ctx.pref("bbFF", False) or ctx.get("attacks.fast_forward", False):
            n = ctx.tap_if_present("fast_forward_button")
            if n:
                taps += n
                actions.append("fast_forward")
        # F3 (OCR-second): battle timer read fills troops/loot state
        # when the caller did not supply counters (guess-last).
        state = ctx.settings.get("_battle_state", {}) if isinstance(ctx.settings, dict) else {}
        if not state:
            secs = ctx.ocr_duration("battle_timer")
            if secs is not None:
                actions.append(f"ocr_battle_timer_s={secs}")
                state = {"loot_gained": 0, "troops_left": 1, "stars": 0,
                         "ranked": False, "_ocr_timer_s": secs}
        # End-battle button is only tapped when a condition holds; the
        # caller supplies live counters via settings._battle_state.
        if should_end_battle(ctx, loot_gained=int(state.get("loot_gained", 0)),
                             troops_left=int(state.get("troops_left", 1)),
                             stars=int(state.get("stars", 0)),
                             ranked=bool(state.get("ranked", False))):
            n = ctx.tap_if_present("end_battle_button")
            if n:
                taps += n
                actions.append("end_battle_early")
        return StepResult(self.name, "done", actions=actions, taps=taps)
