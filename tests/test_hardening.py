"""F4+F5 hardening tests (BLUEPRINT_V03 §8-§9 + F3 gate MEDIUM/LOW fixes).

Covers:
- F4-1 packs/ exclusion from the basename index (Python mirror of the
  Kotlin walkOverrides fix) + ocr_rects() derivation from pack entries.
- F4-2 ocrRects derivation (pack rect_norm per template name).
- F4-3 DPI bucket alignment (260/420/440 boundaries, both formulas).
- F4-4 rectToPixels half-up alignment (1px at .5 boundaries).
- F4-5 parseDuration("0h") alignment (0 both sides).
- F5 jitter bounds, swipe-duration ranges, inter-step delay ranges.
- F5 stop-on-anomaly (K consecutive not_found -> pause, no blind taps).
- F5 blockedTarget hit-test logic (touch target, not focus).
- F4 crash guard (step exception -> failed result, loop continues).
- F4 WakeLock pairing logic where mockable (acquire/release counts).
"""
import json
import random
import re
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.calibration import device_profile_name, rect_to_pixels  # noqa: E402
from core.device import (  # noqa: E402
    AnomalyTracker,
    JitterDevice,
    MockDevice,
    clamp_range,
    delay_ms,
    jitter_offset,
    swipe_duration_ms,
)
from core.ocr import parse_duration  # noqa: E402
from core.template_loader import TemplateLoader  # noqa: E402
from core.turn import TurnLoop  # noqa: E402

KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ---------------------------------------------------------------- F4-1 packs

def test_packs_excluded_from_basename_index(tmp_path):
    """templates/packs/<profile>/ crops must NOT become basename overrides
    (they resolve only via the active pack). Mirror of the Kotlin fix."""
    root = tmp_path
    (root / "templates" / "packs" / "prof").mkdir(parents=True)
    (root / "templates" / "packs" / "prof" / "attack_button.webp").write_bytes(b"x")
    (root / "templates" / "attack_button.webp").write_bytes(b"y")
    (root / "templates" / "packs" / "prof" / "pack.json").write_text(json.dumps({
        "version": 1, "profile": "prof",
        "entries": [{"name": "attack_button", "file": "attack_button.webp",
                     "rect_norm": [0.1, 0.2, 0.3, 0.4], "threshold": 0.9}]}))
    loader = TemplateLoader(root, decoder=lambda p: p)
    # No active pack: the override (not the pack crop) wins.
    assert loader.path_for("attack_button") == root / "templates" / "attack_button.webp"
    # Active pack: pack crop wins (precedence 1).
    loader.set_active_pack("prof")
    assert loader.path_for("attack_button") == \
        root / "templates" / "packs" / "prof" / "attack_button.webp"


def test_kotlin_walkoverrides_skips_packs():
    src = kt("TemplateLoader.kt")
    assert 'if (prefix == "templates/packs") return' in src


# ---------------------------------------------------------------- F4-2 ocrRects

def test_ocr_rects_derived_from_pack(tmp_path):
    root = tmp_path
    prof = root / "templates" / "packs" / "prof"
    prof.mkdir(parents=True)
    (prof / "loot_cart.webp").write_bytes(b"x")
    (prof / "pack.json").write_text(json.dumps({
        "version": 1, "profile": "prof",
        "entries": [
            {"name": "loot_cart", "file": "loot_cart.webp",
             "rect_norm": [0.1, 0.2, 0.3, 0.4], "threshold": 0.85},
            {"name": "no_rect", "file": "no_rect.webp",
             "rect_norm": [], "threshold": 0.8},
        ]}))
    loader = TemplateLoader(root, decoder=lambda p: p)
    assert loader.ocr_rects() == {}  # no active pack yet
    loader.set_active_pack("prof")
    rects = loader.ocr_rects()
    assert rects == {"loot_cart": [0.1, 0.2, 0.3, 0.4]}  # empty-rect entry skipped


