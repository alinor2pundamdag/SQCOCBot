"""Loaders for migrated catalogs/data under assets/."""
from __future__ import annotations

import csv
import json
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
DEFAULT_ASSETS = PROJECT / "assets"


class Catalog:
    def __init__(self, assets_dir: Path | str = DEFAULT_ASSETS):
        self.root = Path(assets_dir)

    def _json(self, rel: str):
        p = self.root / rel
        if not p.is_file():
            raise FileNotFoundError(p)
        return json.loads(p.read_text(encoding="utf-8"))

    # --- catalogs ---
    def building_catalog(self) -> dict:
        return self._json("catalogs/building_catalog.json")

    def buildings(self) -> list:
        return self.building_catalog().get("buildings", [])

    def clan_games_catalog(self) -> dict:
        return self._json("catalogs/clan_games_catalog.json")

    def clan_game_tasks(self) -> list[dict]:
        p = self.root / "catalogs/clan_games_tasks.csv"
        with p.open(newline="", encoding="utf-8-sig") as f:
            rows = list(csv.reader(f))
        if len(rows) < 3:  # header + type row + data
            return []
        header, data = rows[0], rows[2:]
        return [dict(zip(header, r)) for r in data if r]

    def clan_games_texts(self) -> list[list[str]]:
        p = self.root / "catalogs/clan_games_texts.csv"
        with p.open(newline="", encoding="utf-8-sig") as f:
            return list(csv.reader(f))

    # --- data ---
    def troop_targets(self) -> dict:
        return self._json("data/troop-targets.json")

    def defense_ranges(self) -> dict:
        return self._json("data/defense-ranges.json")

    def spell_data(self) -> dict:
        return self._json("data/spell-data.json")

    def game_names(self) -> dict:
        return self._json("data/game-names-19.32.4.json")

    def settings_schema(self) -> dict:
        """Default/example bot settings (schema), if migrated."""
        return self._json("settings/bot.example.json")

    # --- images ---
    def images_dir(self, category: str) -> Path:
        return self.root / "images" / category

    def list_templates(self, category: str | None = None) -> list[Path]:
        base = self.root / "images"
        if category:
            base = base / category
        if not base.is_dir():
            return []
        return sorted(p for p in base.rglob("*.webp") if p.is_file())

    def template_path(self, category: str, name: str) -> Path:
        """Resolve e.g. template_path('units', 'barbarian') -> .../barbarian.webp"""
        cand = self.images_dir(category) / f"{name}.webp"
        if cand.is_file():
            return cand
        hits = [p for p in self.list_templates(category) if p.stem == name]
        if hits:
            return hits[0]
        raise FileNotFoundError(f"{category}/{name}.webp")

    def manifest(self) -> dict:
        return self._json("MANIFEST.json")
