"""Connection guard / keepalive / game watch (checklist §3 #22, always on).

Detects disconnect dialogs ("signed in on another device", connection
lost) via templates and reconnects/restarts the game. On Android the
restart is a package relaunch by the host service; here the step taps the
dialog's reconnect button when present.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult

DISCONNECT_TEMPLATES = ("disconnect_dialog", "other_device_dialog",
                        "connection_lost_dialog")


class ConnectionGuardStep(FeatureStep):
    name = "connection_guard"
    gate_path = None  # always on

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        for tpl in DISCONNECT_TEMPLATES:
            if tpl not in ctx.templates:
                continue
            found, *_ = ctx.find(tpl)
            if not found:
                continue
            n = ctx.tap_if_present("reconnect_button")
            if n:
                taps += n
                actions.append(f"reconnect:{tpl}")
                ctx.record_stat("reconnected")
            else:
                actions.append(f"disconnect_seen:{tpl}")
            break
        return StepResult(self.name, "done", actions=actions, taps=taps)
