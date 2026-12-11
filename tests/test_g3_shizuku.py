"""G3 Shizuku S0+S1 tests (BLUEPRINT_V031 §3, §5 items 4+8).

Covers:
- S0 status machine: every probe combination -> status kind (disabled
  / not_installed / not_started / permission_denied / ready); the
  Shizuku-absent path never raises (progressive enhancement, §5.8).
- Binder lifecycle decisions (received/dead transitions).
- S1 capture-source decisions: captureMethod pref gating (auto /
  screencap / projection, unknown -> auto), the fallback chain
  (screencap absent -> projection; both absent -> pause+prompt),
  mid-run failure threshold, format adaptation (raw -> png).
- Screencap decode path: raw size validation + synthetic PNG payload
  (magic check), command builder.
- Latency scaffolding: fake delay injection through the tracker
  (budget 200-400 ms/frame, no real sleeping).
- Screen-off guard (screencap grabs the Keyguard when off).
- <queries> manifest test (XML parse): OEM packages + battery intent
  + ShizukuProvider entry (G2 gate MEDIUM fix).
- activity.log lock test: concurrent appends from 4 threads produce
  no corrupted lines (G2 LOW fix), Kotlin writer probes.
- oem all_ok vacuous-true guard (G2 LOW fix) + managerInstalled
  removal probe (G2 LOW fix).
- Kotlin wiring probes: ShizukuBridge.kt / ShellScreencap.kt /
  ShizukuScreencapService.kt / CaptureService.kt / ActivityLogWriter
  .kt structure + gradle deps + AIDL file + depth scan.

Python mirrors: core/shizuku.py (S0), core/screencap.py (S1),
core/logwriter.py (locked writer). Kotlin mirrors: ShizukuBridge.kt,
ShellScreencap.kt, ShizukuScreencapService.kt, ActivityLogWriter.kt,
CaptureService.kt (wiring), OemGuard.kt (all_ok guard).
"""
from __future__ import annotations

import json
import re
import sys
import threading
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.logwriter import append as log_append  # noqa: E402
from core.logwriter import clear as log_clear  # noqa: E402
from core.oem import (  # noqa: E402
    MISSING,
    OK,
    UNKNOWN,
    SUM_UNAVAILABLE,
    oem_status,
)
from core.screencap import (  # noqa: E402
    CAP_AUTO,
    CAP_PROJECTION,
    CAP_SCREENCAP,
    LATENCY_BUDGET_MAX_MS,
    LATENCY_BUDGET_MIN_MS,
    LatencyTracker,
    capture_decision,
    capture_method_pref,
    decode_plan,
    png_size_ok,
    screencap_command,
    screencap_failure_decision,
    screencap_format_decision,
    screen_capture_allowed,
)
from core.shizuku import (  # noqa: E402
    SHIZUKU_MIN_VERSION,
    ST_DISABLED,
    ST_NOT_INSTALLED,
    ST_NOT_STARTED,
    ST_PERMISSION,
    ST_READY,
    ShizukuProbe,
    binder_received_decision,
    shizuku_is_ready,
    shizuku_status,
)

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
MANIFEST = ROOT / "android" / "app" / "src" / "main" / "AndroidManifest.xml"
GRADLE = ROOT / "android" / "app" / "build.gradle.kts"
AIDL = ROOT / "android" / "app" / "src" / "main" / "aidl" / "com" / "sqcocbot" / "app" / "IShellScreencap.aidl"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------------- S0 status

def _probe(**kw):
    base = dict(installed=True, binder_alive=True, version_ok=True,
                permission=True, enabled=True)
    base.update(kw)
    return ShizukuProbe(**base)


def test_status_master_gate_disabled():
    # Default-OFF gate hides everything (Shizuku installed+ready).
    assert shizuku_status(_probe(enabled=False)) == ST_DISABLED
    assert shizuku_status(_probe(installed=False, enabled=False)) == ST_DISABLED


def test_status_not_installed_when_package_absent():
    assert shizuku_status(_probe(installed=False)) == ST_NOT_INSTALLED
    assert shizuku_is_ready(_probe(installed=False)) is False


