"""G5 tests (BLUEPRINT_V031 §3 S4 + Settings/status UI + G4 NOTE cleanup).

- Boot coordination (S4): pending_boot_start flag lifecycle (set /
  consume / stale by age / stale by version), the BootReceiver
  decision matrix (wdBoot x wasRunning x freshness x Shizuku gate x
  ready -> none/rearm/headless-offer/guide), and the honesty rule
  (receiver is notify-only; capture starts on an explicit user
  action — no auto-capture without consent).
- Prefs 63 -> 66: shizukuEnabled (OFF) / captureMethod (auto) /
  inputMethod (auto) in schema + golden + app-settings.json + Kotlin
  defaults + Settings UI bindings; rationale in SETTINGS_DEFAULTS.md.
- Status UI: 5-state badge tone decision (py + kt mirror), badge/fix
  strings in all 17 langs, watchdog snapshot holder wired
  (CaptureService sync/teardown, Settings card reads it).
- Pairing guide: g5_pair_* present in every lang, referenced by
  Onboarding + Settings, GitHub APK v13.6.0 note (Play stuck 13.5.4),
  NO in-app download claim.
- G4 NOTE cleanup:
  (a) restart-bool: WatchdogDriver RECORDS the restart result
      (last_restart_ok / last_restart_at_ms) instead of discarding
      it; the retry budget is still burned by dead polls (bounded
      behavior unchanged).
  (b) healthy-reset: healthy_reset_decision is WIRED into the driver
      tick (stricter: reset only after HEALTHY_AFTER_MS of
      continuous uptime; permissive default keeps pre-G5 behavior).
  (c) depth-scan: the G3 crude scanner false-positived on OcrReader
      (a */ inside a triple-quoted regex); the G5 syntax-aware
      scanner (strings/chars/line-comments/templates) scans ALL
      .kt files — every one balanced at depth 0.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core import settings_schema as S  # noqa: E402
from core.boot_coord import (  # noqa: E402
    BOOT_FLAG_MAX_AGE_MS,
    BOOT_GUIDE,
    BOOT_HEADLESS,
    BOOT_NONE,
    BOOT_REARM,
    CONSUME_GUIDE,
    CONSUME_HEADLESS,
    CONSUME_NONE,
    boot_consume_decision,
    boot_flag_state,
    boot_start_decision,
)
from core.shizuku import (  # noqa: E402
    ST_DISABLED,
    ST_NOT_INSTALLED,
    ST_NOT_STARTED,
    ST_PERMISSION,
    ST_READY,
    shizuku_status_tone,
)
from core.watchdog_restart import (  # noqa: E402
    BACKOFF_BASE_MS,
    HEALTHY_AFTER_MS,
    MAX_RETRIES,
    ShellWatchdog,
    WatchdogDriver,
)

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
RES = ROOT / "android" / "app" / "src" / "main" / "res"
LANGS = ["en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
         "hi", "zh", "ja", "ko", "id", "vi", "th"]


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


def ui(name):
    return (KT / "ui" / name).read_text(encoding="utf-8")


# ------------------------------------------------- S4 flag lifecycle

def test_flag_absent():
    assert boot_flag_state(False, 0, None, 1000, "0.3.1") == "absent"


def test_flag_fresh():
    assert boot_flag_state(True, 900_000, "0.3.1", 1_000_000, "0.3.1") == "fresh"


def test_flag_stale_by_age():
    now = 10 * BOOT_FLAG_MAX_AGE_MS
    assert boot_flag_state(True, now - BOOT_FLAG_MAX_AGE_MS - 1, "0.3.1",
                           now, "0.3.1") == "stale"
    # Exactly at the window boundary is still fresh (age > max is stale).
    assert boot_flag_state(True, now - BOOT_FLAG_MAX_AGE_MS, "0.3.1",
                           now, "0.3.1") == "fresh"


def test_flag_stale_by_version():
    assert boot_flag_state(True, 900_000, "0.3.0", 1_000_000, "0.3.1") == "stale"


def test_flag_stale_no_timestamp():
    assert boot_flag_state(True, 0, "0.3.1", 1_000_000, "0.3.1") == "stale"
    assert boot_flag_state(True, None, "0.3.1", 1_000_000, "0.3.1") == "stale"


def test_flag_stale_future_clock():
    # Clock moved backwards: age < 0 -> stale (never offer from a
    # future-dated flag).
    assert boot_flag_state(True, 2_000_000, "0.3.1", 1_000_000, "0.3.1") == "stale"


# ------------------------------------------------- S4 decision matrix

def test_boot_decision_no_wdbot():
    assert boot_start_decision(False, True, True, True, True) == BOOT_NONE
    assert boot_start_decision(False, False, False, True, False) == BOOT_NONE


def test_boot_decision_not_running_or_stale():
    # wdBoot on but bot was not running -> nothing to re-arm.
    assert boot_start_decision(True, False, True, True, True) == BOOT_REARM
    # Stale wasRunning flag (G1 #7) -> classic re-arm prompt, never
    # the Shizuku paths.
    assert boot_start_decision(True, True, False, True, True) == BOOT_REARM


def test_boot_decision_gate_off_is_classic_rearm():
    # Shizuku gate OFF (the default) -> the classic re-grant prompt:
    # the boot path never pushes Shizuku on an opted-out user.
    assert boot_start_decision(True, True, True, False, True) == BOOT_REARM
    assert boot_start_decision(True, True, True, False, False) == BOOT_REARM


def test_boot_decision_shizuku_paths():
    assert boot_start_decision(True, True, True, True, True) == BOOT_HEADLESS
    assert boot_start_decision(True, True, True, True, False) == BOOT_GUIDE


def test_boot_consume_matrix():
    assert boot_consume_decision("absent", True, True) == CONSUME_NONE
    assert boot_consume_decision("stale", True, True) == CONSUME_NONE
    # Gate turned OFF after boot -> no nag (opt-out respected).
    assert boot_consume_decision("fresh", False, True) == CONSUME_NONE
    assert boot_consume_decision("fresh", True, True) == CONSUME_HEADLESS
    assert boot_consume_decision("fresh", True, False) == CONSUME_GUIDE


def test_kotlin_boot_mirror():
    src = kt("BootCoordination.kt")
    for fn in ("fun bootFlagStateG5(", "fun bootStartDecisionG5(",
               "fun bootConsumeDecisionG5("):
        assert fn in src, fn
    # Same freshness window + same decision kinds as the Python mirror.
    assert "BOOT_FLAG_MAX_AGE_MS_G5 = 3_600_000L" in src
    for kind in ('"none"', '"rearm_notify"', '"headless_offer"', '"guide"'):
        assert kind in src, kind


def test_boot_receiver_sets_pending_flag_and_copies():
    src = kt("BootReceiver.kt")
    # Pending flag set (timestamp + version) for the Shizuku paths.
    assert "KEY_PENDING_BOOT" in src
    assert "BOOT_HEADLESS_G5 || decision == BOOT_GUIDE_G5" in src
    assert "putLong(KEY_PENDING_AT" in src
    assert "putString(KEY_PENDING_VER" in src
    # Notification copy per decision (headless-offer / guide / classic
    # G6 LOW: classic copy is localized too — no hardcoded EN strings).
    assert "g5_boot_notif_headless" in src
    assert "g5_boot_notif_guide" in src
    assert "g5_boot_notif_classic" in src
    assert "g5_boot_notif_classic_stale" in src
    assert '"Bot was running' not in src  # no hardcoded copy left
    # Shizuku state probed through the bridge (never crashes absent).
    assert "ShizukuBridge.isReady" in src
    # HONESTY: the receiver is notify-only — it never starts the
    # service itself (no auto-capture without consent).
    assert "startForegroundService" not in src
    assert "startService" not in src


def test_main_activity_consumes_flag_and_offers():
    src = kt("MainActivity.kt")
    assert "consumeBootStart" in src
    # Freshness rules reused (G1 #7) + flag consumed once.
    assert "bootFlagStateG5" in src
    assert "remove(BootReceiver.KEY_PENDING_BOOT)" in src
    # Re-probe at consume time (trusted-Wi-Fi auto-start may have
    # come up between boot and the tap).
    assert "ShizukuBridge.isReady" in src
    assert "bootConsumeDecisionG5" in src
    # Offer dialogs (explicit user action), never a silent auto-start.
    assert "g5_boot_headless_title" in src
    assert "g5_boot_guide_title" in src
    assert "AlertDialog" in src
    # Headless start goes through the SAME service path as the
    # watchdog restart (EXTRA_HEADLESS, no projection extras).
    assert "CaptureService.EXTRA_HEADLESS_G4" in src
    assert "startHeadlessBoot" in src


# ------------------------------------------------- prefs 63 -> 66

def test_pref_count_and_new_fields():
    assert len(S.PREF_FIELDS) == 66
    by_path = {f.path: f for f in S.PREF_FIELDS}
    assert by_path["shizukuEnabled"].default is False
    assert by_path["shizukuEnabled"].type == "bool"
    assert by_path["captureMethod"].default == "auto"
    assert by_path["captureMethod"].enum == ("auto", "screencap", "projection")
    assert by_path["inputMethod"].default == "auto"
    assert by_path["inputMethod"].enum == ("auto", "input", "accessibility")


def test_shizuku_prefs_in_golden_and_assets():
    golden = json.loads((ROOT / "tests" / "fixtures" / "settings_golden.json")
                        .read_text(encoding="utf-8"))
    assets = json.loads((ROOT / "assets" / "settings" / "app-settings.json")
                        .read_text(encoding="utf-8"))
    for store in (golden["app"]["prefs"], assets["prefs"]):
        assert store["shizukuEnabled"] is False
        assert store["captureMethod"] == "auto"
        assert store["inputMethod"] == "auto"
    assert len(golden["app"]["prefs"]) == 66


def test_kotlin_prefs_defaults_include_shizuku():
    src = kt("SettingsStore.kt")
    assert 'put("shizukuEnabled", false)' in src
    assert 'put("captureMethod", "auto")' in src
    assert 'put("inputMethod", "auto")' in src


def test_settings_ui_binds_the_three_prefs():
    src = ui("Pages3.kt")
    assert '"prefs.shizukuEnabled"' in src   # check() toggle
    assert '"prefs.captureMethod"' in src    # dropdown
    assert '"prefs.inputMethod"' in src      # dropdown


def test_defaults_rationale_documented():
    doc = (ROOT / "docs" / "SETTINGS_DEFAULTS.md").read_text(encoding="utf-8")
    assert "| shizukuEnabled | false |" in doc
    assert "| captureMethod | \"auto\" |" in doc
    assert "| inputMethod | \"auto\" |" in doc


# ------------------------------------------------- status UI decisions

def test_status_tone_mapping():
    assert shizuku_status_tone(ST_READY) == "ok"
    assert shizuku_status_tone(ST_DISABLED) == "info"
    assert shizuku_status_tone(ST_NOT_INSTALLED) == "bad"
    assert shizuku_status_tone(ST_NOT_STARTED) == "warn"
    assert shizuku_status_tone(ST_PERMISSION) == "warn"
    assert shizuku_status_tone("garbage") == "info"  # never crash the card


def test_kotlin_status_tone_mirror():
    src = kt("ShizukuBridge.kt")
    assert "fun shizukuStatusToneG5(" in src
    assert 'ST_READY_G3 -> "ok"' in src
    assert 'ST_NOT_INSTALLED_G3 -> "bad"' in src
    # Fix link: launch intent for the Shizuku app (null when absent —
    # the caller shows the install note; NO in-app download).
    assert "fun launchIntent(" in src
    assert "getLaunchIntentForPackage" in src


def test_status_card_strings_all_langs():
    keys = ["g5_shizuku_title", "g5_shizuku_toggle", "g5_st_ready",
            "g5_st_disabled", "g5_st_not_installed", "g5_st_not_started",
            "g5_st_permission", "g5_fix_start", "g5_perm_note",
            "g5_install_note", "g5_capture_method", "g5_cap_auto",
            "g5_cap_screencap", "g5_cap_projection",
            "g5_capture_method_desc", "g5_inp_auto", "g5_inp_input",
            "g5_inp_a11y", "g5_wd_status", "g5_wd_armed", "g5_wd_disarmed",
            "g5_wd_last", "g5_wd_last_none", "g5_wd_ok", "g5_wd_fail",
            "g5_wd_retries", "g5_oem_link"]
    for lang in LANGS:
        folder = RES / ("values" if lang == "en" else f"values-{lang}")
        text = (folder / "strings.xml").read_text(encoding="utf-8")
        for k in keys:
            assert f'name="{k}"' in text, f"{lang} missing {k}"


def test_status_card_wired_in_settings():
    src = ui("Pages3.kt")
    # 5-state badge via the pure tone decision + per-state fix link.
    assert "shizukuStatusToneG5" in src
    assert "bg_badge_ok" in src and "bg_badge_bad" in src
    assert "ST_NOT_INSTALLED_G3" in src      # install-note branch
    assert "ST_NOT_STARTED_G3" in src        # open-Shizuku branch
    assert "ST_PERMISSION_G3" in src         # permission-note branch
    assert "g5_install_note" in src          # GitHub APK note, no download
    # Watchdog snapshot row (armed/disarmed + last restart + retries).
    assert "WatchdogStatus" in src
    assert "g5_wd_retries" in src


def test_watchdog_status_holder_wired():
    src = kt("WatchdogRestart.kt")
    assert "object WatchdogStatus" in src
    assert "fun sync(" in src
    svc = kt("CaptureService.kt")
    # Synced per tick (live snapshot) + disarmed on teardown (paired).
    assert "WatchdogStatus.sync(watchdog, watchdogDriver)" in svc
    assert "WatchdogStatus.disarm()" in svc


# ------------------------------------------------- pairing guide

def test_pairing_guide_present_and_honest():
    en = (RES / "values" / "strings.xml").read_text(encoding="utf-8")
    # Step-by-step guide: install (GitHub APK), pair (wireless
    # debugging + adb pair example), start, verify.
    for k in ("g5_pair_title", "g5_pair_1", "g5_pair_2", "g5_pair_3",
              "g5_pair_4", "g5_pair_note"):
        assert f'name="{k}"' in en, k
    assert "13.6.0" in en          # GitHub APK version
    assert "13.5.4" in en          # Play Store stale note
    assert "RikkaApps/Shizuku" in en  # GitHub releases pointer
    assert "adb pair" in en        # pairing command example
    assert "no download inside this app" in en  # honest: guidance only
    # Reboot honesty: the Shizuku session ends at every reboot.
    assert "after every reboot" in en


def test_pairing_guide_in_onboarding_and_settings():
    onb = ui("Onboarding.kt")
    for k in ("g5_shizuku_title", "g5_pair_title", "g5_pair_1", "g5_pair_4",
              "g5_pair_note"):
        assert f"R.string.{k}" in onb, k
    st = ui("Pages3.kt")
    for k in ("g5_pair_title", "g5_pair_1", "g5_pair_2", "g5_pair_3",
              "g5_pair_4", "g5_pair_note"):
        assert f"R.string.{k}" in st, k


def test_boot_offer_strings_all_langs():
    keys = ["g5_boot_notif_headless", "g5_boot_notif_guide",
            "g5_boot_notif_classic", "g5_boot_notif_classic_stale",
            "g5_boot_headless_title", "g5_boot_headless_msg",
            "g5_boot_headless_go", "g5_boot_headless_started",
            "g5_boot_guide_title", "g5_boot_guide_msg", "g5_boot_open_shizuku"]
    for lang in LANGS:
        folder = RES / ("values" if lang == "en" else f"values-{lang}")
        text = (folder / "strings.xml").read_text(encoding="utf-8")
        for k in keys:
            assert f'name="{k}"' in text, f"{lang} missing {k}"


# ------------------------------------------------- G4 NOTE (a): restart-bool

class _Sched:
    def __init__(self):
        self.jobs = []

    def __call__(self, delay_ms, action):
        self.jobs.append((delay_ms, action))

    def run_all(self):
        for _, action in self.jobs:
            action()
        self.jobs.clear()


def _driver(alive_state, failures, restart_ok=True, up_ms=None):
    wd = ShellWatchdog(on_failure=lambda: failures.append("notify"))
    kw = {} if up_ms is None else {"up_ms": up_ms}
    drv = WatchdogDriver(
        watchdog=wd,
        poll_alive=lambda: alive_state["alive"],
        restart=lambda: (alive_state.setdefault("restarts", []).append(1),
                         restart_ok)[1],
        schedule=_Sched(),
        **kw,
    )
    return wd, drv


def test_restart_result_recorded_not_discarded():
    """G4 NOTE (a): the restart boolean is RECORDED (status card reads
    it) — success and failure both observable; last_restart_at_ms set.
    Bounded behavior unchanged: the budget is burned by dead polls."""
    alive = {"alive": False}
    failures = []
    wd, drv = _driver(alive, failures, restart_ok=True)
    drv.start()
    for _ in range(MAX_RETRIES):
        t = drv.tick()
        assert t.action == "restart"
    drv._schedule.run_all()
    assert drv.last_restart_ok is True
    assert drv.last_restart_at_ms > 0
    # Failure path: a restart the shell rejects is recorded as False
    # (and STILL burns its budget slot — dead-poll-driven, unchanged).
    alive2 = {"alive": False}
    failures2 = []
    wd2, drv2 = _driver(alive2, failures2, restart_ok=False)
    drv2.start()
    for _ in range(MAX_RETRIES):
        drv2.tick()
    drv2._schedule.run_all()
    assert drv2.last_restart_ok is False
    t = drv2.tick()  # budget spent -> notify once (unchanged ladder)
    assert t.action == "notify_fail"
    assert failures2 == ["notify"]


def test_kotlin_restart_result_recorded():
    src = kt("WatchdogRestart.kt")
    assert "var lastRestartOk: Boolean?" in src
    assert "var lastRestartAtMs: Long" in src
    # The scheduled action records the result instead of discarding it.
    assert "lastRestartOk = restart()" in src
    assert "lastRestartAtMs = System.currentTimeMillis()" in src


# ------------------------------------------------- G4 NOTE (b): healthy-reset

def test_healthy_reset_wired_strict():
    """G4 NOTE (b): healthy_reset_decision drives the ladder reset —
    a service that is back but not yet continuously healthy (up < 90s)
    KEEPS the ladder (no reset); after HEALTHY_AFTER_MS it resets."""
    alive = {"alive": False}
    failures = []
    up = {"ms": 0}
    wd, drv = _driver(alive, failures, up_ms=lambda: up["ms"])
    drv.start()
    for _ in range(3):
        drv.tick()
    assert wd.state.attempt == 3
    alive["alive"] = True
    # Back, but only 10s of uptime: strict reset says WAIT (ladder kept).
    up["ms"] = 10_000
    t = drv.tick()
    assert t.action == "wait" and t.reason == "healthy-wait"
    assert wd.state.attempt == 3  # NOT reset
    # Now continuously up past the threshold: the reset is wired.
    up["ms"] = HEALTHY_AFTER_MS
    t2 = drv.tick()
    assert t2.action == "wait"
    assert wd.state.attempt == 0  # reset (stricter path exercised)
    # Next kill backs off from the base again.
    alive["alive"] = False
    t3 = drv.tick()
    assert t3.action == "restart" and t3.delay_ms == BACKOFF_BASE_MS


def test_healthy_reset_default_permissive():
    """Pre-G5 callers/tests keep the old behavior: without an up_ms
    source every alive poll is healthy (reset)."""
    alive = {"alive": False}
    wd, drv = _driver(alive, [])
    drv.start()
    for _ in range(2):
        drv.tick()
    assert wd.state.attempt == 2
    alive["alive"] = True
    t = drv.tick()
    assert t.action == "wait" and wd.state.attempt == 0


def test_kotlin_healthy_reset_wired():
    src = kt("WatchdogRestart.kt")
    assert "healthyResetDecisionG4(upMs()" in src
    assert "upMs: () -> Long = { HEALTHY_AFTER_MS_G4 }" in src
    assert '"healthy-wait"' in src
    # CaptureService wires the REAL uptime (stricter path in prod).
    # G6 LOW: uptimeMillis (monotonic), not wall clock.
    svc = kt("CaptureService.kt")
    assert "upMs = { SystemClock.uptimeMillis() - watchdogArmedAtMs }" in svc


# ------------------------------------------------- G4 NOTE (c): depth-scan

def _kt_block_depth(src):
    """Block-comment depth with Kotlin syntax awareness (G5 replaces
    the G3 crude scanner, which false-positived on OcrReader.kt — a
    */ inside the triple-quoted regex `(\\d+)\\s*/\\s*(\\d+)`).

    Tracks: line comments (//), NESTED block comments (/* */), "..."
    strings (escapes + ${...} templates with nested quotes), triple-
    quoted strings, and 'c' char literals. Inside a block comment only
    /* and */ matter (Kotlin nests them; quotes there are text)."""
    depth = 0
    i = 0
    n = len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if depth == 0:
            if c == "/" and nxt == "/":
                j = src.find("\n", i)
                i = n if j == -1 else j + 1
                continue
            if c == "/" and nxt == "*":
                depth += 1
                i += 2
                continue
            if c == '"':
                if src.startswith('"""', i):
                    j = i + 3
                    while j < n:
                        if src[j] == "\\" and j + 1 < n:
                            j += 2
                            continue
                        if src.startswith('"""', j):
                            j += 3
                            break
                        j += 1
                    i = j
                    continue
                j = i + 1
                while j < n:
                    ch = src[j]
                    if ch == "\\":
                        j += 2
                        continue
                    if ch == "$" and j + 1 < n and src[j + 1] == "{":
                        brace = 1
                        j += 2
                        while j < n and brace > 0:
                            if src[j] == "{":
                                brace += 1
                            elif src[j] == "}":
                                brace -= 1
                            j += 1
                        continue
                    if ch == '"':
                        j += 1
                        break
                    j += 1
                i = j
                continue
            if c == "'":
                j = i + 1
                while j < n:
                    if src[j] == "\\":
                        j += 2
                        continue
                    if src[j] == "'":
                        j += 1
                        break
                    j += 1
                i = j
                continue
            i += 1
            continue
        if c == "/" and nxt == "*":
            depth += 1
            i += 2
            continue
        if c == "*" and nxt == "/":
            depth -= 1
            i += 2
            continue
        i += 1
    return depth


def test_scanner_catches_the_g3_false_positive():
    """The scanner itself: crude count says -1 on OcrReader (the
    documented false positive); the aware scanner says 0."""
    src = (KT / "OcrReader.kt").read_text(encoding="utf-8")
    assert src.count("/*") - src.count("*/") == -1  # crude: broken
    assert _kt_block_depth(src) == 0                 # aware: balanced
    # And it still catches REAL imbalance (the G1 Phase-B trap).
    assert _kt_block_depth("val a = 1 /* open") == 1
    assert _kt_block_depth('val s = "/* not a comment"') == 0
    assert _kt_block_depth("// /* line comment */\nval b = 2") == 0


def test_g5_all_kotlin_files_balanced():
    """G4 NOTE (c): scope extended from the G3 file list to ALL .kt
    files with the syntax-aware scanner (OcrReader included)."""
    files = sorted((KT).rglob("*.kt"))
    assert len(files) >= 30  # the tree grew; guard against empty scans
    bad = []
    for p in files:
        d = _kt_block_depth(p.read_text(encoding="utf-8"))
        if d != 0:
            bad.append((p.name, d))
    assert not bad, f"unbalanced block comments: {bad}"