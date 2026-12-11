"""Stats book (checklist §3 #24) — gate: prefs.statsOn (default ON).

Appends one JSON line per event to the village's stats.jsonl and keeps
in-memory aggregates (attacks, stars, loot, donations, upgrades...).
Reading back gives per-period summaries for the Statistics page.
"""
from __future__ import annotations

import json
import time
from collections import Counter, defaultdict
from pathlib import Path

from ._base import FeatureStep, StepContext, StepResult


class StatsBook:
    def __init__(self, path=None, enabled: bool = True):
        self.path = Path(path) if path else None
        self.enabled = enabled
        self.events: list[dict] = []
        self.counts: Counter = Counter()
        self.loot: dict[str, int] = defaultdict(int)

    def record(self, kind: str, account: str | None = None, **kw) -> None:
        if not self.enabled:
            return
        ev = {"kind": kind, "account": account, "at": time.time(), **kw}
        self.events.append(ev)
        self.counts[kind] += 1
        for res in ("gold", "elixir", "dark"):
            if isinstance(kw.get(res), (int, float)):
                self.loot[res] += int(kw[res])
        if self.path is not None:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8") as f:
                f.write(json.dumps(ev, ensure_ascii=False) + "\n")

    def summary(self) -> dict:
        return {"counts": dict(self.counts), "loot": dict(self.loot),
                "events": len(self.events)}

    @classmethod
    def load(cls, path) -> "StatsBook":
        book = cls(path)
        p = Path(path)
        if p.exists():
            for line in p.read_text(encoding="utf-8").splitlines():
                line = line.strip()
                if not line:
                    continue
                try:
                    ev = json.loads(line)
                except Exception:
                    continue
                book.events.append(ev)
                book.counts[ev.get("kind", "?")] += 1
                for res in ("gold", "elixir", "dark"):
                    if isinstance(ev.get(res), (int, float)):
                        book.loot[res] += int(ev[res])
        return book

    def reset(self) -> None:
        self.events.clear()
        self.counts.clear()
        self.loot.clear()
        if self.path is not None and self.path.exists():
            self.path.write_text("", encoding="utf-8")


class StatsBookStep(FeatureStep):
    """Flushes a session summary event; recording itself happens via
    ctx.record_stat() from every other step."""
    name = "stats_book"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("statsOn", True))

    def run(self, ctx: StepContext) -> StepResult:
        stats = ctx.stats
        if stats is None:
            return StepResult(self.name, "not_found", detail="no stats book bound")
        # F3 (OCR-second): result-screen loot/stars read into the book
        # when present (was own-action log only).
        loot = ctx.ocr_amount("result_loot")
        if loot is not None:
            ctx.record_stat("result_loot_read", amount=loot)
        s = stats.summary()
        return StepResult(self.name, "done",
                          actions=[f"events={s['events']}"],
                          detail=json.dumps(s["counts"], sort_keys=True))
