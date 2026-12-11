"""B2 helpers: Helper Hut, Hero Gear, Recording/Replay/Share, Battle
Conditions, BB Upgrades, Forge+Give, Rewards, Multi-Village orchestration."""
import json

from feature_fixtures import clearing_device, eff, make_screen

from core.device import MockDevice
from core.features import (AttackPlan, BattleConditionsStep, BbUpgradesStep,
                           ForgeStep, HelperHutStep, HeroGearStep,
                           RecordingDevice, RewardsStep, should_end_battle)
from core.features._base import StepContext
from core.features.attack_record import AttackRecordStep


def ctx(dev, settings, templates):
    return StepContext(device=dev, settings=settings, templates=templates,
                       threshold=0.9)


def test_helper_hut_gate_and_start():
    names = ["helper_hut_button", "apprentice_start_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = HelperHutStep().execute(ctx(dev, eff(), tpl))  # helper_hut default False
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"upgrades__helper_hut": True})
    r2 = HelperHutStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 2


def test_hero_gear_gate_and_swap():
    names = ["hero_gear_button", "gear_swap_button", "gear_confirm_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = HeroGearStep().execute(ctx(dev, eff(), tpl))  # upgrades.on default False
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"upgrades__on": True})
    r2 = HeroGearStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and "swapped=1" in r2.detail and len(dev2.taps) == 3


def test_attack_record_replay_share(tmp_path):
    inner = MockDevice(screen=None)
    rec = RecordingDevice(inner)
    rec.tap(10, 20)
    rec.swipe(1, 2, 3, 4, 250)
    plan = rec.plan
    plan.name = "Test Raid"
    plan.town_hall = 15
    assert len(plan.actions) == 2
    assert plan.health()["shareable"] is False  # not tested yet
    plan.mark_tested(3, 100)
    assert plan.health()["shareable"] is True
    path = plan.export_file(tmp_path / "raid.sattack")
    loaded = AttackPlan.import_file(path)
    assert loaded.name == "Test Raid" and loaded.town_hall == 15
    assert loaded.actions[0]["kind"] == "tap"
    dev = MockDevice(screen=None)
    n = loaded.replay(dev)
    assert n == 2 and dev.taps == [(10, 20)] and len(dev.swipes) == 1
    # step replay via settings
    settings = eff(**{"attacks__on": True})
    settings["_attack_plan"] = loaded
    dev2 = MockDevice(screen=None)
    r = AttackRecordStep().execute(ctx(dev2, settings, {}))
    assert r.status == "done" and r.taps == 2
    # gate off
    dev3 = MockDevice(screen=None)
    r3 = AttackRecordStep().execute(ctx(dev3, eff(), {}))
    assert r3.status == "skipped" and dev3.taps == []


def test_battle_conditions_rules():
    img, tpl = make_screen(["end_battle_button", "fast_forward_button"])
    dev = clearing_device(img, ["end_battle_button", "fast_forward_button"])
    s = eff()
    assert should_end_battle(ctx(dev, s, tpl), loot_gained=999999) is False
    s2 = eff(**{"attacks__end_loot_target": 1000})
    assert should_end_battle(ctx(dev, s2, tpl), loot_gained=1500) is True
    assert should_end_battle(ctx(dev, s2, tpl), loot_gained=1500, ranked=True) is False
    s3 = eff(**{"attacks__end_when_no_troops": True})
    assert should_end_battle(ctx(dev, s3, tpl), troops_left=0) is True
    s4 = eff(**{"attacks__end_after_3stars": True})
    assert should_end_battle(ctx(dev, s4, tpl), stars=3) is True
    # step: fast-forward pref taps the button; end only when rule fires
    s5 = eff(prefs={"bbFF": True}, **{"attacks__end_loot_target": 1000})
    s5["_battle_state"] = {"loot_gained": 2000, "troops_left": 5, "stars": 1}
    dev2 = clearing_device(img, ["end_battle_button", "fast_forward_button"])
    r = BattleConditionsStep().execute(ctx(dev2, s5, tpl))
    assert r.status == "done" and len(dev2.taps) == 2


def test_bb_upgrades_and_walls():
    names = ["bb_upgrade_button", "bb_upgrade_confirm_button", "bb_wall_button",
             "bb_wall_pay_gold"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = BbUpgradesStep().execute(ctx(dev, eff(), tpl))  # both gates default OFF
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"builder_base__upgrades": True})
    r2 = BbUpgradesStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 2
    dev3 = clearing_device(img, names)
    on3 = eff(**{"builder_base__walls__on": True,
                 "builder_base__walls__pay": "gold",
                 "builder_base__walls__to_level": 5})
    r3 = BbUpgradesStep().execute(ctx(dev3, on3, tpl))
    assert r3.status == "done" and len(dev3.taps) == 2  # wall + pay gold


def test_forge_claim_craft_give():
    names = ["forge_button", "forge_claim_button", "capital_contribute_button",
             "capital_contribute_confirm_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = ForgeStep().execute(ctx(dev, eff(), tpl))  # all prefs default OFF
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(prefs={"cpForgeClaim": True, "cpContrib": True})
    r2 = ForgeStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 4  # forge + claim + give + confirm


def test_rewards_gates():
    names = ["daily_reward_button", "star_bonus_button", "shop_free_gift_button",
             "rate_never_button", "popup_close"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = RewardsStep().execute(ctx(dev, eff(), tpl))  # rw* default OFF
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(prefs={"rwDaily": True, "rwCollect": True, "rwFree": True})
    r2 = RewardsStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done"
    assert "claim_daily" in r2.actions and "claim_free_gift" in r2.actions
    assert "rate_never" in r2.actions


def test_multi_village_turn_loop(tmp_path):
    """TurnLoop over 2 villages: each turn loads that village's settings."""
    from core.settings_store import SettingsStore
    from core.turn import TurnLoop
    from core.village_profiles import VillageProfiles

    store = SettingsStore(tmp_path / "settings")
    vp = VillageProfiles(tmp_path / "settings")
    vp.ensure("acc_a")
    vp.ensure("acc_b")
    # acc_b has collect OFF in its own file; acc_a keeps default ON.
    b = vp.load_settings("acc_b")
    b["collect"]["on"] = False
    vp.save_settings("acc_b", b)
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    village_profiles=vp, account="acc_a", sleeper=lambda _s: None)
    res_a = loop.run_turn()
    collect_a = [r for r in res_a if r.step == "collect"][0]
    assert collect_a.status == "done" and collect_a.taps == 1
    taps_after_a = len(dev.taps)
    loop.account = "acc_b"
    res_b = loop.run_turn()
    collect_b = [r for r in res_b if r.step == "collect"][0]
    assert collect_b.status == "skipped"  # per-village file wins
    assert len(dev.taps) == taps_after_a
