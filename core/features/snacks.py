"""Magic Snacks (checklist §3 #3) — gate: snacks.on (default OFF).

13 snacks (bite/soup/pancakes/morsel/treat/cake/slice/bake2/bake3/bake4/
lolly/star/contract). Per-snack enable lives at
snacks.settings.snacks.<display name>; a snack absent from settings defaults
to enabled, but the master snacks.on gate (default OFF) protects everything.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult

# (id, display name used in settings, template name)
SNACK_DEFS = [
    ("bite", "Builder Bite", "snack_bite"),
    ("soup", "Study Soup", "snack_soup"),
    ("pancakes", "Power Pancakes", "snack_pancakes"),
    ("morsel", "Mighty Morsel", "snack_morsel"),
    ("treat", "Training Treat", "snack_treat"),
    ("cake", "Clan Castle Cake", "snack_cake"),
    ("slice", "Clan Castle Slice", "snack_slice"),
    ("bake2", "2x Battle Bake", "snack_bake2"),
    ("bake3", "3x Battle Bake", "snack_bake3"),
    ("bake4", "4x Battle Bake", "snack_bake4"),
    ("lolly", "Loot Cart Lolly", "snack_lolly"),
    ("star", "Star Bonus Snack", "snack_star"),
    ("contract", "Challenger Contract", "snack_contract"),
]


def snack_enabled(ctx: StepContext, display_name: str) -> bool:
    v = ctx.get(f"snacks.settings.snacks.{display_name}", None)
    return True if v is None else bool(v)


class SnacksStep(FeatureStep):
    name = "snacks"
    gate_path = "snacks.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        for snack_id, display, tpl_name in SNACK_DEFS:
            if not snack_enabled(ctx, display):
                continue
            if tpl_name not in ctx.templates:
                continue
            n = ctx.tap_template(tpl_name, 1)
            if n:
                taps += n
                actions.append(f"use_snack:{snack_id}")
                ctx.record_stat("snack_used", snack=snack_id)
        return StepResult(self.name, "done", actions=actions, taps=taps)
