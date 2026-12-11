"""Ranked attacks (checklist §3 #10) — gate: prefs.ranked/Ranked (default OFF).

Ranked battles always play to the end (no early-end rules). The bot plays
only its share of the daily attacks (prefs split: bot plays N, rest kept
for the user); with no split configured it plays at most
attacks.per_turn per turn and never attacks with a partial army.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class RankedStep(FeatureStep):
    name = "ranked"
    gate_path = None  # gate() below uses app prefs (no bot.json ranked section)

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("ranked", False) or ctx.pref("Ranked", False)
                    or ctx.get("ranked.on", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        # Army must be ready: never attack with a partial army.
        ready, *_ = ctx.find("army_ready_marker")
        if "army_ready_marker" in ctx.templates and not ready:
            return StepResult(self.name, "skipped", detail="army not ready")
        # F3 (OCR-second): daily-attack counter read (was template-only).
        pair = ctx.ocr_count_pair("ranked_counter")
        if pair is not None:
            actions.append(f"ocr_ranked={pair[0]}/{pair[1]}")
        taps += ctx.tap_if_present("ranked_button")
        if taps:
            actions.append("open_ranked")
        taps += ctx.tap_if_present("ranked_attack_button")
        if taps:
            actions.append("start_ranked_attack")
            ctx.record_stat("ranked_attack")
        return StepResult(self.name, "done", actions=actions, taps=taps)
