"""Typed settings schema: every FULL_PARITY_CHECKLIST §1 key, with defaults.

Single source of truth for assets/settings/*.json (generated from here),
core/settings_store.py validation, and the Kotlin mirror (SettingsStore.kt
embeds the same defaults). Defaults policy: docs/SETTINGS_DEFAULTS.md.
Spending steps default OFF.
"""
from __future__ import annotations

import copy
from dataclasses import dataclass


@dataclass(frozen=True)
class Field:
    path: str            # dotted, e.g. "builder_base.walls.on"
    type: str            # bool | int | str | list[int]
    default: object
    enum: tuple | None = None
    min_value: int | None = None


LANGS = ("en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
         "hi", "zh", "ja", "ko", "id", "vi", "th")
THEMES = ("gold", "blue", "red")

# --- bot.json: 45 checklist leaves (villages.order = 2 leaves, 1 JSON list) ---
BOT_FIELDS = [
    Field("_note", "str", "Copy to settings/bot.json to change the real bot turn. Read again at every step. Spending steps are off until turned on here."),
    Field("watchdog.restart_after_crash", "bool", True),
    Field("collect.on", "bool", True),
    Field("snacks.on", "bool", False),
    Field("snacks.settings.snacks.Builder Bite", "bool", True),
    Field("snacks.settings.snacks.Lab Licorice", "bool", True),
    Field("request.on", "bool", False),
    Field("request.settings.enabled", "bool", True),
    Field("request.settings.remove", "str", "unneeded"),
    Field("request.settings.army.troops.Dragon", "int", 1, min_value=0),
    Field("request.settings.army.troops.Balloon", "int", 2, min_value=0),
    Field("request.settings.army.troops.Electro Dragon", "int", 1, min_value=0),
    Field("request.settings.army.spells.Freeze", "int", 1, min_value=0),
    Field("request.settings.army.spells.Haste", "int", 1, min_value=0),
    Field("request.settings.army.spells.Ice Block", "int", 1, min_value=0),
    Field("request.settings.army.spells.Poison", "int", 1, min_value=0),
    Field("request.settings.army.siege.Log Launcher", "int", 1, min_value=0),
    Field("request.settings.army.siege.Flame Flinger", "int", 1, min_value=0),
    Field("request.settings.army.siege.Troop Launcher", "int", 1, min_value=0),
    Field("donate.on", "bool", False),
    Field("donate.reserve", "int", 0, min_value=0),
    Field("donate.order", "str", "bottom_first"),
    Field("donate.max_taps", "int", 120, min_value=0),
    Field("donate.gem_donations", "bool", False),
    Field("upgrades.on", "bool", False),
    Field("upgrades.helper_hut", "bool", False),
    Field("upgrades.settings.max_per_run", "int", 3, min_value=0),
    Field("attacks.on", "bool", False),
    Field("attacks.per_turn", "int", 1, min_value=0),
    Field("attacks.strategy", "str", "drag"),
    Field("builder_base.on", "bool", False),
    Field("builder_base.visit", "str", "star_bonus"),
    Field("builder_base.plan", "str", "the_night_witches"),
    Field("builder_base.clock", "bool", True),
    Field("builder_base.every_minutes", "int", 240, min_value=0),
    Field("builder_base.max_battles", "int", 6, min_value=0),
    Field("builder_base.upgrades", "bool", False),
    Field("builder_base.walls.on", "bool", False),
    Field("builder_base.walls.pay", "str", "elixir"),
    Field("builder_base.walls.to_level", "int", 5, min_value=0),
    Field("villages.on", "bool", False),
    Field("villages.order", "list[int]", [1, 5]),
    Field("villages.rule", "str", "turns"),
    Field("villages.turns", "int", 1, min_value=0),
]

# --- app-settings.json prefs.* : 53 checklist keys + swipeNav (F2, BLUEPRINT §3)
#     + ocrOn/templatePack (F3) + 7 hardening (F5) + 3 Shizuku (G5, BLUEPRINT_V031 §3) ---
_B = lambda p, d=False: Field(p, "bool", d)  # noqa: E731
PREF_FIELDS = [
    Field("lang", "str", "en", enum=LANGS),
    Field("theme", "str", "gold", enum=THEMES),
    _B("motion", True), _B("notif", True), _B("crashAuto", True),
    _B("swipeNav", True),
    # F3 (BLUEPRINT_V03 §6-§7): OCR reads + calibrated template packs.
    _B("ocrOn", True),
    Field("templatePack", "str", ""),  # "" = shipped defaults; else pack profile dir
    # F5 (BLUEPRINT_V03 §9): risk-reduction — jitter/delays/anomaly.
    # jitterPx 0 = off. Ranges are inclusive ms; min>max is clamped to
    # min==max at read time (never crash on a hand-edited file).
    Field("jitterPx", "int", 6, min_value=0),
    Field("swipeMinMs", "int", 120, min_value=0),
    Field("swipeMaxMs", "int", 380, min_value=0),
    Field("delayMinMs", "int", 300, min_value=0),
    Field("delayMaxMs", "int", 900, min_value=0),
    Field("anomalyK", "int", 3, min_value=0),  # 0 = stop-on-anomaly off
    _B("wakeLock", True),  # F4 §8: partial WakeLock while running
    _B("wdRestart", True), _B("wdBoot", False),
    _B("emPrev", True), _B("emClaim"), _B("emTake"), _B("emTook"), _B("emDl"),
    _B("reload"), _B("restart"),
    _B("farmOn"), _B("ranked"), _B("request"), _B("castleReq"),
    _B("donate"), _B("gemDon"), _B("bbOn"), _B("mvOn"),
    _B("rwCollect"), _B("rwDaily"), _B("rwFree"), _B("rwGraves"),
    _B("snOn"), _B("statsOn", True), _B("bbFF"), _B("beOn"),
    _B("capAuto"), _B("cpForgeClaim"), _B("cpForgeCraft"), _B("cpContrib"),
    _B("gamesAuto"), _B("apprentice"), _B("labAsst"),
    _B("donTroops"), _B("donSpells"), _B("donSiege"), _B("donSuper"),
    _B("bbWalls"), _B("clock", True), _B("bbGems"), _B("bbColl", True),
    _B("cart"), _B("maxLvl"), _B("removeU", True),
    Field("upKeep", "int", 0, min_value=0),
    Field("bbEvery", "int", 240, min_value=0),
    _B("bbBusy"), _B("Farming"), _B("Ranked"),
    # G5 (BLUEPRINT_V031 §3): Shizuku master gate + capture/input method.
    # shizukuEnabled defaults OFF — the user enables it after pairing
    # (docs/SETTINGS_DEFAULTS.md rationale); captureMethod/inputMethod
    # default "auto" (Shizuku when ready, consent/a11y path otherwise).
    _B("shizukuEnabled"),
    Field("captureMethod", "str", "auto", enum=("auto", "screencap", "projection")),
    Field("inputMethod", "str", "auto", enum=("auto", "input", "accessibility")),
]

