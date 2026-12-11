import json
from pathlib import Path

from core import settings_schema as S
from core.bot_loop import BotLoop, MockDevice
from core.settings_map import merge_settings, reorder_villages
from core.settings_store import SettingsStore

ROOT = Path(__file__).resolve().parent.parent


def test_prefs_override_bot():
    app = {"prefs": {"farmOn": True, "gemDon": True, "bbEvery": 60, "removeU": False}}
    eff = merge_settings({}, app)
    assert eff["attacks"]["on"] is True
    assert eff["donate"]["gem_donations"] is True
    assert eff["builder_base"]["every_minutes"] == 60
    assert eff["request"]["settings"]["remove"] == "keep"


def test_village_wins_over_prefs():
    app = {"prefs": {"farmOn": True}}
    eff = merge_settings({}, app, {"attacks": {"on": False}})
    assert eff["attacks"]["on"] is False


def test_golden_merge_example():
    golden = json.loads((ROOT / "tests" / "fixtures" / "settings_golden.json").read_text())
    eff = merge_settings({}, golden["merged_example"])
    assert eff["attacks"]["on"] is True and eff["donate"]["gem_donations"] is True
    assert eff["builder_base"]["every_minutes"] == 60
    assert eff["_prefs"]["theme"] == "blue"


def test_reorder_keeps_account_settings():
    app = {"prefs": {}, "derived": {"villages": [
        {"account": "a", "profile": 1}, {"account": "b", "profile": 2}]}}
    out = reorder_villages(app, ["b", "a"])
    assert [r["account"] for r in out["derived"]["villages"]] == ["b", "a"]
    assert out["derived"]["villages"][0]["profile"] == 2  # settings travel with account


def test_botloop_rereads_settings_each_step(tmp_path):
    store = SettingsStore(tmp_path)
    loop = BotLoop(MockDevice(screen=None), {}, settings_store=store)
    loop.load_settings()
    assert loop.effective_settings["donate"]["on"] is False
    bot = store.load_bot(); bot["donate"]["on"] = True; store.save_bot(bot)
    loop.load_settings()  # mid-run edit picked up, no cache
    assert loop.effective_settings["donate"]["on"] is True


def test_botloop_gate_blocks_tap(tmp_path, scene):
    img, tpl = scene
    store = SettingsStore(tmp_path)
    dev = MockDevice(screen=img)
    loop = BotLoop(dev, {"target": tpl}, threshold=0.9, settings_store=store,
                   gates={"target": "donate.on"})
    assert loop.run_once() is None and dev.taps == []  # donate.on default False
    bot = store.load_bot(); bot["donate"]["on"] = True; store.save_bot(bot)
    assert loop.run_once() is not None and len(dev.taps) == 1
