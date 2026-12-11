"""Multi-village rotation (checklist §3 #19) — gate: villages.on / prefs.mvOn.

Turn loop over village profiles: plays each account for villages.turns
turns (rule "turns") or until the timer expires (rule "timer"), in
villages.order. Account switching itself is done by the host app
(Android: profile switch in the game); this step computes the rotation
order and records the switch so the orchestrator loads that village's
settings next turn. Rewards are claimed on arrival (see rewards step,
which runs inside every village turn).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


def rotation_order(accounts: list, order: list | None) -> list:
    """Order accounts by the configured priority list; unlisted keep order."""
    if not order:
        return list(accounts)
    by_pos = {a: i for i, a in enumerate(accounts)}
    def key(a):
        try:
            return (0, list(order).index(a))
        except ValueError:
            return (1, by_pos.get(a, 0))
    return sorted(accounts, key=key)


class MultiVillageStep(FeatureStep):
    name = "villages"
    gate_path = "villages.on"

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.get("villages.on", False) or ctx.pref("mvOn", False))

    def next_account(self, ctx: StepContext, current: str | None) -> str | None:
        profiles = ctx.village_profiles
        if profiles is None:
            return None
        accounts = profiles.list_accounts()
        if not accounts:
            return None
        ordered = rotation_order(accounts, ctx.get("villages.order", []))
        if current is None or current not in ordered:
            return ordered[0]
        return ordered[(ordered.index(current) + 1) % len(ordered)]

    def run(self, ctx: StepContext) -> StepResult:
        nxt = self.next_account(ctx, ctx.account)
        if nxt is None:
            return StepResult(self.name, "not_found", detail="no village profiles")
        ctx.record_stat("village_switch", to_account=nxt)
        return StepResult(self.name, "done", actions=[f"switch_to:{nxt}"],
                          detail=f"next={nxt} turns={ctx.get('villages.turns', 1)} "
                                 f"rule={ctx.get('villages.rule', 'turns')}")
