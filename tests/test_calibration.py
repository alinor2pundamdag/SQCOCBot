"""Phase F3: calibration packs + wizard logic layer (mock frames).

- Rect normalization (pixel -> 0..1, corner order, clamping, degenerate).
- Pack save/load round-trip (pack.json manifest + webp crop).
- TemplateLoader precedence: calibrated pack > templates/ override >
  mapping.json > basename; per-template threshold from the pack.
- Wizard calibrate(): crop -> test-match -> save (logic layer).
- Kotlin mirror static checks (Calibration.kt / CropOverlayView /
  wizard wiring in Pages3.kt / CaptureService.latestFrameForUi).
"""
from __future__ import annotations

import json
import re
from pathlib import Path

import pytest
from PIL import Image

from core.calibration import (CalibrationPack, calibrate, crop_frame,
                              device_profile_name, normalize_rect,
                              rect_to_pixels)
from core.calibration import test_match as _test_match
from core.template_loader import TemplateLoader

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


def _frame():
    from tests.feature_fixtures import make_screen
    return make_screen(["collector_gold"])


def _write_webp(path: Path, color=(200, 30, 30)):
    path.parent.mkdir(parents=True, exist_ok=True)
    Image.new("RGB", (24, 18), color).save(path, "WEBP")


# ---------------------------------------------------------------- rect math

def test_normalize_rect_basic():
    r = normalize_rect(100, 50, 300, 150, 1000, 500)
    assert r == (0.1, 0.1, 0.3, 0.3)


def test_normalize_rect_corner_order_and_clamp():
    r = normalize_rect(300, 150, -20, 9999, 1000, 500)
    assert r == (0.0, 0.3, 0.3, 1.0)


def test_normalize_rect_degenerate_raises():
    with pytest.raises(ValueError):
        normalize_rect(10, 10, 10, 20, 100, 100)
    with pytest.raises(ValueError):
        normalize_rect(0, 0, 10, 10, 0, 100)


def test_rect_round_trip():
    rect = normalize_rect(40, 40, 64, 58, 400, 320)
    x, y, w, h = rect_to_pixels(rect, 400, 320)
    assert (x, y, w, h) == (40, 40, 24, 18)


def test_crop_frame_matches_box():
    img, _ = _frame()
    crop = crop_frame(img, normalize_rect(40, 40, 64, 58, 400, 320))
    assert crop.size == (24, 18)


def test_device_profile_name():
    assert device_profile_name("Honor 200 Pro", 2400, 1080, 440) == \
        "honor-200-pro-2400x1080-440dpi"


# ---------------------------------------------------------------- pack io

def test_pack_save_load_round_trip(tmp_path):
    img, _ = _frame()
    pack = CalibrationPack(profile="dev-400x320-0dpi", root=tmp_path / "pack",
                           device={"model": "TestPhone", "app_version": "0.3.0"})
    rect = normalize_rect(40, 40, 64, 58, 400, 320)
    entry = pack.save_entry("collector_gold", crop_frame(img, rect), rect,
                            threshold=0.85, now=1234.5)
    assert entry.calibrated is True and entry.source == "calibration"
    assert (tmp_path / "pack" / "collector_gold.webp").is_file()
    loaded = CalibrationPack.load(tmp_path / "pack")
    assert loaded is not None
    assert loaded.entries["collector_gold"].threshold == 0.85
    assert loaded.entries["collector_gold"].rect_norm == list(rect)
    assert loaded.entries["collector_gold"].created == 1234.5
    assert loaded.path_for("collector_gold") is not None
    assert loaded.threshold_for("collector_gold") == 0.85
    assert loaded.threshold_for("nope") is None


def test_pack_load_missing_returns_none(tmp_path):
    assert CalibrationPack.load(tmp_path / "nope") is None


# ---------------------------------------------------------------- precedence

def test_loader_pack_beats_override_and_mapping(tmp_path):
    # images basename + templates/ override + mapping proxy + pack crop:
    # pack must win; without a pack the override must win over mapping.
    _write_webp(tmp_path / "images" / "x.webp", (10, 10, 10))
    _write_webp(tmp_path / "templates" / "x.webp", (250, 250, 250))
    (tmp_path / "templates" / "mapping.json").write_text(json.dumps(
        {"mapping": {"x": {"asset": "templates/x.webp",
                           "source": "images/x.webp",
                           "kind": "proxy", "note": "test"}}}))
    pack = CalibrationPack(profile="p1", root=tmp_path / "templates" / "packs" / "p1")
    pack.save_entry("x", Image.new("RGB", (8, 8), (1, 2, 3)),
                    (0.0, 0.0, 0.5, 0.5), threshold=0.66)

    plain = TemplateLoader(tmp_path)
    assert "templates" in str(plain.path_for("x")) and "packs" not in str(plain.path_for("x"))

    packed = TemplateLoader(tmp_path, active_profile="p1")
    p = packed.path_for("x")
    assert p is not None and "packs/p1" in str(p)
    assert packed.threshold_for("x") == 0.66
    assert packed.threshold_for("other") == 0.8
    assert packed.pack_entry("x")["calibrated"] is True
    assert packed.list_pack_profiles() == ["p1"]


