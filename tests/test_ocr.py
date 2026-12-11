"""Phase F3: OCR parsers + reader interface + step wiring (no ML Kit runtime).

Pure parsing logic is tested here (amounts with k/M suffixes, timers,
percents, count pairs); the Android runtime is OcrReader.kt (ML Kit,
bundled model). The Python reader is interface-only when pytesseract/
tesseract are absent — documented, returns [], never crashes, no network.
"""
from __future__ import annotations

import re
from pathlib import Path

import pytest
from PIL import Image

from core.ocr import (OcrLine, OcrReader, first_amount, first_count_pair,
                      first_duration, first_percent, parse_amount,
                      parse_count_pair, parse_duration, parse_percent)
from core.features._base import StepContext
from core.features.clan_games import ClanGamesStep
from core.features.collect import CollectStep
from core.features.capital_gold import CapitalGoldStep
from core.features.home_attacks import HomeAttacksStep
from core.features.upgrades import UpgradesStep
from core.device import MockDevice

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


# ---------------------------------------------------------------- parsers

@pytest.mark.parametrize("text,expected", [
    ("1.2M", 1_200_000),
    ("450K", 450_000),
    ("12,345", 12_345),
    ("900", 900),
    ("1,5M", 1_500_000),
    ("2.5B", 2_500_000_000),
    ("Gold: 3,250,000", 3_250_000),
    ("no numbers here", None),
    ("", None),
    (None, None),
])
def test_parse_amount(text, expected):
    assert parse_amount(text) == expected


@pytest.mark.parametrize("text,expected", [
    ("12:34", 12 * 60 + 34),
    ("1:02:03", 3600 + 2 * 60 + 3),
    ("2h 5m", 2 * 3600 + 5 * 60),
    ("45s", 45),
    ("3m", 180),
    ("1h", 3600),
    ("soon", None),
    (None, None),
])
def test_parse_duration(text, expected):
    assert parse_duration(text) == expected


@pytest.mark.parametrize("text,expected", [
    ("73%", 73.0),
    ("73.5%", 73.5),
    ("100 %", 100.0),
    ("none", None),
])
def test_parse_percent(text, expected):
    assert parse_percent(text) == expected


def test_parse_count_pair():
    assert parse_count_pair("3/5") == (3, 5)
    assert parse_count_pair("Builders 2 / 5") == (2, 5)
    assert parse_count_pair("none") is None


def test_first_helpers_over_lines():
    lines = [OcrLine("hello"), OcrLine("Loot 1.5M"), OcrLine("12:00")]
    assert first_amount(lines) == 1_500_000
    assert first_duration(lines) == 12 * 60
    assert first_percent([OcrLine("50%")]) == 50.0
    assert first_count_pair([OcrLine("4/6")]) == (4, 6)
    assert first_amount([]) is None


# ---------------------------------------------------------------- reader

def test_reader_interface_only_without_engine():
    r = OcrReader()
    img = Image.new("RGB", (40, 20), (255, 255, 255))
    # No pytesseract/tesseract on Termux CI: must degrade to [].
    assert r.read_lines(img) == []
    assert r.read_amount(img) is None


def test_reader_with_fake_engine_and_rect():
    seen = {}

    def engine(crop):
        seen["size"] = crop.size
        return [OcrLine("1.2M", 0.1, 0.1, 0.5, 0.5)]

    r = OcrReader(engine=engine)
    img = Image.new("RGB", (400, 320), (0, 0, 0))
    lines = r.read_lines(img, (0.25, 0.25, 0.75, 0.75))
    assert seen["size"] == (200, 160)  # cropped to the rect first
    assert lines[0].text == "1.2M"
    # Bounds re-mapped to the full frame.
    assert lines[0].x0 == pytest.approx(0.25 + 0.1 * 0.5)
    assert r.read_amount(img, (0.25, 0.25, 0.75, 0.75)) == 1_200_000


def test_reader_none_image():
    assert OcrReader(engine=lambda im: []).read_lines(None) == []


# ---------------------------------------------------------------- step wiring

def _ctx(settings, templates=None, ocr=None, screen=None):
    dev = MockDevice(screen=screen or Image.new("RGB", (400, 320), (10, 10, 10)))
    return StepContext(device=dev, settings=settings,
                       templates=templates or {}, ocr=ocr)


