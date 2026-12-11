"""Attack recording / replay / share / health (checklist §3 #11).

An attack plan is plain JSON: {name, town_hall, army, actions[], tested,
result}. Recording captures taps/swipes performed through a RecordingDevice
wrapper; replay executes them on any device; share exports/imports the JSON
file (.sattack). Health = tested flag + last result. No server involved —
sharing is a local file the user sends themselves.
"""
from __future__ import annotations

import json
import time
from dataclasses import dataclass, field
from pathlib import Path

from ._base import FeatureStep, StepContext, StepResult


@dataclass
class AttackPlan:
    name: str = "New attack"
    town_hall: int = 0
    army: dict = field(default_factory=dict)
    actions: list = field(default_factory=list)
    tested: bool = False
    last_result: dict = field(default_factory=dict)
    created_at: float = 0.0

    def to_dict(self) -> dict:
        return {"name": self.name, "town_hall": self.town_hall,
                "army": dict(self.army), "actions": list(self.actions),
                "tested": bool(self.tested), "last_result": dict(self.last_result),
                "created_at": float(self.created_at or time.time())}

    @classmethod
    def from_dict(cls, data: dict) -> "AttackPlan":
        if not isinstance(data, dict):
            raise ValueError("attack plan: expected JSON object")
        return cls(name=str(data.get("name", "New attack")),
                   town_hall=int(data.get("town_hall", 0) or 0),
                   army=dict(data.get("army", {}) or {}),
                   actions=list(data.get("actions", []) or []),
                   tested=bool(data.get("tested", False)),
                   last_result=dict(data.get("last_result", {}) or {}),
                   created_at=float(data.get("created_at", 0) or 0))

    def health(self) -> dict:
        return {"tested": self.tested, "actions": len(self.actions),
                "last_result": dict(self.last_result),
                "shareable": self.tested and len(self.actions) > 0}

    def export_file(self, path) -> Path:
        p = Path(path)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(self.to_dict(), ensure_ascii=False, indent=1) + "\n",
                     encoding="utf-8")
        return p

    @classmethod
    def import_file(cls, path) -> "AttackPlan":
        return cls.from_dict(json.loads(Path(path).read_text(encoding="utf-8")))

    def replay(self, device) -> int:
        n = 0
        for a in self.actions:
            if a.get("kind") == "swipe":
                device.swipe(int(a.get("x1", 0)), int(a.get("y1", 0)),
                             int(a.get("x2", 0)), int(a.get("y2", 0)),
                             int(a.get("duration_ms", 300)))
            else:
                device.tap(int(a.get("x", 0)), int(a.get("y", 0)))
            n += 1
        return n

    def mark_tested(self, stars: int, destruction: int) -> None:
        self.tested = True
        self.last_result = {"stars": int(stars), "destruction": int(destruction),
                            "at": time.time()}


class RecordingDevice:
    """Wraps a device and records every tap/swipe into an AttackPlan."""

    def __init__(self, inner, plan: AttackPlan | None = None):
        self.inner = inner
        self.plan = plan or AttackPlan()

    def screenshot(self):
        return self.inner.screenshot()

    def tap(self, x: int, y: int) -> None:
        self.plan.actions.append({"kind": "tap", "x": int(x), "y": int(y),
                                  "t": time.time()})
        self.inner.tap(x, y)

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 300) -> None:
        self.plan.actions.append({"kind": "swipe", "x1": int(x1), "y1": int(y1),
                                  "x2": int(x2), "y2": int(y2),
                                  "duration_ms": int(duration_ms), "t": time.time()})
        self.inner.swipe(x1, y1, x2, y2, duration_ms)

    def wait_for(self, template, timeout_s: float = 5.0, threshold: float = 0.8):
        fn = getattr(self.inner, "wait_for", None)
        if fn is not None:
            return fn(template, timeout_s, threshold)
        return (False, -1, -1, -1.0)


class AttackRecordStep(FeatureStep):
    """Replays the loaded plan (settings._attack_plan) when attacks.strategy
    is 'recorded'. Gate mirrors home attacks; recording itself is driven by
    RecordingDevice in the UI layer, not by a bot step."""
    name = "attack_record"
    gate_path = "attacks.on"

    def run(self, ctx: StepContext) -> StepResult:
        plan = ctx.settings.get("_attack_plan") if isinstance(ctx.settings, dict) else None
        if plan is None:
            return StepResult(self.name, "not_found", detail="no attack plan loaded")
        n = plan.replay(ctx.device)
        ctx.record_stat("attack_replayed", actions=n)
        return StepResult(self.name, "done", taps=n, detail=f"replayed={n}")