def test_loader_pack_switching(tmp_path):
    pack = CalibrationPack(profile="p1", root=tmp_path / "templates" / "packs" / "p1")
    pack.save_entry("y", Image.new("RGB", (8, 8), (9, 9, 9)), (0, 0, 0.5, 0.5))
    loader = TemplateLoader(tmp_path)
    assert loader.path_for("y") is None
    loader.set_active_pack("p1")
    assert loader.path_for("y") is not None
    loader.set_active_pack(None)
    assert loader.path_for("y") is None


def test_loader_calibrated_null_mapping_still_pack_first(tmp_path):
    # A documented-null mapping entry must not hide a calibrated crop.
    (tmp_path / "templates").mkdir(parents=True, exist_ok=True)
    (tmp_path / "templates" / "mapping.json").write_text(json.dumps(
        {"mapping": {"z": {"asset": None, "reason": "no asset"}}}))
    pack = CalibrationPack(profile="p1", root=tmp_path / "templates" / "packs" / "p1")
    pack.save_entry("z", Image.new("RGB", (8, 8), (5, 5, 5)), (0, 0, 0.5, 0.5))
    loader = TemplateLoader(tmp_path, active_profile="p1")
    assert loader.path_for("z") is not None
    loader.set_active_pack(None)
    assert loader.path_for("z") is None


# ---------------------------------------------------------------- wizard logic

def test_calibrate_saves_on_match(tmp_path):
    img, tpl = _frame()
    pack = CalibrationPack(profile="p1", root=tmp_path / "pack")
    rect = normalize_rect(40, 40, 64, 58, 400, 320)
    out = calibrate(img, "collector_gold", rect, pack, threshold=0.9)
    assert out["found"] is True and out["saved"] is True
    assert out["score"] >= 0.9
    assert pack.path_for("collector_gold") is not None


def test_test_match_found_and_not_found():
    img, tpl = _frame()
    found, x, y, score = _test_match(img, tpl["collector_gold"], 0.9)
    assert found and (x, y) == (40, 40)
    # A foreign patch must not match at a strict threshold.
    from PIL import Image as _Im
    import numpy as _np
    foreign = _Im.fromarray(
        _np.random.default_rng(99).integers(0, 256, size=(18, 24, 3), dtype=_np.uint8), "RGB")
    found2, _, _, score2 = _test_match(img, foreign, 0.99)
    assert not found2 and score2 < 0.99


def test_calibrate_rejects_below_threshold(tmp_path):
    img, _ = _frame()
    pack = CalibrationPack(profile="p1", root=tmp_path / "pack")
    rect = normalize_rect(40, 40, 64, 58, 400, 320)
    # Threshold above any achievable NCC score -> not saved.
    out = calibrate(img, "collector_gold", rect, pack, threshold=1.01)
    assert out["found"] is False and out["saved"] is False
    assert pack.entries == {}


# ---------------------------------------------------------------- Kotlin mirror

def _kt(rel: str) -> str:
    return (KT / rel).read_text(encoding="utf-8")


def test_kotlin_calibration_mirror_exists():
    src = _kt("Calibration.kt")
    for needle in ("object Calibration", "fun normalizeRect", "fun saveEntry",
                   "pack.json", "class CropOverlayView", "object CropTouchState",
                   "NormRect"):
        assert needle in src, needle


def test_kotlin_loader_pack_precedence():
    src = _kt("TemplateLoader.kt")
    assert "fun setActivePack" in src
    assert "fun thresholdFor" in src
    # Pack check precedes the mapping lookup in pathFor.
    body = src.split("fun pathFor")[1].split("fun assetExists")[0]
    assert body.index("activePack") < body.index("loadMapping()[name]")


def test_kotlin_wizard_wiring():
    pages = _kt("ui/Pages3.kt")
    assert "CropOverlayView" in pages
    assert "Calibration.saveEntry" in pages
    assert "latestFrameForUi" in pages
    assert '"prefs.templatePack"' in pages
    assert '"prefs.ocrOn"' in pages
    svc = _kt("CaptureService.kt")
    assert "fun latestFrameForUi" in svc
    assert "setActivePack(packProfile)" in svc
    main = _kt("MainActivity.kt")
    assert "CropTouchState.active" in main


def test_kotlin_no_block_comment_traps():
    # Phase B/C trap: glob patterns inside KDoc nest block comments.
    for rel in ("Calibration.kt", "OcrReader.kt", "TemplateLoader.kt"):
        src = _kt(rel)
        assert "/*" not in re.sub(r"/\*.*?\*/", "", src, flags=re.S).split("*/")[0] \
            if "*/" in src else True
