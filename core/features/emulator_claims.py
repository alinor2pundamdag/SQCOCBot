"""Emulator scan/claims (checklist §3 #23) — Android semantics.

Desktop original: scan for emulator instances, claim/lock one instance
per bot (emClaim/emTake/emTook/emPrev prefs). On Android there is one
device: an "instance slot" (0..3, manager.json frida_ports slots) is
claimed per bot profile instead. This module implements the claim book
(local JSON, atomic) + the on-screen claim/collect equivalents via
templates (claim button when the slot picker is shown).
"""
from __future__ import annotations

import json
import os
from pathlib import Path

from ._base import FeatureStep, StepContext, StepResult


class InstanceClaims:
    """Local claim book: slot -> {bot, claimed_at}. File-backed, atomic."""

    def __init__(self, path):
        self.path = Path(path)

    def _load(self) -> dict:
        if not self.path.exists():
            return {}
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
            return data if isinstance(data, dict) else {}
        except Exception:
            return {}

    def _save(self, data: dict) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(self.path.suffix + ".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n",
                       encoding="utf-8")
        os.replace(tmp, self.path)

    def claim(self, slot: int, bot: str, force: bool = False) -> bool:
        data = self._load()
        cur = data.get(str(slot))
        if cur and cur.get("bot") != bot and not force:
            return False
        data[str(slot)] = {"bot": bot, "claimed_at": __import__("time").time()}
        self._save(data)
        return True

    def release(self, slot: int, bot: str) -> bool:
        data = self._load()
        cur = data.get(str(slot))
        if not cur or cur.get("bot") != bot:
            return False
        del data[str(slot)]
        self._save(data)
        return True

    def owner(self, slot: int) -> str | None:
        cur = self._load().get(str(slot))
        return cur.get("bot") if cur else None

    def free_slots(self, total: int = 4) -> list:
        data = self._load()
        return [i for i in range(total) if str(i) not in data]


class EmulatorClaimsStep(FeatureStep):
    """On-screen equivalent: when the slot picker shows a claimable slot,
    tap Claim (prefs.emClaim). Taking over another bot's slot requires
    prefs.emTake. Pure bookkeeping when no picker is visible."""
    name = "emulator_claims"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("emClaim", False) or ctx.pref("emTake", False)
                    or ctx.pref("emPrev", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        if ctx.pref("emClaim", False):
            n = ctx.tap_if_present("instance_claim_button")
            if n:
                taps += n
                actions.append("claim_instance")
        if ctx.pref("emTake", False):
            n = ctx.tap_if_present("instance_take_button")
            if n:
                taps += n
                actions.append("take_instance")
        return StepResult(self.name, "done", actions=actions, taps=taps)