def test_status_not_started_when_binder_dead():
    # Reboot / daemon killed: installed but binder dead -> user must
    # open Shizuku and tap Start (honest, no crash).
    assert shizuku_status(_probe(binder_alive=False)) == ST_NOT_STARTED
    assert shizuku_status(_probe(version_ok=False)) == ST_NOT_STARTED


def test_status_permission_denied():
    assert shizuku_status(_probe(permission=False)) == ST_PERMISSION
    assert shizuku_is_ready(_probe(permission=False)) is False


def test_status_ready_when_all_pass():
    assert shizuku_status(_probe()) == ST_READY
    assert shizuku_is_ready(_probe()) is True


def test_status_order_gate_before_installed_before_binder():
    # Everything off but enabled: installed wins over binder.
    assert shizuku_status(_probe(installed=False, binder_alive=False)) == ST_NOT_INSTALLED
    # Installed+dead binder+no permission: binder status wins (the
    # permission dialog cannot show without a binder).
    assert shizuku_status(_probe(binder_alive=False, permission=False)) == ST_NOT_STARTED


def test_shizuku_absent_never_raises():
    """§5.8: the all-false probe (Shizuku totally absent) yields a
    status, never an exception — the app stays 100% functional."""
    p = ShizukuProbe(False, False, False, False, True)
    assert shizuku_status(p) == ST_NOT_INSTALLED
    # And the default-OFF gate (no Shizuku usage at all):
    assert shizuku_status(ShizukuProbe(False, False, False, False, False)) == ST_DISABLED


def test_min_version_constant():
    assert SHIZUKU_MIN_VERSION == 11


def test_binder_lifecycle_decisions():
    assert binder_received_decision(False) == "first_bind"
    assert binder_received_decision(True) == "reprobe"


def test_kotlin_shizuku_bridge_mirror():
    src = kt("ShizukuBridge.kt")
    for const in ('ST_DISABLED_G3 = "disabled"', 'ST_NOT_INSTALLED_G3 = "not_installed"',
                  'ST_NOT_STARTED_G3 = "not_started"', 'ST_PERMISSION_G3 = "permission_denied"',
                  'ST_READY_G3 = "ready"'):
        assert const in src
    assert "fun shizukuStatus(" in src
    assert "fun binderReceivedDecision(" in src
    # Real API usage (rikka.shizuku 13.1.5 surface).
    assert "Shizuku.pingBinder()" in src
    assert "Shizuku.isPreV11()" in src
    assert "Shizuku.checkSelfPermission()" in src
    assert "Shizuku.requestPermission(" in src
    # Binder lifecycle: sticky received + dead listeners, both removed.
    assert "addBinderReceivedListenerSticky" in src
    assert "addBinderDeadListener" in src
    assert "removeBinderReceivedListener" in src
    assert "removeBinderDeadListener" in src
    # S0 rule: every rikka call wrapped (never crash when absent).
    assert src.count("catch (t: Throwable)") >= 6
    assert 'SHIZUKU_PKG_G3 = "moe.shizuku.manager"' in src


# --------------------------------------------- S1 capture decisions

def test_capture_method_pref_parse():
    assert capture_method_pref(CAP_AUTO) == CAP_AUTO
    assert capture_method_pref(CAP_SCREENCAP) == CAP_SCREENCAP
    assert capture_method_pref(CAP_PROJECTION) == CAP_PROJECTION
    # Unknown / empty / None -> auto (hand-edited file safe).
    assert capture_method_pref("turbo") == CAP_AUTO
    assert capture_method_pref("") == CAP_AUTO
    assert capture_method_pref(None) == CAP_AUTO


def test_capture_decision_auto_chain_screencap_first():
    # Task chain: screencap (if Shizuku) -> MediaProjection -> pause.
    d = capture_decision(CAP_AUTO, shizuku_ready=True, projection_ok=True)
    assert (d.use_screencap, d.use_projection, d.pause) == (True, False, False)
    # Shizuku absent -> projection (existing path, zero regression).
    d = capture_decision(CAP_AUTO, shizuku_ready=False, projection_ok=True)
    assert (d.use_screencap, d.use_projection, d.pause) == (False, True, False)
    # Both absent -> pause + prompt (never spin).
    d = capture_decision(CAP_AUTO, shizuku_ready=False, projection_ok=False)
    assert (d.use_screencap, d.use_projection, d.pause) == (False, False, True)
    assert d.reason != ""


