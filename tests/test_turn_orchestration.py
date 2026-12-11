"""Turn orchestration: settings re-read mid-run, checkpoint/resume guard,
control pause/stop at step boundaries, Phase A gate regressions."""
from feature_fixtures import clearing_device, eff, make_screen

from core.checkpoint import Checkpoint
from core.control import BotControl, ControlState
from core.device import MockDevice
from core.settings_map import merge_settings
from core.settings_store import SettingsStore
from core.turn import TurnLoop
from core.village_profiles import VillageProfiles


def test_settings_reread_mid_run(tmp_path):
    store = SettingsStore(tmp_path / "s")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store, sleeper=lambda _s: None)
    r1 = loop.run_turn()
    assert [r for r in r1 if r.step == "collect"][0].status == "done"
    # mid-run edit: turn collect off, next turn must skip it
    bot = store.load_bot()
    bot["collect"]["on"] = False
    store.save_bot(bot)
    dev2 = clearing_device(img, ["collector_gold"])
    loop.device = dev2
    r2 = loop.run_turn()
    assert [r for r in r2 if r.step == "collect"][0].status == "skipped"
    assert dev2.taps == []


def test_checkpoint_blocks_blind_spend_repeat(tmp_path):
    store = SettingsStore(tmp_path / "s")
    vp = VillageProfiles(tmp_path / "s")
    vp.ensure("acc_a")
    cp = Checkpoint(vp.dir("acc_a") / "checkpoint.json")
    cp.mark_started("donate")  # crashed mid-spend
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    village_profiles=vp, account="acc_a", checkpoint=cp, sleeper=lambda _s: None)
    res = loop.run_turn()
    donate = [r for r in res if r.step == "donate"][0]
    assert donate.status == "skipped" and "watchdog" in donate.detail
    # after a clean done, the guard lifts
    cp.mark_done("donate")
    res2 = loop.run_turn()
    donate2 = [r for r in res2 if r.step == "donate"][0]
    assert donate2.status == "skipped" and "watchdog" not in donate2.detail  # gate off instead


def test_control_pause_at_boundary(tmp_path):
    store = SettingsStore(tmp_path / "s")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    control = BotControl()
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    control=control, sleeper=lambda _s: None)
    # Pause requested mid-turn (after the first tap) takes effect at the
    # next step boundary: collect finishes, later steps do not run.
    orig_tap = dev.on_tap
    def pause_after_tap(d, x, y):
        orig_tap(d, x, y)
        control.request_pause()
    dev.on_tap = pause_after_tap
    res = loop.run_turn()
    assert control.state is ControlState.PAUSED
    assert any(r.step == "collect" for r in res)
    assert all(r.step != "donate" for r in res)  # stopped before later steps
    control.resume()
    dev.on_tap = orig_tap
    res2 = loop.run_turn()
    assert any(r.step == "collect" for r in res2)


def test_phase_a_maxlvl_never_writes_bool_into_int():
    """Gate fix: prefs.maxLvl (bool) must not land in walls.to_level (int)."""
    e = merge_settings({}, {"prefs": {"maxLvl": True}})
    assert e["builder_base"]["walls"]["to_level"] == 5
    assert isinstance(e["builder_base"]["walls"]["to_level"], int)
    assert e["_prefs"]["maxLvl"] is True  # still available as a filter flag
    e2 = merge_settings({}, {"prefs": {"maxLvl": False}})
    assert e2["builder_base"]["walls"]["to_level"] == 5


def test_phase_a_type_guard_blocks_mismatched_pref():
    """A bool pref mapped to an int bot field is dropped by the type guard."""
    from core.settings_map import _type_ok
    assert _type_ok("builder_base.walls.to_level", True) is False
    assert _type_ok("builder_base.walls.to_level", 7) is True
    assert _type_ok("donate.on", True) is True
    assert _type_ok("donate.on", 1) is False


def test_botloop_per_village_reread(tmp_path):
    """BotLoop with VillageProfiles: per-step village file wins, edits apply."""
    from core.bot_loop import BotLoop
    store = SettingsStore(tmp_path / "s")
    vp = VillageProfiles(tmp_path / "s")
    vp.ensure("acc_a")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    loop = BotLoop(dev, {"collector_gold": tpl["collector_gold"]}, threshold=0.9,
                   settings_store=store, village_profiles=vp, account="acc_a",
                   gates={"collector_gold": "collect.on"})
    assert loop.run_once() is not None  # collect.on default True
    # edit the village file mid-run: collect off for this village only
    v = vp.load_settings("acc_a")
    v["collect"]["on"] = False
    vp.save_settings("acc_a", v)
    dev2 = clearing_device(img, ["collector_gold"])
    loop.device = dev2
    assert loop.run_once() is None and dev2.taps == []
