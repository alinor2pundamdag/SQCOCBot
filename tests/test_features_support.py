"""B3 support: Watchdog, Connection Guard, Emulator Claims, Stats Book,
License-Integrity (local only), Native Workers equivalents."""
import json

from feature_fixtures import clearing_device, eff, make_screen

from core.features import (ConnectionGuardStep, EmulatorClaimsStep,
                           InstanceClaims, LicenseIntegrityStep, StatsBook,
                           StatsBookStep, Watchdog, WatchdogStep, WorkersStep,
                           check_key_format, verify_assets)
from core.features._base import StepContext
from core.features.workers import (ActionsWorker, NavigationWorker,
                                   PlannerWorker, StateReaderWorker)


def ctx(dev, settings, templates, **kw):
    return StepContext(device=dev, settings=settings, templates=templates,
                       threshold=0.9, **kw)


def test_watchdog_crash_rules():
    wd = Watchdog(restart_after_crash=True)
    assert wd.record_crash("collect", now=1000.0) == "recovered"
    assert wd.record_crash("collect", now=1010.0) == "step_disabled"
    assert wd.is_disabled("collect")
    wd2 = Watchdog(restart_after_crash=True)
    wd2.record_crash("a", now=0.0)
    wd2.record_crash("b", now=10.0)
    assert wd2.record_crash("c", now=20.0) == "loop_stop"  # 3 in 15 min
    wd3 = Watchdog(restart_after_crash=False)
    assert wd3.record_crash("collect", now=0.0) == "stopped_off"
    # resume rules: never blindly repeat a started spending step; battle waits
    assert wd.should_resume_step("donate", {"last_step": "donate",
                                            "last_status": "started"}) is False
    assert wd.should_resume_step("donate", {"last_step": "donate",
                                            "last_status": "done"}) is True
    assert wd.should_resume_step("collect", {"in_battle": True}) is False
    assert wd.boot_should_start({"wdBoot": True}, was_running=True) is True
    assert wd.boot_should_start({"wdBoot": False}, was_running=True) is False


def test_watchdog_step():
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    s = eff(**{"watchdog__restart_after_crash": True})
    s["_watchdog"] = Watchdog()
    s["_checkpoint"] = {"last_step": "donate", "last_status": "started"}
    r = WatchdogStep().execute(ctx(dev, s, tpl))
    assert r.status == "done" and "resume:donate=False" in r.actions
    assert dev.taps == []  # policy only, no device action


def test_connection_guard():
    names = ["disconnect_dialog", "reconnect_button"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    r = ConnectionGuardStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "done" and len(dev.taps) == 1
    assert "reconnect:disconnect_dialog" in r.actions
    # no dialog -> no taps
    img2, tpl2 = make_screen(["home_village"])
    tpl2["disconnect_dialog"] = tpl["disconnect_dialog"]
    dev2 = clearing_device(img2, ["home_village"])
    r2 = ConnectionGuardStep().execute(ctx(dev2, eff(), tpl2))
    assert r2.status == "done" and dev2.taps == []


def test_emulator_claims_book_and_step(tmp_path):
    book = InstanceClaims(tmp_path / "claims.json")
    assert book.claim(0, "bot-a") is True
    assert book.claim(0, "bot-b") is False  # locked to bot-a
    assert book.claim(0, "bot-b", force=True) is True  # take-over
    assert book.owner(0) == "bot-b"
    assert book.free_slots() == [1, 2, 3]
    assert book.release(0, "bot-a") is False  # not the owner
    assert book.release(0, "bot-b") is True
    assert book.owner(0) is None
    # on-screen step gated by prefs.emClaim
    img, tpl = make_screen(["instance_claim_button"])
    dev = clearing_device(img, ["instance_claim_button"])
    r = EmulatorClaimsStep().execute(ctx(dev, eff(), tpl))
    assert r.status == "skipped" and dev.taps == []
    dev2 = clearing_device(img, ["instance_claim_button"])
    on = eff(prefs={"emClaim": True})
    r2 = EmulatorClaimsStep().execute(ctx(dev2, on, tpl))
    assert r2.status == "done" and len(dev2.taps) == 1


def test_stats_book_record_load_reset(tmp_path):
    path = tmp_path / "acc" / "stats.jsonl"
    book = StatsBook(path)
    book.record("home_attack", account="acc_a", gold=1000, elixir=500)
    book.record("donated", account="acc_a")
    s = book.summary()
    assert s["counts"]["home_attack"] == 1 and s["loot"]["gold"] == 1000
    loaded = StatsBook.load(path)
    assert loaded.summary()["counts"]["donated"] == 1
    loaded.reset()
    assert loaded.summary()["events"] == 0
    # step gated by prefs.statsOn
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    off = eff(prefs={"statsOn": False})
    r = StatsBookStep().execute(ctx(dev, off, tpl, stats=book))
    assert r.status == "skipped"
    on = eff(prefs={"statsOn": True})
    r2 = StatsBookStep().execute(ctx(dev, on, tpl, stats=book))
    assert r2.status == "done"


def test_license_integrity_local_only(tmp_path):
    assert check_key_format(None) is True
    assert check_key_format("SQCOC-ABCD-1234-EFGH") is True
    assert check_key_format("bogus") is False
    # asset verification against a synthetic manifest
    assets = tmp_path / "assets"
    assets.mkdir()
    (assets / "a.txt").write_text("hello", encoding="utf-8")
    import hashlib
    digest = hashlib.sha256(b"hello").hexdigest()
    (assets / "MANIFEST.json").write_text(
        json.dumps({"files": {"a.txt": digest}}), encoding="utf-8")
    rep = verify_assets(assets)
    assert rep["ok"] is True and rep["checked"] == 1
    (assets / "a.txt").write_text("tampered", encoding="utf-8")
    rep2 = verify_assets(assets)
    assert rep2["ok"] is False and rep2["mismatch"] == ["a.txt"]
    # step: no server contacted, reports local result only
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    s = eff()
    s["_assets_root"] = str(assets)
    r = LicenseIntegrityStep().execute(ctx(dev, s, tpl))
    assert r.status == "failed"  # tampered asset detected
    assert "no server" in r.detail


def test_workers_chain():
    names = ["army_ready_marker", "home_village", "popup_close"]
    img, tpl = make_screen(names)
    dev = clearing_device(img, names)
    c = ctx(dev, eff(**{"collect__on": True, "donate__on": True}), tpl)
    state = StateReaderWorker().read(c)
    assert state["army_ready_marker"] is True and state["home_village"] is True
    plan = PlannerWorker().plan(c.settings)
    assert plan == ["collect", "donate"]  # gated steps only, in order
    n = ActionsWorker().execute(dev, [{"kind": "tap", "x": 5, "y": 6},
                                      {"kind": "swipe", "x1": 1, "y1": 2,
                                       "x2": 3, "y2": 4}])
    assert n == 2 and dev.taps == [(5, 6)]
    assert NavigationWorker().go_home(c) is True
    r = WorkersStep().execute(c)
    assert r.status == "done" and c.settings["_plan"] == ["collect", "donate"]
