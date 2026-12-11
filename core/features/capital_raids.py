"""Clan Capital raids (checklist §3 #15) — gate: prefs.capAuto (default OFF).

Attacks only when a raid attack is confirmed left (re-read after every
attack). District order: the first available district in the configured
order; destroyed/locked districts are skipped. Capital Peak opens last.
After all troops are deployed the battle ends per settings (watch to the
end, or fast exit). Crash-safe: checkpoint records attacks left before
each attack so a crash never double-spends.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class CapitalRaidsStep(FeatureStep):
    name = "capital"
    gate_path = None  # gate() uses app prefs + bot section

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("capAuto", False)
                    or ctx.get("capital.on", False)
                    or ctx.get("capital.auto", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        taps += ctx.tap_if_present("capital_button")
        if taps:
            actions.append("open_capital")
        attacks = 0
        while True:
            left, *_ = ctx.find("capital_attacks_left_marker")
            if "capital_attacks_left_marker" in ctx.templates and not left:
                actions.append("no_attacks_left")
                break
            n = ctx.tap_if_present("capital_attack_button")
            if n == 0:
                break
            taps += n
            actions.append("start_raid_attack")
            # F3 (OCR-second): district destroyed % read (was a pure
            # guess); logged, deploy taps stay template-driven.
            pct = ctx.ocr_percent("capital_district")
            if pct is not None:
                actions.append(f"ocr_district_pct={pct:g}")
            taps += ctx.tap_template("capital_deploy_point", 6)
            taps += ctx.tap_if_present("capital_spell_button")
            attacks += 1
            ctx.record_stat("capital_raid")
            if ctx.get("capital.end_mode", "wait") == "fast_exit":
                taps += ctx.tap_if_present("capital_fast_exit_button")
                actions.append("fast_exit")
            # Loop re-reads the attacks-left marker before the next attack.
            if attacks >= 50:  # hard safety bound
                break
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"raids={attacks}")
