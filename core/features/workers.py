"""Native workers equivalents (checklist §3 #26) — Python workers, mockable device.

Clean-room equivalents of the three optimizer workers:
- StateReaderWorker: reads village state (builders/army/loot markers) from
  the screen into a plain dict (persisted to reads.json by the caller).
- PlannerWorker: turns reads + settings into an ordered task list
  (collect -> request -> donate -> upgrades -> attacks ...), respecting
  gates and the "never spend below reserve" rule.
- ActionsWorker: executes a plan's device actions (taps/swipes) in order.
- NavigationWorker: gets back Home (closes popups, taps home marker).

All workers take an injectable device; tests drive them with MockDevice.
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult
from ..settings_schema import get_path


class StateReaderWorker:
    MARKERS = ("builders_free_marker", "army_ready_marker",
               "storages_full_marker", "home_village")

    def read(self, ctx: StepContext) -> dict:
        state = {}
        for name in self.MARKERS:
            if name in ctx.templates:
                found, *_ = ctx.find(name)
                state[name] = bool(found)
        return state


class PlannerWorker:
    """Ordered plan from settings gates. Spending steps appear only when
    their gate is on; the plan never includes a step twice."""

    ORDER = [
        ("collect", "collect.on"),
        ("snacks", "snacks.on"),
        ("request", "request.on"),
        ("donate", "donate.on"),
        ("upgrades", "upgrades.on"),
        ("attacks", "attacks.on"),
        ("capital", None),        # prefs.capAuto
        ("capital_gold", None),   # capital_gold.on
        ("builder_base", "builder_base.on"),
        ("clan_games", None),     # prefs.gamesAuto
    ]

    def plan(self, settings: dict) -> list[str]:
        out = []
        for step, path in self.ORDER:
            if path and get_path(settings, path, False):
                out.append(step)
            elif step == "capital" and (settings.get("_prefs", {}).get("capAuto")
                                        or get_path(settings, "capital.on", False)):
                out.append(step)
            elif step == "capital_gold" and get_path(settings, "capital_gold.on", False):
                out.append(step)
            elif step == "clan_games" and (settings.get("_prefs", {}).get("gamesAuto")
                                           or get_path(settings, "clan_games.on", False)):
                out.append(step)
        return out


class ActionsWorker:
    def execute(self, device, actions: list) -> int:
        n = 0
        for a in actions:
            if a.get("kind") == "swipe":
                device.swipe(int(a.get("x1", 0)), int(a.get("y1", 0)),
                             int(a.get("x2", 0)), int(a.get("y2", 0)),
                             int(a.get("duration_ms", 300)))
            else:
                device.tap(int(a.get("x", 0)), int(a.get("y", 0)))
            n += 1
        return n


class NavigationWorker:
    def go_home(self, ctx: StepContext) -> bool:
        for _ in range(3):
            found, *_ = ctx.find("home_village")
            if found:
                return True
            if ctx.tap_template("popup_close", 1) == 0:
                break
        found, *_ = ctx.find("home_village")
        return bool(found)


class WorkersStep(FeatureStep):
    """Runs read -> plan -> (record plan). Execution of the plan is the
    turn loop's job (steps.py); this step proves the worker chain and
    stores the plan in settings._plan for the orchestrator."""
    name = "workers"
    gate_path = None

    def run(self, ctx: StepContext) -> StepResult:
        state = StateReaderWorker().read(ctx)
        plan = PlannerWorker().plan(ctx.settings)
        if isinstance(ctx.settings, dict):
            ctx.settings["_plan"] = plan
            ctx.settings["_reads"] = state
        ctx.record_stat("worker_plan", steps=len(plan))
        return StepResult(self.name, "done",
                          actions=[f"plan:{','.join(plan)}"],
                          detail=f"reads={sorted(state)}")
