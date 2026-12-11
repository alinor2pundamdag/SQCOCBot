"""Turn loop: runs the RealSteps for one village turn.

Per step: re-read settings (mid-run edits apply), check the watchdog
resume rule (never blindly repeat a spending step after a crash),
checkpoint before spending steps, execute, checkpoint after. Rewards and
the connection guard wrap the turn; the multi-village step decides the
next account. Control (pause/stop) is honored at step boundaries.
"""
from __future__ import annotations

import logging
import random
import time as _time

from . import steps as steps_mod
from .checkpoint import Checkpoint
from .control import BotControl, ControlState
from .device import AnomalyTracker, delay_ms as _delay_ms
from .features import ConnectionGuardStep, RewardsStep, Watchdog
from .features._base import StepResult

log = logging.getLogger(__name__)


class TurnLoop:
    def __init__(self, device, templates: dict | None = None,
                 threshold: float = 0.8, settings_store=None,
                 village_profiles=None, account: str | None = None,
                 stats=None, checkpoint: Checkpoint | None = None,
                 control: BotControl | None = None,
                 watchdog: Watchdog | None = None,
                 ocr=None, thresholds: dict | None = None,
                 ocr_rects: dict | None = None, rng: random.Random | None = None,
                 sleeper=None, on_anomaly=None):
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
        self.ocr = ocr
        self.thresholds = thresholds or {}
        self.ocr_rects = ocr_rects or {}
        # F5: seeded RNG (injectable for tests), sleeper (injectable so
        # tests never actually wait), anomaly callback (notify path).
        self.rng = rng or random.Random()
        self._sleeper = sleeper or _time.sleep
        self.on_anomaly = on_anomaly
        self.anomaly = AnomalyTracker()
        self.results: list[StepResult] = []
        self._steps = steps_mod.build_steps()

    def _ctx(self, settings: dict):
        return steps_mod.make_context(
            self.device, settings, self.templates, self.threshold,
            account=self.account, village_profiles=self.village_profiles,
            stats=self.stats, checkpoint=self.checkpoint, ocr=self.ocr,
            thresholds=self.thresholds, ocr_rects=self.ocr_rects)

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
            r = self._execute_guarded(wrap, self._ctx(settings))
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
            r = self._execute_guarded(step, ctx)
            if self.checkpoint is not None and will_run:
                self.checkpoint.mark_done(step.name)
            out.append(r)
            self.results.append(r)
            # F5 stop-on-anomaly: K consecutive not_found scans -> pause
            # + notify ("Needs you"), never blind-tap further steps.
            prefs = settings.get("_prefs", {}) if isinstance(settings, dict) else {}
            self.anomaly.k = int(prefs.get("anomalyK", 3) or 0)
            if self.anomaly.observe(r.status):
                log.warning("anomaly: %d consecutive unknown screens "
                            "(last=%s) — pausing", self.anomaly.k, r.step)
                self.control.request_pause()
                if self.on_anomaly is not None:
                    try:
                        self.on_anomaly(r.step, self.anomaly.k)
                    except Exception as exc:  # notify must never crash loop
                        log.warning("on_anomaly callback failed: %s", exc)
                break
            # F5 randomized inter-step delay (prefs range, seeded RNG).
            d = _delay_ms(self.rng, int(prefs.get("delayMinMs", 300) or 0),
                          int(prefs.get("delayMaxMs", 900) or 0))
            if d > 0:
                log.debug("inter-step delay %dms after %s", d, r.step)
                self._sleeper(d / 1000.0)
        return out

    def _execute_guarded(self, step, ctx) -> StepResult:
        """F4 crash guard: a step exception is logged + checkpointed and
        reported as failed — it never kills the loop thread silently."""
        try:
            return step.execute(ctx)
        except Exception as exc:
            log.exception("step %s crashed: %s", step.name, exc)
            if self.checkpoint is not None:
                try:
                    self.checkpoint.data["last_step"] = step.name
                    self.checkpoint.data["last_status"] = "crashed"
                    self.checkpoint.data["error"] = str(exc)
                    self.checkpoint.save()
                except Exception:
                    pass
            return StepResult(step.name, "failed",
                              detail=f"crash guard: {exc}")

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
                self._sleeper(0.01)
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
                self._sleeper(sleep_s)
        return out
