"""Checkpoint: crash-resume state per village profile.

Written before a spending step starts (status=started) and after it
finishes (status=done). On resume the watchdog refuses to blindly repeat
a spending step that was mid-flight, and a battle crash waits for the
battle to end. Stored as checkpoint.json inside the village folder.
"""
from __future__ import annotations

import json
import os
import time
from pathlib import Path


class Checkpoint:
    def __init__(self, path):
        self.path = Path(path)
        self.data: dict = self.load()

    def load(self) -> dict:
        if self.path.exists():
            try:
                data = json.loads(self.path.read_text(encoding="utf-8"))
                return data if isinstance(data, dict) else {}
            except Exception:
                return {}
        return {}

    def save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(self.path.suffix + ".tmp")
        tmp.write_text(json.dumps(self.data, ensure_ascii=False, indent=1) + "\n",
                       encoding="utf-8")
        os.replace(tmp, self.path)

    def mark_started(self, step: str, in_battle: bool = False) -> None:
        self.data = {"last_step": step, "last_status": "started",
                     "in_battle": bool(in_battle), "at": time.time()}
        self.save()

    def mark_done(self, step: str) -> None:
        self.data = {"last_step": step, "last_status": "done",
                     "in_battle": False, "at": time.time()}
        self.save()

    def clear(self) -> None:
        self.data = {}
        if self.path.exists():
            self.path.unlink()
