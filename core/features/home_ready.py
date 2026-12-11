"""Home ready / travel / camera (checklist §3 #1, always on).

Gets the game to the Home Village: closes leftover popups with their own
close button, then verifies the home marker. Never taps anything else.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class HomeReadyStep(FeatureStep):
    name = "home_ready"
    gate_path = None  # always on

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        found, *_ = ctx.find("home_village")
        if found:
            return StepResult(self.name, "done", actions=["already_home"], taps=0)
        # Close leftover windows (each with its own close button), bounded.
        for _ in range(3):
            n = ctx.tap_template("popup_close", 1)
            if n == 0:
                break
            taps += n
            actions.append("close_popup")
            found, *_ = ctx.find("home_village")
            if found:
                return StepResult(self.name, "done", actions=actions, taps=taps,
                                  detail="home after closing popups")
        # Camera/travel fallback: swipe toward center once, re-check.
        ctx.device.swipe(400, 400, 800, 400, 300)
        actions.append("camera_swipe")
        found, *_ = ctx.find("home_village")
        if found:
            return StepResult(self.name, "done", actions=actions, taps=taps)
        return StepResult(self.name, "not_found", actions=actions, taps=taps,
                          detail="home_village marker not found")