def test_capture_decision_explicit_prefs():
    # Explicit screencap without Shizuku -> projection fallback.
    d = capture_decision(CAP_SCREENCAP, shizuku_ready=False, projection_ok=True)
    assert (d.use_screencap, d.use_projection) == (False, True)
    # Explicit projection without grant -> screencap fallback.
    d = capture_decision(CAP_PROJECTION, shizuku_ready=True, projection_ok=False)
    assert (d.use_screencap, d.use_projection) == (True, False)
    # Explicit pref with neither -> pause.
    assert capture_decision(CAP_SCREENCAP, False, False).pause is True
    assert capture_decision(CAP_PROJECTION, False, False).pause is True
    # Unknown pref behaves like auto.
    assert capture_decision("bogus", True, False).use_screencap is True


def test_screencap_failure_threshold():
    assert screencap_failure_decision(0, 3, True) == "keep"
    assert screencap_failure_decision(2, 3, True) == "keep"
    assert screencap_failure_decision(3, 3, True) == "switch_projection"
    assert screencap_failure_decision(3, 3, False) == "pause"
    assert screencap_failure_decision(10, 3, False) == "pause"


def test_screencap_format_adaptation():
    assert screencap_format_decision(0) == "raw"
    assert screencap_format_decision(1) == "raw"
    assert screencap_format_decision(2) == "png"
    assert screencap_format_decision(99) == "png"


def test_screen_off_guard():
    # screencap captures the Keyguard when off -> require screen on.
    assert screen_capture_allowed(True) is True
    assert screen_capture_allowed(False) is False


def test_screencap_command_builder():
    assert screencap_command("raw") == ["screencap"]
    assert screencap_command("png") == ["screencap", "-p"]


# ------------------------------------------- decode path (fixtures)

def _synthetic_png(width=4, height=2):
    """Minimal but structurally valid PNG (IHDR + IDAT + IEND)."""
    def chunk(tag, data):
        payload = tag + data
        return (len(data).to_bytes(4, "big") + payload
                + zlib.crc32(payload).to_bytes(4, "big"))
    ihdr = width.to_bytes(4, "big") + height.to_bytes(4, "big")
    ihdr += bytes([8, 2, 0, 0, 0])  # 8-bit RGB
    row = b"\x00" + b"\xff\x00\x00" * width
    idat = zlib.compress(row * height)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
            + chunk(b"IDAT", idat) + chunk(b"IEND", b""))


def test_decode_plan_raw_size_validation():
    # Exact w*h*4 -> ok; stride/rotation mismatch -> bad; 0 -> empty.
    assert decode_plan("raw", 4 * 2 * 4, 4, 2) == "ok"
    assert decode_plan("raw", 4 * 2 * 4 + 16, 4, 2) == "bad"
    assert decode_plan("raw", 0, 4, 2) == "empty"
    assert decode_plan("raw", -5, 4, 2) == "empty"


def test_decode_plan_png_payload():
    png = _synthetic_png()
    assert png_size_ok(png) is True
    assert decode_plan("png", len(png), 4, 2) == "ok"
    assert png_size_ok(b"not a png at all!!") is False
    assert decode_plan("png", 3, 4, 2) == "bad"  # shorter than magic


def test_mocked_screencap_pipeline():
    """Mock UserService process: raw payload -> ok; wrong-size raw ->
    bad -> format decision flips to png; png payload -> ok."""
    w, h = 4, 2
    raw_ok = bytes(w * h * 4)
    assert decode_plan("raw", len(raw_ok), w, h) == "ok"
    raw_bad = bytes(w * h * 4 - 4)  # truncated (rotation/stride drift)
    assert decode_plan("raw", len(raw_bad), w, h) == "bad"
    # After 2 raw failures the loop stays on PNG.
    assert screencap_format_decision(2) == "png"
    assert decode_plan("png", len(_synthetic_png()), w, h) == "ok"


# --------------------------------------------- latency scaffolding

class _FakeClock:
    """Injectable clock for the latency measurement (no real sleep)."""

    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t

    def advance(self, ms):
        self.t += ms


