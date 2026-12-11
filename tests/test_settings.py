import json
import re
from pathlib import Path

import pytest

from core import settings_schema as S
from core.settings_store import SettingsStore

ROOT = Path(__file__).resolve().parent.parent
CHECKLIST = ROOT / "docs" / "FULL_PARITY_CHECKLIST.md"
GOLDEN = ROOT / "tests" / "fixtures" / "settings_golden.json"


NON_BOT = {"bot.json", "derived.villages", "reads.json", "stats.jsonl",
           "upgrades.json", "village.json", "settings.json"}


def checklist_bot_keys():
    text = CHECKLIST.read_text(encoding="utf-8").split("## 2.")[0]
    keys = re.findall(r"`([a-z_]+(?:\.[A-Za-z0-9_ ]+)+)`", text)
    return {k for k in keys if not k.startswith(("prefs.", "manager.", "extras."))
            and k not in NON_BOT}


def checklist_pref_keys():
    text = CHECKLIST.read_text(encoding="utf-8").split("## 2.")[0]
    return set(re.findall(r"`prefs\.([A-Za-z]+)`", text))


def test_bot_schema_covers_checklist():
    have = {f.path for f in S.BOT_FIELDS}
    have |= {"villages.order[0]", "villages.order[1]"}
    have.discard("villages.order")
    missing = checklist_bot_keys() - have
    assert not missing, f"missing bot keys: {sorted(missing)}"


def test_pref_schema_covers_checklist():
    have = {f.path for f in S.PREF_FIELDS}
    assert checklist_pref_keys() <= have
    assert len(S.PREF_FIELDS) == 66  # 53 checklist + swipeNav (F2) + ocrOn/templatePack (F3) + 7 hardening (F5) + 3 Shizuku (G5)


def test_counts():
    assert len(S.BOT_FIELDS) == 44  # 45 checklist leaves; order list = 2 leaves
    assert len(S.EXTRAS_FIELDS) == 1
    assert len(S.MANAGER_FIELDS) == 11
    assert len(S.leaf_paths(S.bot_defaults())) == 46  # + empty helper_settings container


def test_spending_defaults_off():
    d = S.bot_defaults()
    for p in ("attacks.on", "donate.on", "donate.gem_donations", "request.on",
              "snacks.on", "upgrades.on", "upgrades.helper_hut",
              "builder_base.on", "builder_base.upgrades", "builder_base.walls.on",
              "villages.on"):
        assert S.get_path(d, p) is False, p
    assert S.get_path(d, "collect.on") is True
    assert S.get_path(d, "watchdog.restart_after_crash") is True


def test_assets_match_schema_and_golden():
    golden = json.loads(GOLDEN.read_text(encoding="utf-8"))
    for name, fname in (("bot", "bot.json"), ("app", "app-settings.json"),
                        ("extras", "extras.json"), ("manager", "manager.json")):
        on_disk = json.loads((ROOT / "assets" / "settings" / fname).read_text(encoding="utf-8"))
        assert on_disk == golden[name], fname


def test_store_roundtrip_and_missing_file(tmp_path):
    store = SettingsStore(tmp_path)
    assert store.load_bot() == S.bot_defaults()  # missing file -> defaults
    bot = store.load_bot()
    bot["donate"]["on"] = True
    store.save_bot(bot)
    assert store.load_bot()["donate"]["on"] is True
    assert not (tmp_path / "bot.json.tmp").exists()  # atomic rename cleaned up


def test_store_validation(tmp_path):
    store = SettingsStore(tmp_path)
    app = store.load_app()
    app["prefs"]["theme"] = "purple"
    with pytest.raises(ValueError):
        store.save_app(app)
    bot = store.load_bot()
    bot["attacks"]["per_turn"] = "many"
    with pytest.raises(ValueError):
        store.save_bot(bot)


def test_example_defaults_match_shipped_example():
    """Every leaf present in shipped bot.example.json keeps its value."""
    ex = json.loads((ROOT / "assets" / "settings" / "bot.example.json").read_text(encoding="utf-8"))
    ours = S.bot_defaults()
    for leaf in S.leaf_paths(ex):
        if leaf in ("upgrades.helper_settings", "_note"):
            continue  # empty container / prose note, not a setting value
        assert S.get_path(ours, leaf) == S.get_path(ex, leaf), leaf
