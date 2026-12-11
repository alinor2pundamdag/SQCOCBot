"""B1 core loop steps: HomeReady, Collect, Snacks, Request, Donate,
Upgrades, Attacks, Capital, CapitalGold, BuilderBase, Ranked, Villages,
ClanGames — gate OFF = no taps; gate ON + template = expected actions."""
from feature_fixtures import BOXES, clearing_device, eff, make_screen

from core.features import (BuilderBaseStep, ClanGamesStep, CollectStep,
                           DonateStep, HomeAttacksStep, HomeReadyStep,
                           CapitalGoldStep, CapitalRaidsStep, MultiVillageStep,
                           RankedStep, RequestStep, SnacksStep, UpgradesStep)
from core.features._base import StepContext
from core.village_profiles import VillageProfiles


def ctx(dev, settings, templates):
    return StepContext(device=dev, settings=settings, templates=templates,
                       threshold=0.9)


def test_home_ready_already_home():
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    r = HomeReadyStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "done" and dev.taps == []


def test_home_ready_closes_popup_then_home():
    img, tpl = make_screen(["popup_close", "home_village"])
    dev = clearing_device(img, ["popup_close", "home_village"])
    # home marker present from the start would short-circuit; hide it first
    img2, tpl2 = make_screen(["popup_close"])
    dev = clearing_device(img2, ["popup_close"])
    tpl2["home_village"] = tpl["home_village"]  # template known, not on screen
    r = HomeReadyStep().execute(ctx(dev, eff(), tpl2))
    assert r.status == "not_found"  # popup closed, swipe, still no home marker
    assert len(dev.taps) == 1 and len(dev.swipes) == 1


def test_collect_gate_off_and_on():
    img, tpl = make_screen(["collector_gold", "collector_elixir"])
    dev = clearing_device(img, ["collector_gold", "collector_elixir"])
    r = CollectStep().execute(ctx(dev, eff(**{"collect__on": False}), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, ["collector_gold", "collector_elixir"])
    r2 = CollectStep().execute(ctx(dev2, eff(), tpl))  # collect.on default True
    assert r2.status == "done" and len(dev2.taps) == 2


def test_snacks_gate_and_per_snack():
    img, tpl = make_screen(["snack_bite"])
    dev = clearing_device(img, ["snack_bite"])
    r = SnacksStep().execute(ctx(dev, eff(), tpl))  # snacks.on default False
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, ["snack_bite"])
    on = eff(**{"snacks__on": True})
    r2 = SnacksStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 1
    dev3 = clearing_device(img, ["snack_bite"])
    off = eff(**{"snacks__on": True, "snacks__settings__snacks__Builder Bite": False})
    r3 = SnacksStep().execute(ctx(dev3, off, tpl))
    assert r3.status == "done" and dev3.taps == []  # per-snack off


def test_request_flow_and_gate():
    names = ["clan_castle", "request_button", "remove_unneeded_button",
             "request_send_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = RequestStep().execute(ctx(dev, eff(), tpl))  # request.on default False
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"request__on": True})
    r2 = RequestStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 4
    assert "send_request" in r2.actions


def test_donate_bounded_and_gem_gate():
    img, tpl = make_screen(["clan_chat_button", "donate_button"])
    dev = clearing_device(img, ["donate_button"])
    r = DonateStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    # chat button disappears after opening; donate button stays (more requests)
    dev2 = clearing_device(img, ["clan_chat_button"])
    on = eff(**{"donate__on": True, "donate__max_taps": 2})
    r2 = DonateStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 3  # chat + 2 donations (cap)


def test_upgrades_max_per_run():
    names = ["build_menu_button", "upgrade_button", "upgrade_confirm_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = UpgradesStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"upgrades__on": True})
    r2 = UpgradesStep().execute(ctx(dev2, on, tpl))
    assert r2.detail == "started=1" and len(dev2.taps) == 3


def test_home_attacks_gate_and_deploy():
    names = ["battle_button", "find_match_button", "attack_button",
             "deploy_point_left", "deploy_point_right"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = HomeAttacksStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"attacks__on": True})
    r2 = HomeAttacksStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and "attacks=1" in r2.detail and len(dev2.taps) >= 5


def test_capital_gate_and_attack():
    names = ["capital_button", "capital_attack_button",
             "capital_attacks_left_marker", "capital_deploy_point"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = CapitalRaidsStep().execute(ctx(dev, eff(), tpl))  # capAuto default False
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(prefs={"capAuto": True})
    r2 = CapitalRaidsStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and "raids=1" in r2.detail


def test_capital_gold_gate():
    names = ["capital_upgrade_button", "capital_upgrade_confirm_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = CapitalGoldStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"capital_gold__on": True})
    r2 = CapitalGoldStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 2


def test_builder_base_collect_only_and_gate():
    names = ["builder_boat_button", "clock_tower_button", "bb_attack_button",
             "bb_deploy_point", "return_home_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = BuilderBaseStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(**{"builder_base__on": True, "builder_base__visit": "collect_only"})
    r2 = BuilderBaseStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and "battles=0" in r2.detail
    dev3 = clearing_device(img, names)
    on2 = eff(**{"builder_base__on": True, "builder_base__visit": "star_bonus",
                 "builder_base__max_battles": 1})
    r3 = BuilderBaseStep().execute(ctx(dev3, on2, tpl))
    assert "battles=1" in r3.detail


def test_ranked_gate_and_army_ready():
    names = ["ranked_button", "ranked_attack_button", "army_ready_marker"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = RankedStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(prefs={"ranked": True})
    r2 = RankedStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 2
    # army not ready -> no attack
    img3, tpl3 = make_screen(["ranked_button", "ranked_attack_button"])
    tpl3["army_ready_marker"] = tpl["army_ready_marker"]
    dev3 = clearing_device(img3, ["ranked_button", "ranked_attack_button"])
    r3 = RankedStep().execute(ctx(dev3, on, tpl3))
    assert r3.status == "skipped" and dev3.taps == []


def test_villages_rotation(tmp_path):
    vp = VillageProfiles(tmp_path)
    for acc in ("acc_a", "acc_b", "acc_c"):
        vp.ensure(acc)
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    step = MultiVillageStep()
    c = StepContext(device=dev, settings=eff(), templates=tpl,
                    village_profiles=vp, account="acc_a")
    r = step.execute(c)  # villages.on default False
    assert r.status == "skipped"
    on = eff(**{"villages__on": True, "villages__order": ["acc_c", "acc_a", "acc_b"]})
    c2 = StepContext(device=dev, settings=on, templates=tpl,
                     village_profiles=vp, account="acc_a")
    r2 = step.execute(c2)
    assert r2.status == "done" and "switch_to:acc_b" in r2.actions


def test_clan_games_gate_and_live():
    names = ["clan_games_button", "clan_games_live_marker",
             "clan_games_challenge_button", "clan_games_deploy_point"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = ClanGamesStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, names)
    on = eff(prefs={"gamesAuto": True})
    r2 = ClanGamesStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and "played=1" in r2.detail
