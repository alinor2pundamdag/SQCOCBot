"""Per-village profiles: profiles/villages/<account>/{settings,village,...}.json"""
from __future__ import annotations

import json
import re
from pathlib import Path

from . import settings_schema as S
from .settings_store import atomic_write_json

_SAFE = re.compile(r"[^A-Za-z0-9_.-]+")


def _safe(account: str) -> str:
    name = _SAFE.sub("_", str(account)).strip("._")
    if not name:
        raise ValueError("empty account name")
    return name


class VillageProfiles:
    def __init__(self, root):
        self.root = Path(root) / "profiles" / "villages"

    def dir(self, account: str) -> Path:
        return self.root / _safe(account)

    def list_accounts(self) -> list:
        if not self.root.exists():
            return []
        return sorted(p.name for p in self.root.iterdir() if p.is_dir())

    def exists(self, account: str) -> bool:
        return self.dir(account).is_dir()

    def ensure(self, account: str, name: str = "", row: int = 0, profile: int = 1) -> Path:
        d = self.dir(account)
        d.mkdir(parents=True, exist_ok=True)
        if not (d / "settings.json").exists():
            atomic_write_json(d / "settings.json", S.bot_defaults())
        if not (d / "village.json").exists():
            v = S.village_json_defaults(_safe(account))
            v.update({"name": name, "row": row, "profile": profile})
            atomic_write_json(d / "village.json", v)
        for fname in ("reads.json", "upgrades.json", "bb-upgrades.json",
                      "bb-status.json", "capital-status.json", "clan-games-status.json"):
            if not (d / fname).exists():
                atomic_write_json(d / fname, {})
        if not (d / "stats.jsonl").exists():
            (d / "stats.jsonl").write_text("", encoding="utf-8")
        return d

    def load_settings(self, account: str) -> dict:
        p = self.dir(account) / "settings.json"
        raw = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
        return S.deep_merge(S.bot_defaults(), raw)

    def load_settings_raw(self, account: str) -> dict:
        """File content only (no defaults filled). Merge precedence needs
        this: a defaults-filled village file would stomp app prefs with
        default values the user never set for this village."""
        p = self.dir(account) / "settings.json"
        if not p.exists():
            return {}
        data = json.loads(p.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}

    def save_settings(self, account: str, data: dict) -> None:
        S.validate(data, S.BOT_FIELDS, "village.settings")
        atomic_write_json(self.dir(account) / "settings.json", data)

    def load_village(self, account: str) -> dict:
        p = self.dir(account) / "village.json"
        raw = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
        return S.deep_merge(S.village_json_defaults(_safe(account)), raw)

    def save_village(self, account: str, data: dict) -> None:
        atomic_write_json(self.dir(account) / "village.json", data)

    def delete(self, account: str) -> None:
        import shutil
        shutil.rmtree(self.dir(account), ignore_errors=True)
