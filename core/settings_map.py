"""Merge app prefs over bot.json fallback (mirrors orchestrator/settings_map).

Precedence (low -> high): bot.json defaults < bot.json file < app prefs
< per-village settings.json. derived.villages keeps settings attached to the
account on reorder.
"""
from __future__ import annotations

import copy

from . import settings_schema as S

# prefs key -> bot.json dotted path it overrides (only where a bot key exists)
PREF_TO_BOT = {
    "farmOn": "attacks.on", "Farming": "attacks.on",
    "ranked": "attacks.on", "Ranked": "attacks.on",
    "request": "request.on", "castleReq": "request.on",
    "donate": "donate.on", "gemDon": "donate.gem_donations",
    "bbOn": "builder_base.on", "bbWalls": "builder_base.walls.on",
    "clock": "builder_base.clock", "bbEvery": "builder_base.every_minutes",
    "mvOn": "villages.on", "snOn": "snacks.on",
    "wdRestart": "watchdog.restart_after_crash",
    "removeU": "request.settings.remove",
    # NOTE (Phase B gate fix): prefs.maxLvl is a bool "max level only" filter
    # (donation/request filter, checklist c_maxlvl) — it is NOT mapped to
    # builder_base.walls.to_level (int). Mapping it wrote a bool into an int
    # field. maxLvl stays available via eff["_prefs"]["maxLvl"] only.
}

_BOT_FIELD_TYPES = {f.path: f.type for f in S.BOT_FIELDS}


def _type_ok(bot_path: str, value) -> bool:
    """Guard: never write a value whose type contradicts the bot schema
    (e.g. bool pref into an int field). Unknown paths pass through."""
    expected = _BOT_FIELD_TYPES.get(bot_path)
    if expected is None:
        return True
    if expected == "int":
        return isinstance(value, int) and not isinstance(value, bool)
    if expected == "bool":
        return isinstance(value, bool)
    if expected == "str":
        return isinstance(value, str)
    if expected == "list[int]":
        return isinstance(value, list)
    return True


def merge_settings(bot: dict, app: dict | None = None,
                   village: dict | None = None) -> dict:
    """Effective bot config for one turn. Inputs are not mutated."""
    eff = S.deep_merge(S.bot_defaults(), bot or {})
    prefs = (app or {}).get("prefs", {}) if app else {}
    for pref, bot_path in PREF_TO_BOT.items():
        if pref in prefs:
            v = prefs[pref]
            if bot_path == "request.settings.remove":
                v = "unneeded" if v else "keep"
            if not _type_ok(bot_path, v):
                continue  # type guard: never write bool into int field etc.
            S.set_path(eff, bot_path, copy.deepcopy(v))
    if village:
        eff = S.deep_merge(eff, village)
    eff["_prefs"] = copy.deepcopy(prefs)
    eff["_derived"] = copy.deepcopy((app or {}).get("derived", {}))
    return eff


def reorder_villages(app: dict, order: list) -> dict:
    """Reorder derived.villages rows; each row keeps its account (and settings)."""
    rows = list((app or {}).get("derived", {}).get("villages", []))
    by_account = {r.get("account"): r for r in rows if isinstance(r, dict)}
    new_rows = [by_account[a] for a in order if a in by_account]
    new_rows += [r for r in rows if r.get("account") not in order]
    out = copy.deepcopy(app or {})
    out.setdefault("derived", {})["villages"] = new_rows
    return out
