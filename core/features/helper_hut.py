"""Helper Hut (checklist §3 #7) — gate: upgrades.helper_hut (default OFF).

Apprentice Builder + Lab Assistant: opens the Helper Hut and starts each
helper on the soonest-finishing job when its button is present. Controlled
by prefs.apprentice / prefs.labAsst when set in app prefs.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class HelperHutStep(FeatureStep):
    name = "helper_hut"
    gate_path = "upgrades.helper_hut"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        taps += ctx.tap_if_present("helper_hut_button")
        if taps:
            actions.append("open_helper_hut")
        if ctx.pref("apprentice", True):
            n = ctx.tap_if_present("apprentice_start_button")
            if n:
                taps += n
                actions.append("start_apprentice")
                ctx.record_stat("helper_apprentice")
        if ctx.pref("labAsst", True):
            n = ctx.tap_if_present("lab_assistant_start_button")
            if n:
                taps += n
                actions.append("start_lab_assistant")
                ctx.record_stat("helper_lab_assistant")
        return StepResult(self.name, "done", actions=actions, taps=taps)
