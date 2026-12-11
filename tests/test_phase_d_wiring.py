"""Phase D wiring (Python side): capture -> template load -> loop -> device.

End-to-end with synthetic frames: TemplateLoader decodes .webp assets,
TurnLoop.run_loop drives steps against a MockDevice (the capture stand-in),
per-step settings re-read + checkpoint-only-when-running + pause-at-boundary
semantics match the Kotlin BotLoop (BotLoop.kt runLoop). Kotlin-side proof:
kotlinc full-tree compile (see docs/ARCHITECTURE.md Phase D) + the static
wiring checks at the bottom of this file.
"""
from __future__ import annotations

import json
import threading
import time
from pathlib import Path

from feature_fixtures import clearing_device, make_screen

from core.checkpoint import Checkpoint
from core.control import BotControl, ControlState
from core.device import MockDevice
from core.settings_store import SettingsStore
from core.template_loader import TemplateLoader
from core.turn import TurnLoop
from core.village_profiles import VillageProfiles

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


def _write_webp(path: Path, color=(200, 30, 30)):
    from PIL import Image, ImageDraw
    path.parent.mkdir(parents=True, exist_ok=True)
    img = Image.new("RGB", (24, 18), color)
    d = ImageDraw.Draw(img)
    d.rectangle([4, 4, 19, 13], fill=(30, 200, 30))
    img.save(path, "WEBP")


# ---------------------------------------------------------------- loader

def test_loader_decodes_and_caches(tmp_path):
    _write_webp(tmp_path / "images" / "icons" / "collector_gold.webp")
    loader = TemplateLoader(tmp_path)
    a = loader.load("collector_gold")
    b = loader.load("collector_gold")
    assert a is not None and a is b  # cached by name
    assert loader.path_for("collector_gold") is not None


def test_loader_missing_is_logged_and_skipped(tmp_path, caplog):
    loader = TemplateLoader(tmp_path)
    assert loader.load("no_such_template") is None
    assert "no_such_template" in loader.missing
    assert loader.load_all(["no_such_template"]) == {}  # no crash


def test_loader_undecodable_is_skipped(tmp_path):
    bad = tmp_path / "images" / "broken.webp"
    bad.parent.mkdir(parents=True, exist_ok=True)
    bad.write_bytes(b"not a webp")
    loader = TemplateLoader(tmp_path)
    assert loader.load("broken") is None
    assert "broken" in loader.missing


def test_loader_override_wins(tmp_path):
    _write_webp(tmp_path / "images" / "x.webp", color=(10, 10, 10))
    _write_webp(tmp_path / "templates" / "x.webp", color=(250, 250, 250))
    loader = TemplateLoader(tmp_path)
    assert "templates" in str(loader.path_for("x"))


# ------------------------------------------------------- end-to-end loop

def test_capture_loop_device_end_to_end(tmp_path):
    """Synthetic frames -> loader templates -> TurnLoop -> MockDevice taps."""
    _write_webp(tmp_path / "images" / "collector_gold.webp")
    loader = TemplateLoader(tmp_path)
    img, tpl = make_screen(["collector_gold"])
    templates = loader.load_all(["collector_gold"])
    templates.update(tpl)  # synthetic patches for the rest of the turn
    store = SettingsStore(tmp_path / "s")
    dev = clearing_device(img, ["collector_gold"])
    loop = TurnLoop(dev, templates=templates, threshold=0.9, settings_store=store, sleeper=lambda _s: None)
    loop.control.start()  # BotUiState.startService does this before the loop thread
    seen = []
    out = loop.run_loop(max_turns=1, on_step=seen.append)
    collect = [r for r in out if r.step == "collect"][0]
    assert collect.status == "done" and collect.taps > 0
    assert dev.taps  # device received real taps through the loop
    assert any(r.step == "collect" for r in seen)  # on_step fired per result


def test_run_loop_pause_parks_and_resume_continues(tmp_path):
    """Pause at step boundary parks the loop; resume continues SAME loop."""
    store = SettingsStore(tmp_path / "s")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    control = BotControl()
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    control=control, sleeper=lambda _s: None)
    control.start()
    control.request_pause()
    # at_step_boundary flips to PAUSED; run_loop parks instead of exiting
    results: dict = {}

    def run():
        results["out"] = loop.run_loop(max_turns=1)

    t = threading.Thread(target=run, daemon=True)
    t.start()
    time.sleep(0.3)
    # Parked on the pause peek: thread alive, no turn results yet.
    # (state flips to PAUSED at the next step boundary inside run_turn.)
    assert t.is_alive()
    assert loop.results == []
    control.resume()
    t.join(timeout=5)
    assert not t.is_alive()
    assert any(r.step == "collect" for r in results["out"])