EXTRAS_FIELDS = [Field("shop_free_gift", "bool", False)]

MANAGER_FIELDS = [
    Field("frida_ports.0", "int", 41403, min_value=0),
    Field("frida_ports.1", "int", 41413, min_value=0),
    Field("frida_ports.2", "int", 41367, min_value=0),
    Field("frida_ports.3", "int", 41433, min_value=0),
    Field("auto_fix_root", "bool", True),
    Field("frida_port_base", "int", 0, min_value=0),  # 0 = auto (base+10*idx, next-free)
    Field("keep_performance", "bool", False),
    Field("memu_install_dir", "str", ""),
    Field("adb_path", "str", ""),
    Field("scan_fixed_drives", "bool", True),
    Field("scan_depth", "int", 3, min_value=0),
]

VILLAGE_FILES = ("settings.json", "village.json", "reads.json", "upgrades.json",
                 "bb-upgrades.json", "bb-status.json", "capital-status.json",
                 "clan-games-status.json", "stats.jsonl")


def get_path(data: dict, path: str, default=None):
    cur = data
    for part in path.split("."):
        if not isinstance(cur, dict) or part not in cur:
            return default
        cur = cur[part]
    return cur


def set_path(data: dict, path: str, value) -> None:
    parts = path.split(".")
    cur = data
    for part in parts[:-1]:
        cur = cur.setdefault(part, {})
    cur[parts[-1]] = value


def defaults_nested(fields) -> dict:
    out: dict = {}
    for f in fields:
        set_path(out, f.path, copy.deepcopy(f.default))
    return out


def bot_defaults() -> dict:
    d = defaults_nested(BOT_FIELDS)
    d["upgrades"]["helper_settings"] = {}  # empty container in bot.example.json (non-leaf)
    return d


def prefs_defaults() -> dict:
    return defaults_nested(PREF_FIELDS)


def app_settings_defaults() -> dict:
    return {"prefs": prefs_defaults(), "derived": {"villages": []}}


def extras_defaults() -> dict:
    return defaults_nested(EXTRAS_FIELDS)


def manager_defaults() -> dict:
    return defaults_nested(MANAGER_FIELDS)


def village_json_defaults(account: str = "") -> dict:
    return {"name": "", "row": 0, "profile": 1, "account": account}


def deep_merge(base: dict, overlay: dict) -> dict:
    """New dict: overlay wins; dicts merge recursively, lists/scalars replace."""
    out = copy.deepcopy(base)
    for k, v in (overlay or {}).items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = deep_merge(out[k], v)
        else:
            out[k] = copy.deepcopy(v)
    return out


def _check(f: Field, value, label: str) -> None:
    ok = {"bool": isinstance(value, bool),
          "int": isinstance(value, int) and not isinstance(value, bool),
          "str": isinstance(value, str),
          "list[int]": isinstance(value, list) and all(
              isinstance(x, int) and not isinstance(x, bool) for x in value)}.get(f.type, False)
    if not ok:
        raise ValueError(f"{label}.{f.path}: expected {f.type}, got {type(value).__name__}")
    if f.enum is not None and value not in f.enum:
        raise ValueError(f"{label}.{f.path}: {value!r} not in {f.enum}")
    if f.min_value is not None and isinstance(value, int) and value < f.min_value:
        raise ValueError(f"{label}.{f.path}: {value} < {f.min_value}")


def validate(data: dict, fields, label: str) -> dict:
    """Type/enum/range-check every schema field present in data; return data."""
    if not isinstance(data, dict):
        raise ValueError(f"{label}: expected object, got {type(data).__name__}")
    for f in fields:
        v = get_path(data, f.path, None)
        if v is not None:
            _check(f, v, label)
    return data


def leaf_paths(data: dict, prefix: str = "") -> list:
    """JSON leaf paths; list elements expand as path[i] (checklist counting)."""
    out = []
    for k, v in data.items():
        p = f"{prefix}.{k}" if prefix else k
        if isinstance(v, dict) and v:
            out += leaf_paths(v, p)
        elif isinstance(v, list):
            out += [f"{p}[{i}]" for i in range(len(v))] or [p]
        else:
            out.append(p)
    return out
