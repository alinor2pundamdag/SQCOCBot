"""Watchdog / crash recovery (checklist §3 #21).

Rules (wd_* texts): restart after crash when enabled; never blindly repeat
a spending step (checkpoint decides); a battle crash waits for the battle
to end; a feature crashing twice is disabled for the session; 3 crashes
in 15 minutes stops the bot ("needs you"). Boot start (wdBoot) is an
Android BootReceiver concern — the decision helper lives here so both
platforms share it.
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field

from ._base import FeatureStep, StepContext, StepResult

SPENDING_STEPS = {"donate", "upgrades", "hero_gear", "attacks", "request",
                  "capital", "capital_gold", "forge", "bb_upgrades",
                  "clan_games", "helper_hut"}


@dataclass
class CrashRecord:
    step: str
    at: float = field(default_factory=time.time)


class Watchdog:
    def __init__(self, restart_after_crash: bool = True,
                 max_crashes: int = 3, window_s: float = 900.0,
                 disable_after: int = 2):
        self.restart_after_crash = restart_after_crash
        self.max_crashes = max_crashes
        self.window_s = window_s
        self.disable_after = disable_after
        self.crashes: list[CrashRecord] = []
        self.disabled_steps: set[str] = set()

    def record_crash(self, step: str, now: float | None = None) -> str:
        """Returns: recovered | step_disabled | loop_stop | stopped_off."""
        t = time.time() if now is None else now
        self.crashes.append(CrashRecord(step, t))
        recent = [c for c in self.crashes if t - c.at <= self.window_s]
        same = [c for c in recent if c.step == step]
        if len(recent) >= self.max_crashes:
            return "loop_stop"
        if len(same) >= self.disable_after:
            self.disabled_steps.add(step)
            return "step_disabled"
        if not self.restart_after_crash:
            return "stopped_off"
        return "recovered"

    def is_disabled(self, step: str) -> bool:
        return step in self.disabled_steps

    def should_resume_step(self, step: str, checkpoint: dict | None) -> bool:
        """Never blindly repeat a spending step after a crash; a battle
        crash waits for the battle to end (caller checks battle state)."""
        if checkpoint is None:
            return True
        if checkpoint.get("in_battle"):
            return False
        if step in SPENDING_STEPS and checkpoint.get("last_step") == step \
                and checkpoint.get("last_status") == "started":
            return False
        return True

    def boot_should_start(self, prefs: dict, was_running: bool) -> bool:
        return bool(prefs.get("wdBoot", False)) and bool(was_running)


class WatchdogStep(FeatureStep):
    """No device actions: evaluates crash policy for the current checkpoint.
    Wired into the turn loop; kept as a step so the registry is complete."""
    name = "watchdog"
    gate_path = "watchdog.restart_after_crash"

    def run(self, ctx: StepContext) -> StepResult:
        wd = ctx.settings.get("_watchdog")
        cp = ctx.settings.get("_checkpoint", {}) if isinstance(ctx.settings, dict) else {}
        if wd is None:
            return StepResult(self.name, "done", detail="no watchdog state")
        last = cp.get("last_step", "")
        resume = wd.should_resume_step(last, cp) if last else True
        return StepResult(self.name, "done",
                          actions=[f"resume:{last}={resume}"],
                          detail=f"resume_last={resume}")