def test_run_loop_end_battle_stops_after_step(tmp_path):
    store = SettingsStore(tmp_path / "s")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    control = BotControl()
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    control=control, sleeper=lambda _s: None)
    control.start()
    control.request_end_battle()
    out = loop.run_loop(max_turns=5)
    assert out == []  # consumed before the first turn: nothing ran


def test_checkpoint_only_when_step_runs(tmp_path):
    """Gate-off spending step must not overwrite a crash checkpoint."""
    store = SettingsStore(tmp_path / "s")
    vp = VillageProfiles(tmp_path / "s")
    vp.ensure("acc_a")
    cp = Checkpoint(vp.dir("acc_a") / "checkpoint.json")
    cp.mark_started("donate")  # crash checkpoint
    img, tpl = make_screen(["home_village"])
    dev = clearing_device(img, ["home_village"])
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store,
                    village_profiles=vp, account="acc_a", checkpoint=cp, sleeper=lambda _s: None)
    loop.run_turn()  # donate gate OFF by default
    assert cp.data.get("last_step") == "donate"
    assert cp.data.get("last_status") == "started"  # untouched by gate-off run


def test_per_step_settings_reread_in_loop(tmp_path):
    """Mid-run edit applies at the next step start (no cross-step cache)."""
    store = SettingsStore(tmp_path / "s")
    img, tpl = make_screen(["collector_gold"])
    dev = clearing_device(img, ["collector_gold"])
    loop = TurnLoop(dev, templates=tpl, threshold=0.9, settings_store=store, sleeper=lambda _s: None)
    r1 = loop.run_turn()
    assert [r for r in r1 if r.step == "collect"][0].status == "done"
    bot = store.load_bot()
    bot["collect"]["on"] = False
    store.save_bot(bot)
    dev2 = clearing_device(img, ["collector_gold"])
    loop.device = dev2
    r2 = loop.run_turn()
    assert [r for r in r2 if r.step == "collect"][0].status == "skipped"
    assert dev2.taps == []


# ------------------------------------------- Kotlin wiring (static proof)

def _kt(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def test_kotlin_capture_service_wires_loop():
    src = _kt("CaptureService.kt")
    # "IShellScreencap.Stub" is the AIDL-generated binder base (G3 S1),
    # not placeholder code — strip it before the no-stub guard.
    src = src.replace("IShellScreencap.Stub", "")
    assert "TODO" not in src and "stub" not in src.lower()
    assert "TemplateLoader" in src and "loadAll" in src
    assert "BotLoop(" in src and "runLoop" in src
    assert "AndroidDevice" in src and "latestFrame" in src
    assert "BotUiState.control" in src  # SAME shared control instance
    assert "ACTION_RESUME" in src and "ACTION_END_BATTLE" in src
    assert "botloop" in src and "capture" in src  # real threads


def test_kotlin_template_loader_names_match_steps():
    loader_src = _kt("TemplateLoader.kt")
    steps_src = _kt("BotSteps.kt")
    import re
    names = set(re.findall(r'"([a-z0-9_]+)"', loader_src.split("TEMPLATE_NAMES")[1]))
    used = set(re.findall(r'(?:find|tapTemplate|tapIfPresent)\("([a-z0-9_]+)"', steps_src))
    used |= set(re.findall(r'"([a-z0-9_]+)" in ctx\.templates', steps_src))
    assert used <= names, f"steps use templates not in TEMPLATE_NAMES: {sorted(used - names)}"


def test_kotlin_low_fixes_present():
    ui = _kt("ui/UiCommon.kt")
    assert "revert" in ui and "guardDestructive" in ui  # KDoc matches reality
    pages3 = _kt("ui/Pages3.kt")
    assert "guardDestructive(R.string.stx_reset)" in pages3
    assert "guardDestructive(R.string.lg_clear)" in pages3
    assert "BotUiState.pause()" in pages3 and "BotUiState.resume()" in pages3
    assert "stats_period" in pages3  # real period filter
    mgr = _kt("ui/BotManager.kt")
    assert '"*"' not in mgr and "moveVillageToFront" in mgr  # no append hack
    assert "AlertDialog" in mgr  # rename prompt dialog


def test_kotlin_boot_receiver_wired():
    src = _kt("BootReceiver.kt")
    assert "BOOT_COMPLETED" in src and "wdBoot" in src
    manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text()
    assert "BootReceiver" in manifest and "RECEIVE_BOOT_COMPLETED" in manifest


def test_no_todo_in_wiring_path():
    for name in ["CaptureService.kt", "BotLoop.kt", "TemplateLoader.kt",
                 "BotUiState.kt", "OverlayController.kt", "BootReceiver.kt",
                 "BotAccessibilityService.kt"]:
        src = _kt(name)
        assert "TODO" not in src, name
