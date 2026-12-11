"""JSON persistence for the four settings files: load/save, atomic writes.

load_* merges file content over schema defaults (missing keys filled, unknown
keys preserved). save_* validates then writes via temp-file + os.replace.
"""
from __future__ import annotations

import json
import os
from pathlib import Path

from . import settings_schema as S

FILES = {"bot": "bot.json", "app": "app-settings.json",
         "extras": "extras.json", "manager": "manager.json"}
_DEFAULTS = {"bot": S.bot_defaults, "app": S.app_settings_defaults,
             "extras": S.extras_defaults, "manager": S.manager_defaults}
_FIELDS = {"bot": S.BOT_FIELDS, "extras": S.EXTRAS_FIELDS, "manager": S.MANAGER_FIELDS}


def atomic_write_json(path, data: dict) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def _read(path: Path) -> dict:
    if not path.exists():
        return {}
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"{path}: expected JSON object")
    return data


class SettingsStore:
    """One settings directory (assets/settings/ in repo, filesDir/settings/ on device)."""

    def __init__(self, settings_dir):
        self.dir = Path(settings_dir)

    def path(self, kind: str) -> Path:
        return self.dir / FILES[kind]

    def load(self, kind: str) -> dict:
        data = S.deep_merge(_DEFAULTS[kind](), _read(self.path(kind)))
        if kind == "app":
            S.validate(data.get("prefs", {}), S.PREF_FIELDS, "prefs")
        else:
            S.validate(data, _FIELDS[kind], kind)
        return data

    def load_raw(self, kind: str) -> dict:
        """File content only, no defaults filled — merge precedence needs
        to distinguish 'unset' from 'explicitly set to the default'."""
        return _read(self.path(kind))

    def load_bot(self) -> dict: return self.load("bot")
    def load_app(self) -> dict: return self.load("app")
    def load_extras(self) -> dict: return self.load("extras")
    def load_manager(self) -> dict: return self.load("manager")

    def save(self, kind: str, data: dict) -> None:
        if kind == "app":
            S.validate(data.get("prefs", {}), S.PREF_FIELDS, "prefs")
        else:
            S.validate(data, _FIELDS[kind], kind)
        atomic_write_json(self.path(kind), data)

    def save_bot(self, d): self.save("bot", d)
    def save_app(self, d): self.save("app", d)
    def save_extras(self, d): self.save("extras", d)
    def save_manager(self, d): self.save("manager", d)

    def reload_all(self) -> dict:
        """Fresh read of every file — called at every bot step start."""
        return {"bot": self.load_bot(), "app": self.load_app(),
                "extras": self.load_extras(), "manager": self.load_manager()}