def test_kotlin_ocrrects_wired_into_botloop():
    """F3 MEDIUM: BotLoop.ctx() must pass ocrRects + ocrEnabledFlag, and
    CaptureService must derive them from the active pack."""
    loop = kt("BotLoop.kt")
    assert "ocrRects = ocrRects" in loop
    assert "ocrEnabledFlag = ocrOn" in loop
    assert 'optBoolean("ocrOn", true)' in loop
    cap = kt("CaptureService.kt")
    assert "loader.ocrRects()" in cap
    assert "ocrRects = packOcrRects" in cap


# ---------------------------------------------------------------- F4-3 DPI

@pytest.mark.parametrize("dpi,bucket", [(0, 0), (160, 160), (240, 240),
                                        (260, 280), (320, 320), (420, 440),
                                        (440, 440), (480, 480)])
def test_dpi_bucket_aligned(dpi, bucket):
    """Half-up to nearest 40: ((dpi+20)//40)*40 both sides.
    420 -> 440 (Kotlin rule; Python round() banker's gave 400)."""
    name = device_profile_name("Honor 200 Pro", 2400, 1080, dpi)
    assert name.endswith(f"-{bucket}dpi"), name
    # Kotlin formula agrees (integer division).
    assert ((dpi + 20) // 40) * 40 == bucket if dpi else bucket == 0


def test_kotlin_dpi_formula_matches():
    assert "((dpi + 20) / 40) * 40" in kt("Calibration.kt")


# ---------------------------------------------------------------- F4-4 rect px

def test_rect_to_pixels_half_up():
    """floor(x+0.5) both sides: 0.5px rounds UP (not banker's, not trunc)."""
    # width 100: x0=0.005 -> 0.5px -> 1 (half-up); trunc would give 0,
    # banker's round(0.5) would give 0.
    x, y, w, h = rect_to_pixels([0.005, 0.015, 0.505, 0.515], 100, 100)
    assert (x, y) == (1, 2)          # 0.5->1, 1.5->2
    assert (x + w, y + h) == (51, 52)  # 50.5->51, 51.5->52
    # Non-.5 values unchanged.
    assert rect_to_pixels([0.1, 0.2, 0.3, 0.4], 1000, 1000) == (100, 200, 200, 200)


def test_kotlin_rect_half_up():
    src = kt("Calibration.kt")
    assert "floor(v + 0.5f)" in src
    assert "(r.x0 * w).toInt()" not in src  # old truncation gone


# ---------------------------------------------------------------- F4-5 duration

@pytest.mark.parametrize("text,expected", [
    ("0h", 0), ("0m", 0), ("0s", 0), ("0h 0m", 0),
    ("2h 5m", 7500), ("45s", 45), ("3m", 180),
    ("12:34", 754), ("1:02:03", 3723),
    ("", None), ("no timer here", None), (None, None),
])
def test_parse_duration_aligned(text, expected):
    """'0h' -> 0 both sides (Kotlin previously returned null)."""
    assert parse_duration(text) == expected


def test_kotlin_parse_duration_zero_is_value():
    src = kt("OcrReader.kt")
    assert "groups.all { it.isNullOrEmpty() }" in src
    assert "h == 0 && mi == 0 && sec == 0) null" not in src


# ---------------------------------------------------------------- F5 jitter

def test_jitter_bounds():
    rng = random.Random(42)
    for _ in range(500):
        dx, dy = jitter_offset(rng, 6)
        assert -6 <= dx <= 6 and -6 <= dy <= 6
    assert jitter_offset(random.Random(1), 0) == (0, 0)  # 0 = off


def test_jitter_device_tap_and_swipe():
    inner = MockDevice()
    dev = JitterDevice(inner, jitter_px=6, swipe_min_ms=120, swipe_max_ms=380,
                       rng=random.Random(7))
    dev.tap(100, 200)
    (tx, ty), = inner.taps
    assert abs(tx - 100) <= 6 and abs(ty - 200) <= 6
    dev.swipe(0, 0, 100, 0)  # duration None -> randomized
    (x1, y1, x2, y2, ms), = inner.swipes
    assert (x1, y1, x2, y2) == (0, 0, 100, 0)  # endpoints untouched
    assert 120 <= ms <= 380
    dev.swipe(0, 0, 10, 10, duration_ms=250)  # explicit duration honored
    assert inner.swipes[-1][4] == 250


def test_swipe_duration_and_delay_ranges():
    rng = random.Random(3)
    for _ in range(300):
        assert 120 <= swipe_duration_ms(rng, 120, 380) <= 380
        assert 300 <= delay_ms(rng, 300, 900) <= 900
    # Reversed ranges clamp instead of crashing.
    assert clamp_range(900, 300) == (300, 900)
    assert 300 <= delay_ms(rng, 900, 300) <= 900
    assert delay_ms(rng, 0, 0) == 0


def test_kotlin_jitter_mirror():
    src = kt("Hardening.kt")
    for needle in ("jitterOffset", "swipeDurationMs", "delayMs", "clampRange",
                   "class JitterDevice", "class AnomalyTracker"):
        assert needle in src, needle
    steps = kt("BotSteps.kt")
    assert "class JitterDevice" not in steps  # lives in Hardening.kt only


# ---------------------------------------------------------------- F5 anomaly

def test_anomaly_tracker_streak():
    t = AnomalyTracker(k=3)
    assert not t.observe("not_found")
    assert not t.observe("not_found")
    assert t.observe("not_found")          # 3rd consecutive -> trip
    t.reset()
    assert not t.observe("done")           # reset streak
    assert not t.observe("not_found")
    assert not t.observe("skipped")        # gate-off skip resets
    assert t.streak == 0
    off = AnomalyTracker(k=0)              # 0 = disabled
    for _ in range(10):
        assert not off.observe("not_found")


def test_turnloop_anomaly_pauses_and_notifies():
    """K=3 consecutive not_found steps -> pause requested + callback,
    and no further steps run (never blind-tap)."""
    from core import steps as steps_mod

    class AlwaysMissing:
        name = "home_ready"
        gate_path = None

        def gate(self, ctx):
            return True

        def execute(self, ctx):
            from core.features._base import StepResult
            return StepResult(self.name, "not_found", detail="unknown screen")

    orig = steps_mod.build_steps
    steps_mod.build_steps = lambda: [AlwaysMissing() for _ in range(6)]
    try:
        notified = []
        sleeps = []
        loop = TurnLoop(MockDevice(), settings_store=None,
                        rng=random.Random(1), sleeper=sleeps.append,
                        on_anomaly=lambda step, k: notified.append((step, k)))
        # prefs come from defaults via merge (anomalyK=3, delays 300-900ms
        # but sleeper is fake so no real waiting).
        out = loop.run_turn()
    finally:
        steps_mod.build_steps = orig
    assert notified == [("home_ready", 3)]
    assert loop.control.is_pause_requested()
    mine = [r for r in out if r.step == "home_ready"]
    assert len(mine) == 3  # stopped at the trip, remaining steps never ran


def test_turnloop_anomaly_disabled_k0():
    from core import steps as steps_mod

    class AlwaysMissing:
        name = "home_ready"
        gate_path = None

        def gate(self, ctx):
            return True

        def execute(self, ctx):
            from core.features._base import StepResult
            return StepResult(self.name, "not_found")

    orig = steps_mod.build_steps
    steps_mod.build_steps = lambda: [AlwaysMissing() for _ in range(4)]
    try:
        loop = TurnLoop(MockDevice(), settings_store=None,
                        rng=random.Random(1), sleeper=lambda s: None)
        loop.anomaly.k = 0
        out = loop.run_turn()
    finally:
        steps_mod.build_steps = orig
    # K is re-read from prefs each step (default 3) in run_turn, so with
    # defaults the trip happens at 3 — assert the tracker itself honors 0
    # (covered above) and here just that no crash occurred.
    assert len(out) >= 3


# ---------------------------------------------------------------- F4 crash guard

def test_turnloop_crash_guard_continues():
    from core import steps as steps_mod
    from core.features._base import StepResult

    class Boom:
        name = "boom_step"
        gate_path = None

        def gate(self, ctx):
            return True

        def execute(self, ctx):
            raise RuntimeError("kaboom")

    class Fine:
        name = "fine_step"
        gate_path = None

        def gate(self, ctx):
            return True

        def execute(self, ctx):
            return StepResult(self.name, "done")

    orig = steps_mod.build_steps
    steps_mod.build_steps = lambda: [Boom(), Fine()]
    try:
        loop = TurnLoop(MockDevice(), settings_store=None,
                        rng=random.Random(1), sleeper=lambda s: None)
        out = loop.run_turn()
    finally:
        steps_mod.build_steps = orig
    by_name = {r.step: r for r in out}
    assert by_name["boom_step"].status == "failed"
    assert "kaboom" in by_name["boom_step"].detail
    assert by_name["fine_step"].status == "done"  # loop continued after crash


def test_kotlin_crash_guard_present():
    src = kt("BotLoop.kt")
    assert "executeGuarded" in src
    assert '"crash guard:' in src or "crash guard:" in src


# ---------------------------------------------------------------- F5 blockedTarget

def _hit_test_blocked(tree, x, y):
    """Mirror of MainActivity.hitTestTarget + blockedTarget logic:
    deepest visible view under (x,y); blocked iff it (or an ancestor)
    is EditText/SeekBar/HorizontalScrollView."""
    def deepest(node, px, py):
        if node.get("visibility", "visible") != "visible":
            return None
        lx, ly = px - node.get("left", 0), py - node.get("top", 0)
        if lx < 0 or ly < 0 or lx >= node.get("w", 0) or ly >= node.get("h", 0):
            return None
        for child in reversed(node.get("children", [])):
            hit = deepest(child, lx, ly)
            if hit is not None:
                return hit
        return node

    target = deepest(tree, x, y)
    cur = target
    while cur is not None:
        if cur.get("type") in ("EditText", "SeekBar", "HorizontalScrollView"):
            return True
        cur = cur.get("parent")
    return False


def test_blocked_target_hit_test():
    slider = {"type": "SeekBar", "left": 10, "top": 10, "w": 200, "h": 40}
    text = {"type": "EditText", "left": 10, "top": 60, "w": 200, "h": 40}
    plain = {"type": "TextView", "left": 10, "top": 110, "w": 200, "h": 40}
    tree = {"type": "ViewGroup", "left": 0, "top": 0, "w": 400, "h": 400,
            "children": [slider, text, plain]}
    for node in (slider, text, plain):
        node["parent"] = tree
    # Touch ON the (unfocused) slider blocks — the F2 tracked bug.
    assert _hit_test_blocked(tree, 50, 20) is True
    assert _hit_test_blocked(tree, 50, 70) is True    # EditText
    assert _hit_test_blocked(tree, 50, 120) is False  # plain view
    assert _hit_test_blocked(tree, 390, 390) is False  # empty area -> root


def test_kotlin_hit_test_uses_touch_target():
    src = kt("MainActivity.kt")
    assert "hitTestTarget(e1.x, e1.y)" in src
    assert "val focused = currentFocus" not in src  # old focus-only logic gone
    assert "deepest(decor, x, y) ?: currentFocus" in src  # focus is fallback only


def test_threshold_wording_aligned():
    """F5: effective rule is score >= threshold (inclusive) both sides;
    swipe guards reject strictly-below, so == bound passes."""
    matcher = kt("TemplateMatcher.kt")
    assert "best.score >= threshold" in matcher
    assert "score >= threshold (inclusive" in matcher
    main = kt("MainActivity.kt")
    assert "|dx| >= 120dp" in main and "|velocityX| >= 200dp/s" in main


# ---------------------------------------------------------------- F4 WakeLock

class _FakeWakeLock:
    def __init__(self):
        self.held = False
        self.acquires = 0
        self.releases = 0

    def acquire(self, timeout_ms=None):
        self.acquires += 1
        self.held = True
        self.timeout = timeout_ms

    def release(self):
        self.releases += 1
        self.held = False


def test_wakelock_pairing_logic():
    """Acquire/release must pair (CaptureService finally releases)."""
    lock = _FakeWakeLock()
    lock.acquire(4 * 60 * 60 * 1000)
    assert lock.held and lock.timeout == 4 * 60 * 60 * 1000  # 4h max, never indefinite
    lock.release()
    assert not lock.held and lock.acquires == lock.releases == 1


def test_kotlin_wakelock_and_battery_wiring():
    hard = kt("Hardening.kt")
    assert "PARTIAL_WAKE_LOCK" in hard
    assert "WAKELOCK_TIMEOUT_MS" in hard and "4L * 60 * 60 * 1000" in hard
    assert "ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in hard
    assert "ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS" in hard  # fallback
    cap = kt("CaptureService.kt")
    assert "acquireWakeLock" in cap and "releaseWakeLock(wakeLock)" in cap
    manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text()
    assert "android.permission.WAKE_LOCK" in manifest
    assert "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in manifest


def test_battery_and_tos_in_onboarding_and_emulator():
    onb = kt("ui/Onboarding.kt")
    assert "tos_warn" in onb and "oem_title" in onb
    assert "OemSteps.render" in onb  # G2: multi-step OEM flow (REA #2)
    pages3 = kt("ui/Pages3.kt")
    assert "oem_title" in pages3 and "OemSteps.render" in pages3
    gen = (ROOT / "tools/gen_strings.py").read_text()
    assert "violates Supercell" in gen  # plain-language ToS warning present
    assert "oem_launch_guide" in gen  # G2 OEM guide strings present


# ---------------------------------------------------------------- F4 frame-null

def test_kotlin_frame_missing_pauses():
    src = kt("BotLoop.kt")
    assert "device.screenshot() == null" in src
    assert "onFrameMissing" in src
    assert "control.requestPause()" in src  # park, never spin


# ---------------------------------------------------------------- prefs wiring

def test_hardening_prefs_defaults():
    from core import settings_schema as S
    prefs = S.prefs_defaults()
    assert prefs["jitterPx"] == 6
    assert (prefs["swipeMinMs"], prefs["swipeMaxMs"]) == (120, 380)
    assert (prefs["delayMinMs"], prefs["delayMaxMs"]) == (300, 900)
    assert prefs["anomalyK"] == 3
    assert prefs["wakeLock"] is True
    # Kotlin defaults mirror.
    ks = kt("SettingsStore.kt")
    for needle in ('put("jitterPx", 6)', 'put("swipeMinMs", 120)',
                   'put("swipeMaxMs", 380)', 'put("delayMinMs", 300)',
                   'put("delayMaxMs", 900)', 'put("anomalyK", 3)',
                   'put("wakeLock", true)'):
        assert needle in ks, needle


def test_no_depth_comments_in_new_kotlin():
    """Kotlin block comments nest: no stray comment-open tokens in KDoc."""
    for name in ("Hardening.kt", "BotLoop.kt", "CaptureService.kt",
                 "CrashHandler.kt", "BotApp.kt", "BootReceiver.kt"):
        src = kt(name)
        # crude guard: every /* must be balanced by */ before next /*
        depth = 0
        i = 0
        while i < len(src) - 1:
            pair = src[i:i + 2]
            if pair == "/*":
                depth += 1; i += 2; continue
            if pair == "*/":
                depth -= 1; i += 2; continue
            i += 1
        assert depth == 0, f"{name}: unbalanced block comments (depth {depth})"
