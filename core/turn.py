"""Turn loop: runs the RealSteps for one village turn.

Per step: re-read settings (mid-run edits apply), check the watchdog
resume rule (never blindly repeat a spending step after a crash),
checkpoint before spending steps, execute, checkpoint after. Rewards and
the connection guard wrap the turn; the multi-village step decides the
next account. Control (pause/stop) is honored at step boundaries.
"""
from __future__ import annotations

from . import steps as steps_mod
from .checkpoint import Checkpoint
from .control import BotControl, ControlState
from .features import ConnectionGuardStep, RewardsStep, Watchdog
from .features._base import StepResult


class TurnLoop:
    def __init__(self, device, templates: dict | None = None,
                 threshold: float = 0.8, settings_store=None,
                 village_profiles=None, account: str | None = None,
                 stats=None, checkpoint: Checkpoint | None = None,
                 control: BotControl | None = None,
                 watchdog: Watchdog | None = None):
        self.device = device
        self.templates = templates or {}
        self.threshold = threshold
        self.settings_store = settings_store
        self.village_profiles = village_profiles
        self.account = account
        self.stats = stats
        self.checkpoint = checkpoint
        self.control = control or BotControl()
        self.watchdog = watchdog or Watchdog()
        self.results: list[StepResult] = []
        self._steps = steps_mod.build_steps()

    def _ctx(self, settings: dict):
        return steps_mod.make_context(
            self.device, settings, self.templates, self.threshold,
            account=self.account, village_profiles=self.village_profiles,
            stats=self.stats, checkpoint=self.checkpoint)

    def run_turn(self) -> list[StepResult]:
        self.control.start()
        out: list[StepResult] = []
        # Wrap: connection guard + rewards before the turn.
        settings = steps_mod.load_settings(self.settings_store,
                                           self.village_profiles, self.account)
        settings["_watchdog"] = self.watchdog
        if self.checkpoint is not None:
            settings["_checkpoint"] = self.checkpoint.data
        for wrap in (ConnectionGuardStep(), RewardsStep()):
            r = wrap.execute(self._ctx(settings))
            out.append(r)
            self.results.append(r)
        for step in self._steps:
            if not self.control.at_step_boundary():
                break
            # Re-read settings at every step start (no cache).
            settings = steps_mod.load_settings(self.settings_store,
                                               self.village_profiles, self.account)
            settings["_watchdog"] = self.watchdog
            if self.checkpoint is not None:
                settings["_checkpoint"] = self.checkpoint.data
            if self.checkpoint is not None and not self.watchdog.should_resume_step(
                    step.name, self.checkpoint.data):
                r = StepResult(step.name, "skipped",
                               detail="watchdog: crash resume guard")
                out.append(r)
                self.results.append(r)
                continue
            ctx = self._ctx(settings)
            # Only checkpoint a spending step that will actually run: a
            # gate-off step must not overwrite a crash checkpoint.
            will_run = step.name in steps_mod.SPENDING_STEPS and step.gate(ctx)
            if self.checkpoint is not None and will_run:
                self.checkpoint.mark_started(step.name)
            r = step.execute(ctx)
            if self.checkpoint is not None and will_run:
                self.checkpoint.mark_done(step.name)
            out.append(r)
            self.results.append(r)
        return out

    def run_turns(self, turns: int = 1) -> list[StepResult]:
        out: list[StepResult] = []
        for _ in range(max(0, int(turns))):
            out.extend(self.run_turn())
            if self.control.state is not ControlState.RUNNING:
                break
        return out

    def run_loop(self, max_turns: int = 10**9, sleep_s: float = 0.0,
                 on_step=None) -> list[StepResult]:
        """Phase D driver loop (mirror of Kotlin BotLoop.runLoop).

        Runs turns until stop/end-battle; pause parks the loop (polls the
        shared control) so resume() from any control path continues the
        SAME loop instance. on_step(result) fires per step result.
        """
        import time as _time
        out: list[StepResult] = []
        turns = 0
        while turns < max_turns:
            if self.control.consume_end_battle():
                break
            # Park while paused (state flips at a step boundary inside
            # run_turn; the peek covers pause requested before a turn).
            while self.control.state is ControlState.PAUSED or \
                    self.control.is_pause_requested():
                if self.control.consume_end_battle():
                    return out
                if self.control.is_stop_requested():
                    return out
                _time.sleep(0.01)
            if self.control.state is not ControlState.RUNNING:
                break
            before = len(self.results)
            out.extend(self.run_turn())
            if on_step is not None:
                for r in self.results[before:]:
                    on_step(r)
            turns += 1
            if self.control.consume_end_battle():
                break
            if self.control.state is not ControlState.RUNNING:
                continue  # loop top parks (pause) or exits (stop)
            if sleep_s > 0:
                _time.sleep(sleep_s)
        return out
