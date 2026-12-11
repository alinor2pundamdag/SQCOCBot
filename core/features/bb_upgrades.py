"""Builder Base upgrades + walls (checklist §3 #14).

Gates: builder_base.upgrades (buildings/lab) and builder_base.walls.on
(walls, default OFF). Walls upgrade one level at a time up to
builder_base.walls.to_level, paying with builder_base.walls.pay
(gold/elixir/both — gold first for "both"). Never gems.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class BbUpgradesStep(FeatureStep):
    name = "bb_upgrades"
    gate_path = None  # sub-gates below

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.get("builder_base.upgrades", False)
                    or ctx.get("builder_base.walls.on", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        if ctx.get("builder_base.upgrades", False):
            taps += ctx.tap_if_present("bb_build_menu_button")
            n = ctx.tap_if_present("bb_upgrade_button")
            if n:
                taps += n
                c = ctx.tap_if_present("bb_upgrade_confirm_button")
                taps += c
                actions.append("bb_start_upgrade")
                ctx.record_stat("bb_upgrade_started")
        if ctx.get("builder_base.walls.on", False):
            to_level = int(ctx.get("builder_base.walls.to_level", 5) or 0)
            pay = ctx.get("builder_base.walls.pay", "elixir") or "elixir"
            # Current lowest wall level comes from the village read file when
            # available; otherwise the step still taps only while the
            # "wall below target" marker is visible.
            lowest = self._lowest_wall_level(ctx)
            if lowest is None:
                # F3 (OCR-second): wall level text on the BB wall screen.
                lvl = ctx.ocr_amount("bb_wall_level")
                if lvl is not None:
                    lowest = lvl
                    actions.append(f"ocr_wall_level={lvl}")
            if lowest is None or lowest < to_level:
                n = ctx.tap_if_present("bb_wall_button")
                if n:
                    taps += n
                    pay_tpl = {"gold": "bb_wall_pay_gold",
                               "elixir": "bb_wall_pay_elixir"}.get(pay)
                    if pay == "both":
                        c = ctx.tap_if_present("bb_wall_pay_gold") or \
                            ctx.tap_if_present("bb_wall_pay_elixir")
                    elif pay_tpl:
                        c = ctx.tap_if_present(pay_tpl)
                    else:
                        c = 0
                    taps += c
                    actions.append(f"bb_wall_upgrade:to={to_level}:pay={pay}")
                    ctx.record_stat("bb_wall_upgraded", to_level=to_level)
        return StepResult(self.name, "done", actions=actions, taps=taps)

    def _lowest_wall_level(self, ctx: StepContext):
        profiles = ctx.village_profiles
        if profiles is None or not ctx.account:
            return None
        try:
            import json
            p = profiles.dir(ctx.account) / "bb-upgrades.json"
            if p.exists():
                data = json.loads(p.read_text(encoding="utf-8"))
                v = data.get("lowest_wall_level")
                return int(v) if isinstance(v, int) else None
        except Exception:
            return None
        return None
