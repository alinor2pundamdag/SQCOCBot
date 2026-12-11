"""Castle request (checklist §3 #4) — gate: request.on + request.settings.enabled.

Flow: open Clan Castle -> (optional Clan Castle Cake) -> Request button ->
remove unneeded if configured -> send. The requested army composition comes
from request.settings.army.* (selection happens in the game UI; this step
drives the buttons). prefs.maxLvl (bool) is a max-level-only filter flag —
it is NOT written into any int bot field (Phase A gate fix).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class RequestStep(FeatureStep):
    name = "request"
    gate_path = "request.on"

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.get("request.on", False)) and \
            bool(ctx.get("request.settings.enabled", True))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        taps += ctx.tap_if_present("clan_castle")
        if taps:
            actions.append("open_castle")
        # Clan Castle Cake fills the castle instantly when available.
        n = ctx.tap_if_present("castle_cake")
        if n:
            taps += n
            actions.append("use_castle_cake")
            return StepResult(self.name, "done", actions=actions, taps=taps,
                              detail="castle filled by cake")
        n = ctx.tap_if_present("request_button")
        if n:
            taps += n
            actions.append("open_request")
        if ctx.get("request.settings.remove", "unneeded") == "unneeded":
            n = ctx.tap_if_present("remove_unneeded_button")
            if n:
                taps += n
                actions.append("remove_unneeded")
        if ctx.pref("maxLvl", False):
            actions.append("max_level_filter")
        n = ctx.tap_if_present("request_send_button")
        if n:
            taps += n
            actions.append("send_request")
            ctx.record_stat("castle_requested")
        status = "done" if taps else "not_found"
        return StepResult(self.name, status, actions=actions, taps=taps)