def _fake_ocr(texts_by_region):
    """Fake reader: returns lines based on the rect passed (region key
    is encoded by distinct rects in the test settings)."""
    class Fake:
        def read_lines(self, image, rect_norm=None):
            key = rect_norm[0] if rect_norm else None
            return [OcrLine(t) for t in texts_by_region.get(key, [])]
    return Fake()


def test_collect_records_ocr_resources():
    ocr = _fake_ocr({0.11: ["Gold 2.5M"]})
    ctx = _ctx({"collect": {"on": True}, "_prefs": {"ocrOn": True}},
               ocr=ocr)
    ctx.ocr_rects = {"resources": (0.11, 0.0, 0.2, 0.1)}
    res = CollectStep().execute(ctx)
    assert res.status == "done"
    assert any(a.startswith("ocr_resources=") for a in res.actions)


def test_upgrades_no_free_builder_skips_spend():
    ocr = _fake_ocr({0.22: ["0/5"]})
    ctx = _ctx({"upgrades": {"on": True, "settings": {"max_per_run": 3}},
                "_prefs": {"ocrOn": True}}, ocr=ocr)
    ctx.ocr_rects = {"builders": (0.22, 0.0, 0.3, 0.1)}
    res = UpgradesStep().execute(ctx)
    assert res.taps == 0
    assert "no free builder" in res.detail


def test_upgrades_ocr_gated_off_by_pref():
    ocr = _fake_ocr({0.22: ["0/5"]})
    ctx = _ctx({"upgrades": {"on": True, "settings": {"max_per_run": 3}},
                "_prefs": {"ocrOn": False}}, ocr=ocr)
    ctx.ocr_rects = {"builders": (0.22, 0.0, 0.3, 0.1)}
    res = UpgradesStep().execute(ctx)
    assert "no free builder" not in res.detail  # gate off -> guess path


def test_home_attacks_skips_low_loot():
    ocr = _fake_ocr({0.33: ["100K"]})
    ctx = _ctx({"attacks": {"on": True, "per_turn": 1, "strategy": "drag",
                            "min_loot": 500_000},
                "_prefs": {"ocrOn": True}}, ocr=ocr)
    ctx.ocr_rects = {"loot": (0.33, 0.0, 0.4, 0.1)}
    res = HomeAttacksStep().execute(ctx)
    assert "skip_low_loot" in res.actions


def test_clan_games_and_capital_gold_ocr_actions():
    ocr = _fake_ocr({0.44: ["73%"], 0.55: ["4.2M"]})
    ctx = _ctx({"clan_games": {"on": True}, "_prefs": {"gamesAuto": True, "ocrOn": True}},
               ocr=ocr)
    ctx.ocr_rects = {"clan_games": (0.44, 0.0, 0.5, 0.1)}
    res = ClanGamesStep().execute(ctx)
    assert any(a.startswith("ocr_games_pct=") for a in res.actions)

    ctx2 = _ctx({"capital_gold": {"on": True}, "_prefs": {"ocrOn": True}}, ocr=ocr)
    ctx2.ocr_rects = {"capital_gold": (0.55, 0.0, 0.6, 0.1)}
    res2 = CapitalGoldStep().execute(ctx2)
    assert any(a.startswith("ocr_capital_gold=") for a in res2.actions)


def test_ocr_failure_never_crashes_step():
    class Boom:
        def read_lines(self, image, rect_norm=None):
            raise RuntimeError("engine exploded")
    ctx = _ctx({"collect": {"on": True}, "_prefs": {"ocrOn": True}}, ocr=Boom())
    res = CollectStep().execute(ctx)
    assert res.status == "done"


# ---------------------------------------------------------------- Kotlin mirror

def _kt(rel: str) -> str:
    return (KT / rel).read_text(encoding="utf-8")


def test_kotlin_ocr_reader_mirror():
    src = _kt("OcrReader.kt")
    for needle in ("object OcrReader", "fun parseAmount", "fun parseDuration",
                   "fun parsePercent", "fun parseCountPair", "TextRecognition",
                   "readLines"):
        assert needle in src, needle
    # No network: ML Kit process() only, no http clients.
    assert "http" not in src.lower()


def test_mlkit_dependency_declared():
    gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
    assert "com.google.mlkit:text-recognition:16.0.0" in gradle


def test_kotlin_steps_ocr_wiring():
    src = _kt("BotSteps.kt")
    for needle in ("ocrAmount", "ocrCountPair", "ocrPercent", "ocrDuration",
                   "no free builder (ocr)", "skip_low_loot"):
        assert needle in src, needle