def test_latency_tracker_budget_inside():
    clock = _FakeClock()
    tr = LatencyTracker(clock=clock)
    for _ in range(5):
        t0 = clock()
        clock.advance(250)  # fake 250 ms/frame delay
        tr.record(clock() - t0)
    assert tr.avg_ms == 250.0
    assert tr.last_ms == 250.0
    assert tr.within_budget is True
    assert LATENCY_BUDGET_MIN_MS <= tr.avg_ms <= LATENCY_BUDGET_MAX_MS


def test_latency_tracker_budget_outside():
    clock = _FakeClock()
    tr = LatencyTracker(clock=clock)
    for _ in range(3):
        t0 = clock()
        clock.advance(500)  # too slow: PNG encode on a weak device
        tr.record(clock() - t0)
    assert tr.within_budget is False


def test_latency_tracker_window_and_empty():
    tr = LatencyTracker(window=3)
    assert tr.within_budget is False  # no samples -> unknown, honest
    for v in (100, 200, 300, 450, 300):
        tr.record(v)
    assert len(tr.samples) == 3  # rolling window caps
    assert tr.avg_ms == 350.0  # (300+450+300)/3 — oldest dropped


def test_kotlin_screencap_mirror():
    src = kt("ShellScreencap.kt")
    for const in ('CAP_AUTO_G3 = "auto"', 'CAP_SCREENCAP_G3 = "screencap"',
                  'CAP_PROJECTION_G3 = "projection"',
                  "LATENCY_BUDGET_MIN_MS_G3 = 200L",
                  "LATENCY_BUDGET_MAX_MS_G3 = 400L",
                  "SCREENCAP_INTERVAL_MS_G3 = 300L",
                  "SCREENCAP_FAIL_THRESHOLD_G3 = 3",
                  'SC_KEEP_G3 = "keep"', 'SC_SWITCH_G3 = "switch_projection"',
                  'SC_PAUSE_G3 = "pause"'):
        assert const in src
    for fn in ("fun captureMethodPref(", "fun captureDecision(",
               "fun screencapFailureDecision(", "fun screencapFormatDecision(",
               "fun screenCaptureAllowed(", "fun decodePlan(",
               "fun screencapCommand(", "class FrameLatency"):
        assert fn in src
    assert "class ShellScreencap(" in src


# ------------------------------------------------- manifest <queries>

NS = "{http://schemas.android.com/apk/res/android}"


def _manifest_root():
    assert MANIFEST.exists(), "AndroidManifest.xml missing"
    return ET.parse(MANIFEST).getroot()


def test_manifest_queries_element_present():
    root = _manifest_root()
    queries = root.findall("queries")
    assert len(queries) == 1, "exactly one top-level <queries> (G2 gate fix)"
    # Must be a DIRECT child of <manifest> (not inside <application>).
    app = root.find("application")
    assert app is not None and app.find("queries") is None


def test_manifest_queries_oem_packages():
    root = _manifest_root()
    pkgs = {el.get(NS + "name") for el in root.find("queries").findall("package")}
    # G2 gate (CHECKEREA MEDIUM): OEM deep-intent packages resolvable
    # on API 30+ package visibility.
    for p in ("com.hihonor.systemmanager", "com.huawei.systemmanager",
              "com.miui.securitycenter", "com.miui.powerkeeper"):
        assert p in pkgs, f"missing <queries> package {p}"
    # CoC installed-check (Onboarding/Emulator/Report) + Shizuku S0
    # status probe need their packages visible too.
    assert "com.supercell.clashofclans" in pkgs
    assert "moe.shizuku.manager" in pkgs


def test_manifest_queries_battery_intent():
    root = _manifest_root()
    actions = {el.get(NS + "name")
               for intent in root.find("queries").findall("intent")
               for el in intent.findall("action")}
    assert "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS" in actions


def test_manifest_shizuku_provider():
    root = _manifest_root()
    prov = None
    for p in root.find("application").findall("provider"):
        if p.get("android:name") == "rikka.shizuku.ShizukuProvider" or \
           p.get(NS + "name") == "rikka.shizuku.ShizukuProvider":
            prov = p
            break
    assert prov is not None, "ShizukuProvider missing (S0 binder host)"
    assert prov.get(NS + "authorities") == "${applicationId}.shizuku"
    assert prov.get(NS + "exported") == "true"
    assert prov.get(NS + "permission") == "android.permission.INTERACT_ACROSS_USERS_FULL"
    assert prov.get(NS + "multiprocess") == "false"


