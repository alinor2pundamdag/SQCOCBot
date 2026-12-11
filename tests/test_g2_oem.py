"""G2 OEM kill-mitigation tests (BLUEPRINT_V031 §2c, REA #2 HIGH).

Covers:
- OEM status state machine: which checks pass -> what summary/all_ok
  (honest: unknown never blocks, missing always blocks, a11y off is
  the headline).
- a11y-off detection -> pause decision (never dead-tap) + warn-once
  when off since the start.
- Copy honesty: no single "whitelisted" claim when only DoZE checked;
  per-check status lines; manual-guide fallback text present.
- Staleness: a11y state is live (re-checked each render), the OEM
  status card re-renders on refresh.
- Kotlin wiring probes: OemGuard.kt / Hardening.kt / OemSteps.kt /
  CaptureService.kt / Onboarding.kt / Pages3.kt structure.
- Strings: 17 langs generated, oem_* keys present, %s format kept.

Python mirror: core/oem.py. Kotlin mirrors: OemGuard.kt, Hardening.kt,
ui/OemSteps.kt, CaptureService.kt (A11yMonitor), ui/Onboarding.kt,
ui/Pages3.kt (Settings OEM card).
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.oem import (  # noqa: E402
    A11Y_NOTIF_TEXT,
    A11Y_NOTIF_TITLE,
    A11Y_POLL_INTERVAL_MS,
    CHECK_A11Y,
    CHECK_AUTOSTART,
    CHECK_DOZE,
    CHECK_LAUNCH,
    MISSING,
    OK,
    UNKNOWN,
    MIUI_AUTOSTART_ACTIVITY,
    MON_ALERT,
    MON_RUNNING,
    MON_WARN,
    OEM_ALL_OK_TEXT,
    OEM_A11Y_OFF_TEXT,
    OEM_PARTIAL_TEXT,
    OEM_UNAVAILABLE_TEXT,
    SUM_A11Y_OFF,
    SUM_ALL_OK,
    SUM_PARTIAL,
    SUM_UNAVAILABLE,
    a11y_monitor_decision,
    autostart_status_text,
    doze_status_text,
    first_resolvable,
    launch_status_text,
    oem_intents,
    oem_status,
    summarize,
)

KT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
RES = ROOT / "android" / "app" / "src" / "main" / "res"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------------------ summary logic

def test_summarize_a11y_off_is_headline():
    # a11y off dominates every other state (dead taps).
    assert summarize(OK, OK, MISSING, OK) == SUM_A11Y_OFF
    assert summarize(MISSING, MISSING, MISSING, MISSING) == SUM_A11Y_OFF


def test_summarize_partial_when_missing_detectable():
    assert summarize(MISSING, OK, OK, OK) == SUM_PARTIAL
    assert summarize(OK, OK, OK, MISSING) == SUM_PARTIAL
    # unknown never triggers partial (honest: not detectable != broken).
    assert summarize(OK, UNKNOWN, OK, UNKNOWN) == SUM_ALL_OK


def test_summarize_unavailable_when_nothing_detectable():
    # launch + autostart unknown, doze missing -> partial (doze detectable).
    assert summarize(MISSING, UNKNOWN, OK, UNKNOWN) == SUM_PARTIAL
    # all unknown except a11y ok -> unavailable.
    assert summarize(UNKNOWN, UNKNOWN, OK, UNKNOWN) == SUM_UNAVAILABLE
    assert summarize(UNKNOWN, UNKNOWN, OK, OK) == SUM_ALL_OK


def test_all_ok_counts_only_detectable():
    st = oem_status(OK, UNKNOWN, OK, UNKNOWN)
    assert st.all_ok is True  # unknown does not block (progressive)
    assert st.summary == SUM_ALL_OK
    st2 = oem_status(MISSING, UNKNOWN, OK, UNKNOWN)
    assert st2.all_ok is False
    assert st2.summary == SUM_PARTIAL
    st3 = oem_status(OK, OK, MISSING, OK)
    assert st3.all_ok is False  # a11y off -> never all_ok
    assert st3.summary == SUM_A11Y_OFF


def test_checks_display_order():
    st = oem_status(OK, OK, OK, OK)
    order = [c.check for c in st.checks]
    assert order == [CHECK_DOZE, CHECK_LAUNCH, CHECK_A11Y, CHECK_AUTOSTART]


# --------------------------------------------------------------- a11y monitor

def test_a11y_monitor_first_tick_on_is_noop():
    d = a11y_monitor_decision(None, True)
    assert (d.notify, d.pause, d.status_text) == (False, False, "")


def test_a11y_monitor_still_on_is_noop():
    d = a11y_monitor_decision(True, True)
    assert (d.notify, d.pause, d.status_text) == (False, False, "")


def test_a11y_monitor_was_on_now_off_pauses():
    # REA #2: MagicOS turns a11y off after a kill -> pause, never dead-tap.
    d = a11y_monitor_decision(True, False)
    assert d.notify is True
    assert d.pause is True
    assert "accessibility off" in d.status_text


def test_a11y_monitor_off_since_start_warns_once():
    # First tick already off: notify (user warned at startup) but do
    # NOT pause-loop (the bot never had control).
    d = a11y_monitor_decision(None, False)
    assert d.notify is True
    assert d.pause is False


def test_a11y_monitor_still_off_does_not_repeat():
    # prev off, still off -> no-op (already warned/paused; no spam).
    d = a11y_monitor_decision(False, False)
    assert (d.notify, d.pause) == (False, False)


def test_a11y_monitor_reenabled_is_noop():
    # Back on -> no notify, no pause (the pause decision already fired).
    d = a11y_monitor_decision(False, True)
    assert (d.notify, d.pause) == (False, False)


def test_a11y_poll_interval_is_2s():
    assert A11Y_POLL_INTERVAL_MS == 2000


# ------------------------------------------------------------------ copy honesty

def test_no_single_whitelisted_claim():
    # The old false-reassurance copy must be gone from the UI flow.
    onb = kt("ui/Onboarding.kt")
    assert "isBatteryWhitelisted" not in onb
    assert "batt_allowed" not in onb and "batt_missing" not in onb
    # The deprecated API remains (compat) but is documented DoZE-only.
    hard = kt("Hardening.kt")
    assert "@Deprecated" in hard
    assert "false reassurance" in hard


def test_per_check_status_lines():
    assert "restricted" in doze_status_text(MISSING)
    assert "unrestricted" in doze_status_text(OK)
    assert "unknown" in doze_status_text(UNKNOWN)
    assert "NOT allowed" in launch_status_text(MISSING)
    assert "cannot detect" in launch_status_text(UNKNOWN)
    assert "allowed (detected)" in launch_status_text(OK)
    assert "no manager app found" in autostart_status_text(UNKNOWN)


def test_summary_copy_no_whitelisted_word():
    # Honest copy: "checks pass" / "only part" / "does not expose" —
    # never a bare "whitelisted" claim.
    for text in (OEM_ALL_OK_TEXT, OEM_PARTIAL_TEXT, OEM_UNAVAILABLE_TEXT,
                 OEM_A11Y_OFF_TEXT):
        assert "whitelisted" not in text.lower()
    assert "may still kill" in OEM_PARTIAL_TEXT
    assert "taps are dead" in OEM_A11Y_OFF_TEXT


def test_a11y_off_notification_copy():
    assert "taps are dead" in A11Y_NOTIF_TITLE
    assert "paused" in A11Y_NOTIF_TEXT


# ------------------------------------------------------------------ intent chain

def test_oem_intent_chain_order_and_targets():
    specs = oem_intents()
    names = [s[0] for s in specs]
    assert names == ["honor_launch", "miui_autostart", "huawei_launch",
                     "battery_settings"]
    # Each entry is (name, kind, target); kinds are pkg/cmp/action.
    for name, kind, target in specs:
        assert kind in ("pkg", "cmp", "action")
        assert target  # no empty target


def test_first_resolvable_picks_first_match():
    got = first_resolvable(
        oem_intents(),
        lambda name, kind, target: name in ("miui_autostart", "huawei_launch"),
    )
    assert got == "miui_autostart"


def test_first_resolvable_none_falls_back():
    got = first_resolvable(oem_intents(), lambda name, kind, target: False)
    assert got is None  # caller shows the manual guide


# --------------------------------------------------------------- Kotlin wiring

def test_kotlin_oem_guard_mirror():
    src = kt("OemGuard.kt")
    for const in ("A11Y_POLL_INTERVAL_MS_G2", "OK_G2", "MISSING_G2",
                  "UNKNOWN_G2", "SUM_ALL_OK_G2", "SUM_PARTIAL_G2",
                  "SUM_UNAVAILABLE_G2", "SUM_A11Y_OFF_G2"):
        assert const in src
    assert "fun oemStatusRaw" in src
    assert "fun a11yMonitorDecision" in src
    assert "fun oemIntents" in src
    assert "fun firstResolvable" in src
    # Mirror constants match the Python values.
    assert 'A11Y_POLL_INTERVAL_MS_G2: Long = 2000L' in src
    assert 'HONOR_LAUNCH_PKG_G2 = "com.hihonor.systemmanager"' in src
    assert 'HUAWEI_LAUNCH_PKG_G2 = "com.huawei.systemmanager"' in src


def test_kotlin_hardening_oem_helpers():
    src = kt("Hardening.kt")
    assert "fun dozeCheck" in src
    assert "fun launchCheck" in src
    assert "fun autostartCheck" in src
    assert "fun oemStatus" in src
    assert "fun oemGuideIntent" in src
    # G3 (G2 LOW): managerInstalled removed — dead code (the guide
    # chain probes via getLaunchIntentForPackage/resolveActivity).
    assert "fun managerInstalled" not in src
    # The intent chain is walked with try/catch each (never a fake success).
    assert "firstResolvable(oemIntents())" in src
    # Deprecated false-reassurance API kept but documented.
    assert "@Deprecated" in src
    assert "isBatteryWhitelisted" in src


def test_kotlin_a11y_monitor_wired_in_capture_service():
    src = kt("CaptureService.kt")
    assert "a11yMonitorDecision" in src
    assert "A11Y_POLL_INTERVAL_MS_G2" in src
    assert "postA11yOffNotification" in src
    assert "requestPause()" in src  # pause, never dead-tap
    # Ticker starts on its own thread and is torn down in finally.
    assert 'HandlerThread("a11y-monitor")' in src
    assert "a11yMonitorHandler?.removeCallbacksAndMessages(null)" in src
    # Notification copy mirrors core/oem.py.
    assert "A11Y_NOTIF_TITLE_G2" in src and "A11Y_NOTIF_TEXT_G2" in src


def test_kotlin_oem_steps_shared_flow():
    src = kt("ui/OemSteps.kt")
    assert "fun render" in src
    # Four checks rendered, each with honest state.
    assert "dozeStatusText" in src
    assert "launchStatusText" in src
    assert "autostartStatusText" in src
    # a11y red line + fix link.
    assert "oem_a11y_dead" in src
    assert "oem_a11y_fix" in src
    # Manual-guide fallback when no intent resolves.
    assert "oemGuideIntent" in src
    assert "oem_manual_guide" in src
    # Summary: never a single whitelisted claim.
    assert "oem_all_ok" in src and "oem_partial" in src
    assert "oem_unavailable" in src


def test_kotlin_onboarding_uses_oem_flow():
    src = kt("ui/Onboarding.kt")
    assert "oem_title" in src
    assert "OemSteps.render" in src
    # Old single-check battery block replaced.
    assert "isBatteryWhitelisted" not in src


def test_kotlin_settings_oem_card():
    src = kt("ui/Pages3.kt")
    assert "oem_title" in src
    assert "OemSteps.render" in src
    # Refresh button + last-check timestamp.
    assert "oem_refresh" in src
    assert "oem_checked" in src
    assert "renderOem" in src


# ------------------------------------------------------------------- strings

def test_oem_strings_in_all_17_langs():
    langs = ["en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
             "hi", "zh", "ja", "ko", "id", "vi", "th"]
    for lang in langs:
        folder = RES / ("values" if lang == "en" else f"values-{lang}")
        path = folder / "strings.xml"
        assert path.exists(), f"missing strings.xml for {lang}"
        text = path.read_text(encoding="utf-8")
        for key in ("oem_title", "oem_desc", "oem_launch_guide",
                    "oem_manual_guide", "oem_a11y_dead", "oem_a11y_fix",
                    "oem_a11y_ok", "oem_all_ok", "oem_partial",
                    "oem_unavailable", "oem_refresh", "oem_checked"):
            assert f'name="{key}"' in text, f"{lang}: missing {key}"


def test_oem_checked_format_specifier_kept():
    text = (RES / "values" / "strings.xml").read_text(encoding="utf-8")
    # %s must survive (format_fix keeps format specifiers).
    assert 'name="oem_checked">Last check: %s<' in text


def test_manual_guide_mentions_honor_steps():
    # The manual guide is the fallback when no OEM intent resolves:
    # it must name the real Honor path (App launch → Manage
    # automatically) so the user is never stuck.
    text = (RES / "values" / "strings.xml").read_text(encoding="utf-8")
    m = re.search(r'name="oem_manual_guide">(.*?)</string>', text)
    assert m, "oem_manual_guide missing"
    guide = m.group(1)
    assert "App launch" in guide
    assert "Manage automatically" in guide
    assert "Run in background" in guide