def test_gradle_shizuku_deps():
    src = GRADLE.read_text(encoding="utf-8")
    assert 'implementation("dev.rikka.shizuku:api:13.1.5")' in src
    assert 'implementation("dev.rikka.shizuku:provider:13.1.5")' in src


def test_aidl_file_exists():
    assert AIDL.exists(), "IShellScreencap.aidl missing (UserService interface)"
    src = AIDL.read_text(encoding="utf-8")
    assert "package com.sqcocbot.app;" in src
    assert "interface IShellScreencap" in src
    assert "String capture(int format, int width, int height);" in src


# ---------------------------------------------- activity.log locking

def test_concurrent_appends_no_corruption(tmp_path):
    """G2 LOW: 4 threads x 50 JSON-line appends -> every line intact
    and parseable (the lock serializes the shared file)."""
    d = str(tmp_path / "village")
    errors = []

    def worker(tid):
        try:
            for i in range(50):
                line = json.dumps({"at": 1.0, "level": "info",
                                   "category": f"t{tid}", "text": f"step-{tid}-{i}"})
                assert log_append(d, "activity.log", line) is True
        except Exception as e:  # pragma: no cover
            errors.append(e)

    threads = [threading.Thread(target=worker, args=(t,)) for t in range(4)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert not errors
    path = tmp_path / "village" / "activity.log"
    lines = path.read_text(encoding="utf-8").splitlines()
    assert len(lines) == 200
    for line in lines:
        ev = json.loads(line)  # raises on a split/corrupted line
        assert ev["level"] == "info"


def test_concurrent_append_and_clear(tmp_path):
    """Clear (UI thread) racing appends (loop thread) never raises."""
    d = str(tmp_path / "v")
    stop = threading.Event()

    def appender():
        while not stop.is_set():
            log_append(d, "activity.log", '{"at":1,"text":"x"}')

    t = threading.Thread(target=appender)
    t.start()
    for _ in range(20):
        assert log_clear(d, "activity.log") is True
    stop.set()
    t.join()
    # File survives (empty or with trailing appends) — no exception.
    assert (tmp_path / "v").exists()


def test_kotlin_activity_log_writer():
    src = kt("ActivityLogWriter.kt")
    assert "ReentrantLock" in src
    assert "withLock" in src
    assert "fun append(" in src and "fun clear(" in src
    # The three writer sites use the locked writer; no direct
    # appendText/writeText on activity.log remains in the app code.
    botapp = kt("BotApp.kt")
    assert 'ActivityLogWriter.append(filesDir, "crash.log"' in botapp
    assert 'ActivityLogWriter.append(dir, "activity.log"' in botapp
    cs = kt("CaptureService.kt")
    assert 'ActivityLogWriter.append(dir, "activity.log"' in cs
    pages3 = (KT / "ui" / "Pages3.kt").read_text(encoding="utf-8")
    assert 'ActivityLogWriter.clear(villages.dir(acc), "activity.log"' in pages3
    for name in ("BotApp.kt", "CaptureService.kt"):
        body = kt(name)
        assert '"activity.log").appendText' not in body


# ------------------------------------------------ oem all_ok guard

def test_oem_all_ok_vacuous_guard():
    """G2 LOW: all_unknown + a11y ok must NOT be all_ok (the summary
    already says unavailable; all_ok claimed success vacuously)."""
    st = oem_status(UNKNOWN, UNKNOWN, OK, UNKNOWN)
    assert st.all_ok is False
    assert st.summary == SUM_UNAVAILABLE
    # One real detectable check passing -> all_ok (progressive).
    st2 = oem_status(OK, UNKNOWN, OK, UNKNOWN)
    assert st2.all_ok is True
    # A missing detectable check still blocks.
    st3 = oem_status(MISSING, UNKNOWN, OK, UNKNOWN)
    assert st3.all_ok is False


def test_kotlin_oem_all_ok_guard():
    src = kt("OemGuard.kt")
    assert "detectable.isNotEmpty()" in src
    assert "detectable.all { it == CHECK_OK_G2 }" in src


def test_kotlin_manager_installed_removed():
    src = kt("Hardening.kt")
    assert "fun managerInstalled" not in src
    # The guide chain still probes via resolve/getLaunchIntent.
    assert "getLaunchIntentForPackage" in src


# ------------------------------------------ CaptureService wiring

def test_kotlin_capture_service_screencap_wiring():
    src = kt("CaptureService.kt")
    # Decision + bind + loop + teardown present.
    assert "captureDecision(" in src
    assert "bindScreencapService()" in src
    assert "startScreencapLoop()" in src
    assert "stopScreencapLoop()" in src
    assert "onScreencapSourceLost()" in src
    assert "switchToProjectionFallback(" in src
    # Shizuku lifecycle: listeners registered on the screencap path,
    # released in onDestroy; UserService unbound (paired).
    assert "ShizukuBridge.init" in src
    assert "ShizukuBridge.release()" in src
    assert "Shizuku.unbindUserService(screencapArgs" in src
    assert "Shizuku.bindUserService(screencapArgs" in src
    # Screen-off guard fed by the existing receiver.
    assert "screenOn = false" in src and "screenOn = true" in src
    assert "screenCaptureAllowed(screenOn)" in src
    assert "isInteractive" in src
    # FramePool/latestFrame semantics reused for screencap frames.
    assert "framePool.acquire(w, h)" in src
    assert "copyPixelsFromBuffer(ByteBuffer.wrap(frame.bytes))" in src
    assert "BitmapFactory.decodeByteArray(frame.bytes" in src
    # Latency tracking recorded per frame.
    assert "frameLatency.record(frame.latencyMs)" in src
    # Fallback chain constants from the mirror module.
    assert "SCREENCAP_FAIL_THRESHOLD_G3" in src
    assert "SCREENCAP_INTERVAL_MS_G3" in src
    assert "SC_SWITCH_G3" in src and "SC_PAUSE_G3" in src and "SC_KEEP_G3" in src
    assert "screencapFormatDecision(screencapRawFails)" in src
    # G1 #1 guard order untouched: decision before promotion.
    i_decision = src.index("val d = decideOnStart(")
    i_promote_call = src.index("            startForegroundCompat()")
    assert i_decision < i_promote_call


def test_kotlin_shizuku_screencap_service():
    src = kt("ShizukuScreencapService.kt")
    assert "IShellScreencap.Stub()" in src
    assert "ProcessBuilder" in src
    assert '"screencap"' in src and '"-p"' in src
    assert "/data/local/tmp/sqcocbot_screencap" in src
    # G4 S2/S3: the same UserService carries shell exec + watchdog.
    assert "override fun exec(argv: Array<String>)" in src
    assert "override fun pidAlive(pkg: String)" in src
    assert "override fun restartHeadless(pkg: String, service: String)" in src
    # H1b: primary am start-service (no fgsRequired), FGS family only
    # as the last-resort fallback.
    i_primary = src.index('"am", "start-service"')
    i_fallback = src.index('"am", "start-foreground-service"')
    assert i_primary < i_fallback
    assert "pidof" in src
    # Never throws across the binder.
    assert 'return try' in src or "catch (t: Throwable)" in src


# ------------------------------------------------- depth scan (G3)

def _block_comment_depth(src):
    depth = 0
    i = 0
    n = len(src)
    while i < n:
        if src.startswith("/*", i):
            depth += 1
            i += 2
            continue
        if src.startswith("*/", i):
            depth -= 1
            i += 2
            continue
        i += 1
    return depth


def test_g3_kotlin_block_comments_balanced():
    """Kotlin block comments nest: every /* balanced by */ (depth 0).
    (G1 gotcha: `/*` inside KDoc swallows the rest of the file.)"""
    for name in ("ShizukuBridge.kt", "ShellScreencap.kt",
                 "ShizukuScreencapService.kt", "ActivityLogWriter.kt",
                 "CaptureService.kt", "OemGuard.kt", "Hardening.kt",
                 "ShellInput.kt", "WatchdogRestart.kt"):
        depth = _block_comment_depth(kt(name))
        assert depth == 0, f"{name}: unbalanced block comments (depth {depth})"