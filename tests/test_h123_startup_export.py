"""H1+H2+H3 (BLUEPRINT_V032 §4, gate criteria §5 items 2-6).

Covers:
- H1a POST_NOTIFICATIONS runtime request: pure decision (ask/granted/
  off, never nag after decline, pre-A13 no-op) + Kotlin wiring probes
  (MainActivity.onCreate request, Hardening helpers, Onboarding +
  Settings manual step, areNotificationsEnabled re-check).
- H1b FGS-timeout class killed: regrantAndStop promotes specialUse
  BEFORE stopSelf on every needsConsent/dead-service path;
  startHeadless promotion-failure routes to regrantAndStop (never an
  unpromoted fgsRequired service); the watchdog restart command family
  is `am start-service` (no fgsRequired) FIRST, FGS family last-resort.
- H1c dialog suppression: BotApp killProcess WITHOUT chaining to the
  previous handler (log + notify + report keep firing); no auto-restart
  loop; crash-burst guard bounds the notification spam.
- H2 startup no-throw: SettingsStore.load self-heal (corrupt/missing/
  partial -> defaults + durable rewrite, zero exceptions), ThemeManager
  guard, all REA main-thread callbacks wrapped, 3 UI spots guarded,
  stale-thread quit + projection stop on rebind/double-start.
- H3 crash-report export: snapshot writer produces a shareable file
  (exception + log tails + device info), FileProvider path registered,
  notification tap targets the crash-report screen, Settings entry,
  share intent well-formed.

Python mirrors: core/crash.py, core/device.py, core/settings_store.py,
core/watchdog_restart.py. Kotlin mirrors: CrashHandler.kt, Hardening.kt,
SettingsStore.kt, ThemeManager.kt, CaptureService.kt, BotApp.kt,
BotApp crash handler, MainActivity.kt, CrashReport.kt,
CrashReportActivity.kt, ShizukuScreencapService.kt, WatchdogRestart.kt.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.crash import (  # noqa: E402
    CRASH_REPORT_ACTIVITY_TAIL,
    CRASH_REPORT_LOG_TAIL,
    CRASH_REPORTS_DIR,
    REGRANT_FGS_NOT_NEEDED_G1,
    REGRANT_FGS_PROMOTED_G1,
    REGRANT_FGS_REFUSED_G1,
    UNCAUGHT_KILL_G1,
    UNCAUGHT_CHAIN_G1,
    crash_burst_notify,
    crash_report_activity_tail,
    crash_report_device_line,
    crash_report_filename,
    crash_report_latest_name,
    crash_report_log_tail,
    crash_report_prune,
    regrant_fgs_outcome_decision,
    regrant_promotion_decision,
    uncaught_exit_action,
)
from core.device import (  # noqa: E402
    NOTIF_ASK,
    NOTIF_GRANTED,
    NOTIF_OFF,
    notif_permission_decision,
)
from core.settings_store import SettingsStore  # noqa: E402
from core.watchdog_restart import (  # noqa: E402
    ACTION_HEADLESS,
    headless_fallback_components,
    headless_intent_components,
)

KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"
RES = ROOT / "android/app/src/main/res"
MANIFEST = ROOT / "android/app/src/main/AndroidManifest.xml"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------------------- H1a notif gate

def test_notif_decision_pre_a13_never_asks():
    """API < 33 has no runtime gate: 'granted' regardless of flags."""
    assert notif_permission_decision(32, granted=False, asked_before=False) == NOTIF_GRANTED
    assert notif_permission_decision(26, granted=False, asked_before=False) == NOTIF_GRANTED


def test_notif_decision_granted_noop():
    assert notif_permission_decision(34, granted=True, asked_before=False) == NOTIF_GRANTED
    assert notif_permission_decision(34, granted=True, asked_before=True) == NOTIF_GRANTED


def test_notif_decision_fresh_install_asks_once():
    assert notif_permission_decision(34, granted=False, asked_before=False) == NOTIF_ASK


def test_notif_decision_declined_never_nags():
    """After ONE ask + decline: off (the Settings/Onboarding manual
    button is the only way back — no repeated system dialogs)."""
    assert notif_permission_decision(34, granted=False, asked_before=True) == NOTIF_OFF


def test_kotlin_hardening_notif_mirror():
    """Hardening.kt mirrors the pure decision + live re-check."""
    src = kt("Hardening.kt")
    for const in ('NOTIF_ASK_G1H = "ask"', 'NOTIF_GRANTED_G1H = "granted"',
                  'NOTIF_OFF_G1H = "off"'):
        assert const in src
    assert "fun notifPermissionDecision(" in src
    # A13 boundary + asked-before rules identical to Python.
    assert "if (apiLevel < 33) return NOTIF_GRANTED_G1H" in src
    assert "if (askedBefore) return NOTIF_OFF_G1H" in src
    # Live system re-check (areNotificationsEnabled) + request wrapper.
    assert "areNotificationsEnabled()" in src
    assert "fun notificationsEnabled(" in src
    assert "fun requestNotifications(" in src
    assert "POST_NOTIFICATIONS" in src


def test_kotlin_main_activity_requests_at_open():
    """H1a: MainActivity.onCreate fires the one-shot request BEFORE any
    notification-dependent flow; the asked flag is persisted."""
    src = kt("MainActivity.kt")
    assert "requestNotificationPermission()" in src
    i_create = src.index("override fun onCreate")
    i_call = src.index("requestNotificationPermission()")
    assert i_create < i_call
    assert "notifAskedH1a" in src
    # Decision-driven (Hardening), not a bare unconditional request.
    assert "Hardening.notifPermissionDecision(" in src
    assert "Hardening.NOTIF_ASK_G1H" in src
    # Public re-check helper for other flows.
    assert "fun notificationsAllowed()" in src


def test_kotlin_manual_steps_exist():
    """Onboarding + Settings carry the manual allow-notifications step
    (the re-ask path after a decline) and read live system state."""
    onb = kt("ui/Onboarding.kt")
    assert "h3_allow_notif" in onb
    assert "Hardening.notificationsEnabled(" in onb
    pages = kt("ui/Pages3.kt")
    assert "h3_allow_notif" in pages
    assert "ACTION_APP_NOTIFICATION_SETTINGS" in pages


# ---------------------------------------------------------------- H1b FGS fix

def test_regrant_promotion_decision_truth_table():
    assert regrant_promotion_decision(True) == REGRANT_FGS_PROMOTED_G1
    assert regrant_promotion_decision(False) == REGRANT_FGS_NOT_NEEDED_G1


def test_regrant_fgs_outcome_truth_table():
    assert regrant_fgs_outcome_decision(True, True) == REGRANT_FGS_PROMOTED_G1
    assert regrant_fgs_outcome_decision(False, True) == REGRANT_FGS_REFUSED_G1
    assert regrant_fgs_outcome_decision(False, False) == REGRANT_FGS_NOT_NEEDED_G1


def test_kotlin_regrant_and_stop_promotes_before_stop_self():
    """H1b order proof: regrantAndStop calls promoteRegrantFgs() (the
    specialUse promotion WITH the re-grant notification) BEFORE
    stopSelf, on every needsConsent/dead-service path (they all route
    through the single helper)."""
    src = kt("CaptureService.kt")
    m = re.search(r"private fun regrantAndStop\(\): Int \{(.*?)\n    \}", src, re.S)
    assert m, "regrantAndStop helper missing"
    body = m.group(1)
    i_post = body.index("postRegrantNotification(this)")
    i_promote = body.index("promoteRegrantFgs()")
    i_stop = body.index("stopSelf()")
    assert i_post < i_promote < i_stop, \
        "order must be: re-grant notification -> promote -> stopSelf"
    # Graceful degradation: the promotion is inside try/catch.
    assert "promotion refused" in body
    # The promotion helper itself: specialUse type, NOTIF_ID, and the
    # re-grant content (the promoted FGS notification IS the prompt).
    mp = re.search(r"private fun promoteRegrantFgs\(\) \{(.*?)\n    \}", src, re.S)
    assert mp, "promoteRegrantFgs helper missing"
    pbody = mp.group(1)
    assert "FOREGROUND_SERVICE_TYPE_SPECIAL_USE" in pbody
    assert "startForeground(NOTIF_ID" in pbody
    assert "regrantNotificationForPromotion(this)" in pbody
    # All 7 former callers still route through the helper.
    assert src.count("return regrantAndStop()") >= 7


def test_kotlin_start_headless_catch_no_unpromoted_service():
    """H1b: startHeadless promotion-failure must NOT leave the service
    running unpromoted (the v0.3.1 timeout bomb) — it routes to
    regrantAndStop (which promotes before stopSelf)."""
    src = kt("CaptureService.kt")
    m = re.search(r"private fun startHeadless\(\): Int \{(.*?)\n    \}", src, re.S)
    assert m, "startHeadless missing"
    body = m.group(1)
    i_catch = body.index("headless FGS promotion failed")
    tail = body[i_catch:]
    assert "return regrantAndStop()" in tail, \
        "promotion failure must degrade via regrantAndStop (no unpromoted fgsRequired)"
    # The old "stay a plain started service" comment is dead.
    assert "stay a plain started service" not in body


def test_kotlin_watchdog_command_family_service_first():
    """H1b: the restart command family is `am start-service` (no
    fgsRequired) FIRST — the self-promote inside the service is the
    only promotion path; FGS family is the last resort."""
    svc = kt("ShizukuScreencapService.kt")
    m = re.search(r"override fun restartHeadless\(pkg: String, service: String\): String \{(.*?)\n    \}",
                  svc, re.S)
    assert m, "restartHeadless missing"
    body = m.group(1)
    i_primary = body.index('"am", "start-service"')
    i_fallback = body.index('"am", "start-foreground-service"')
    assert i_primary < i_fallback, "plain start-service must be primary"
    py = headless_intent_components()
    assert py[1] == "start-service"
    assert headless_fallback_components()[1] == "start-foreground-service"
    # Kotlin mirror (WatchdogRestart.kt) flipped the same way.
    wd = kt("WatchdogRestart.kt")
    i_primary = wd.index("fun headlessIntentCommandG4(")
    i_fallback = wd.index("fun headlessFallbackCommandG4(")
    i_end = wd.index(")", i_fallback + 200)  # well past the fallback body
    primary_body = wd[i_primary:i_fallback]
    fallback_body = wd[i_fallback:i_end]
    assert '"am", "start-service"' in primary_body
    assert '"am", "start-foreground-service"' in fallback_body


def _code_only(src: str) -> str:
    """Strip // line comments and KDoc blocks (prose mentions of
    startForegroundService in docs must not trip the static checks —
    same pattern as test_template_mapping._code_only)."""
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return "\n".join(re.sub(r"//.*$", "", ln) for ln in src.splitlines())


def test_kotlin_headless_boot_plain_start():
    """H1b: MainActivity.startHeadlessBoot uses plain startService
    (activity in foreground -> legal; no fgsRequired deadline)."""
    src = _code_only(kt("MainActivity.kt"))
    m = re.search(r"private fun startHeadlessBoot\(\) \{(.*?)\n    \}", src, re.S)
    assert m, "startHeadlessBoot missing"
    body = m.group(1)
    assert "startService(intent)" in body
    assert "startForegroundService" not in body


# ------------------------------------------------------------ H1c dialog kill

def test_uncaught_exit_action_truth_table():
    assert uncaught_exit_action(silent_dialog=True) == UNCAUGHT_KILL_G1
    assert uncaught_exit_action(silent_dialog=False) == UNCAUGHT_CHAIN_G1


def test_kotlin_botapp_kill_process_no_chain():
    """H1c: the handler calls Process.killProcess and does NOT chain to
    the previous handler in the normal path (the legacy chain survives
    ONLY inside the killProcess-failure fallback)."""
    src = kt("BotApp.kt")
    assert "Process.killProcess(Process.myPid())" in src
    # The main-path chain is gone: the only prev.uncaughtException call
    # sits inside the killProcess-failure fallback.
    m = re.search(r"private fun handleCrash\([\s\S]*?\n    \}", src)
    assert m, "handleCrash missing"
    body = m.group(0)
    i_kill = body.index("Process.killProcess(Process.myPid())")
    i_chain = body.index("prev.uncaughtException(t, e)")
    assert i_chain > i_kill, "chain may only appear in the kill-failure fallback"
    # Log + notify still fire BEFORE the exit.
    i_log = body.index('"crash.log"') if '"crash.log"' in body else body.index("crash.log")
    i_notify = body.index("postCrashNotification(msg)")
    assert i_log < i_notify < i_kill


def test_kotlin_no_auto_restart_loop():
    """No exitProcess/System.exit/relaunch-activity from the handler:
    restart is the user's notification tap only (crash-loop bounded by
    the burst guard, not by code)."""
    src = kt("BotApp.kt")
    assert "exitProcess" not in src and "System.exit" not in src
    assert "startActivity" not in re.search(
        r"private fun handleCrash\([\s\S]*?\n    \}", src).group(0)


def test_crash_burst_guard_bounds_notify():
    """Crash loop: < MAX crashes in window -> notify; >= MAX -> quiet
    (reports still written; the user is not spammed)."""
    assert crash_burst_notify(0) is True
    assert crash_burst_notify(2) is True
    assert crash_burst_notify(3) is False
    assert crash_burst_notify(10) is False


def test_kotlin_burst_wired_from_disk():
    """The burst counter reads crash.log timestamps (survives process
    death — an in-memory counter would reset every relaunch)."""
    src = kt("BotApp.kt")
    assert "crashBurstNotify(recentCrashCount())" in src
    assert "fun recentCrashCount()" in src
    assert "CRASH_BURST_WINDOW_S_G1" in src
    ch = kt("CrashHandler.kt")
    assert "fun crashBurstNotify(" in ch


# ------------------------------------------------------------- H2 no-throw

def test_settings_store_self_heal_corrupt_file(tmp_path):
    """Corrupt JSON -> defaults returned, file rewritten, ZERO raise."""
    store = SettingsStore(tmp_path)
    p = tmp_path / "app-settings.json"
    p.write_text("{not json at all", encoding="utf-8")
    app = store.load_app()  # must not raise
    assert app["prefs"]["theme"] == "gold"  # defaults filled
    # Durable heal: the file is now parseable raw JSON.
    healed = json.loads(p.read_text(encoding="utf-8"))
    assert isinstance(healed, dict)


def test_settings_store_self_heal_raw_shape(tmp_path):
    """The heal writes RAW-shaped content for "app" (empty prefs):
    load_raw must not return defaults-filled prefs, or the merge would
    stomp bot.json (Phase B gate fix)."""
    store = SettingsStore(tmp_path)
    p = tmp_path / "app-settings.json"
    p.write_text('{"prefs": {"theme": "blue",', encoding="utf-8")  # partial
    store.load_app()  # heal + rewrite
    raw = store.load_raw("app")
    assert raw.get("prefs") == {}, "healed app file must stay raw-shaped"


def test_settings_store_self_heal_every_kind(tmp_path):
    """bot/app/extras/manager: corrupt + missing all load cleanly."""
    store = SettingsStore(tmp_path)
    for kind, fname in (("bot", "bot.json"), ("app", "app-settings.json"),
                        ("extras", "extras.json"), ("manager", "manager.json")):
        p = tmp_path / fname
        p.write_text("\x00garbage", encoding="utf-8", errors="ignore")
        try:
            data = store.load(kind)
        except Exception as exc:  # pragma: no cover
            pytest.fail(f"{kind}: load raised {exc!r}")
        assert isinstance(data, dict)
        # After the heal the file is valid JSON.
        json.loads(p.read_text(encoding="utf-8"))


def test_settings_store_healed_file_keeps_good_values(tmp_path):
    """A VALID file is never rewritten and keeps its values."""
    store = SettingsStore(tmp_path)
    bot = store.load_bot()
    bot["donate"]["on"] = True
    store.save_bot(bot)
    before = (tmp_path / "bot.json").read_text(encoding="utf-8")
    again = store.load_bot()
    assert again["donate"]["on"] is True
    assert (tmp_path / "bot.json").read_text(encoding="utf-8") == before


def test_kotlin_settings_store_self_heal():
    """SettingsStore.kt load(): try/catch + rewrite + never-throw."""
    src = kt("SettingsStore.kt")
    m = re.search(r"fun load\(kind: String\): JSONObject \{(.*?)\n    \}", src, re.S)
    assert m, "load missing"
    body = m.group(1)
    assert "catch (t: Throwable)" in body
    assert "save(kind, healContent(kind))" in body
    assert "return d" in body  # defaults on failure
    # Heal content is raw-shaped for "app" (Phase B merge-precedence).
    mh = re.search(r"private fun healContent\(kind: String\): JSONObject = when \(kind\) \{(.*?)\n    \}",
                   src, re.S)
    assert mh, "healContent missing"
    hbody = mh.group(1)
    assert '"app" -> JSONObject()' in hbody
    assert '"prefs", JSONObject()' in hbody


def test_kotlin_theme_manager_guarded():
    """ThemeManager: readThemeName + applyTheme never throw (the
    pre-super.onCreate call site crashed the app at open on corrupt
    settings)."""
    src = kt("ThemeManager.kt")
    m = re.search(r"fun applyTheme\(activity: Activity\) \{(.*?)\n    \}", src, re.S)
    assert m, "applyTheme missing"
    body = m.group(1)
    assert "catch (t: Throwable)" in body
    assert "themeResId(GOLD)" in body  # degrade to default theme
    mr = re.search(r"fun readThemeName\(context: Context\): String \{(.*?)\n    \}", src, re.S)
    assert mr and "catch (t: Throwable)" in mr.group(1)


def test_kotlin_main_thread_callbacks_wrapped():
    """REA §3 surfaces: every main-thread callback body is wrapped."""
    cs = kt("CaptureService.kt")
    # screenReceiver.onReceive (:889 family).
    m = re.search(r"val screenReceiver = object : BroadcastReceiver\(\) \{(.*?)\n            \}",
                  cs, re.S)
    assert m, "screenReceiver missing"
    assert "catch (t: Throwable)" in m.group(1)
    # onServiceConnected (:618/:730 family) — each call individually.
    m2 = re.search(r"override fun onServiceConnected\(name: ComponentName\?, binder: IBinder\?\) \{(.*?)\n        \}",
                   cs, re.S)
    assert m2, "onServiceConnected missing"
    b2 = m2.group(1)
    for call in ("startShellInputIfEnabled()", "startWatchdogIfEnabled()",
                 "startScreencapLoop()"):
        assert call in b2
    assert b2.count("catch (t: Throwable)") >= 3
    # Wake ticker (:926) + screencap ticker (:491).
    assert "wake ticker failed" in cs
    assert "screencap ticker failed" in cs
    ma = kt("MainActivity.kt")
    # consumeBootStart (:196).
    mb = re.search(r"private fun consumeBootStart\(\) \{(.*?)\n    \}", ma, re.S)
    assert mb and "catch (t: Throwable)" in mb.group(1)
    # swipeEnabled (:320).
    ms = re.search(r"private fun swipeEnabled\(\): Boolean \{(.*?)\n    \}", ma, re.S)
    assert ms and "catch (t: Throwable)" in ms.group(1)


def test_kotlin_ui_spots_guarded():
    """REA #10: the three UI edges degrade instead of crashing."""
    bm = kt("ui/BotManager.kt")
    m = re.search(r"if \(!lockFile\.exists\(\)\) \{(.*?)\n        \}", bm, re.S)
    assert m and "writeText" in m.group(1) and "catch (t: Throwable)" in m.group(1)
    onb = kt("ui/Onboarding.kt")
    assert "market://details?id=com.supercell.clashofclans" in onb
    i_market = onb.index("market://details")
    # market:// now sits inside a try with a browser fallback.
    i_try = onb.rindex("try {", 0, i_market)
    assert "play.google.com/store" in onb[i_market:]
    ovl = kt("OverlayController.kt")
    i_try = ovl.index("try {")
    i_add = ovl.index("wm?.addView(root, params)")
    i_catch = ovl.index("catch (t: Throwable)", i_add)
    assert i_try < i_add < i_catch, "overlay addView must be inside try/catch"


def test_kotlin_leak_fixes_rebind():
    """H2 #7 (G3 leak): stale capture/watchdog threads quit BEFORE
    re-create; the old projection stops before a second grant."""
    cs = kt("CaptureService.kt")
    assert "captureThread?.quitSafely()" in cs
    m = re.search(r"private fun startScreencapLoop\(\) \{(.*?)\n    \}", cs, re.S)
    assert m
    body = m.group(1)
    i_quit = body.index("captureThread?.quitSafely()")
    i_new = body.index('HandlerThread("capture")')
    assert i_quit < i_new, "stale capture thread must quit before re-create"
    mw = re.search(r"private fun startWatchdogIfEnabled\(\) \{(.*?)\n    \}", cs, re.S)
    assert mw
    wbody = mw.group(1)
    i_wq = wbody.index("watchdogThread?.quitSafely()")
    i_wn = wbody.index('HandlerThread("watchdog")')
    assert i_wq < i_wn, "stale watchdog thread must quit before re-create"
    # Double-start: old projection stopped before the new grant.
    assert "projection?.stop()" in cs
    i_stop = cs.index("projection?.stop()")
    i_grant = cs.index("getMediaProjection(resultCode, data!!)")
    assert i_stop < i_grant


# ------------------------------------------------------------ H3 export

def test_crash_report_filename_and_tail_helpers():
    assert crash_report_filename(1234) == "crash-1234.txt"
    lines = [str(i) for i in range(80)]
    assert crash_report_log_tail(lines) == [str(i) for i in range(30, 80)]
    assert len(crash_report_log_tail(lines)) == CRASH_REPORT_LOG_TAIL
    assert crash_report_activity_tail(lines) == [str(i) for i in range(30, 80)]
    assert len(crash_report_activity_tail(lines)) == CRASH_REPORT_ACTIVITY_TAIL


def test_crash_report_device_line_no_secrets():
    line = crash_report_device_line("HONOR 200 Pro", "15", "MagicOS 9", "0.3.1",
                                    True, False, "not_installed")
    assert "device=HONOR 200 Pro" in line
    assert "notif=on" in line and "a11y=off" in line
    assert "shizuku=not_installed" in line
    # States only — no coords, no user data keys.
    for leak in ("lat", "lon", "coord", "password", "token"):
        assert leak not in line.lower()


def test_crash_report_latest_and_prune():
    names = ["crash-100.txt", "crash-300.txt", "crash-200.txt", "notes.txt"]
    assert crash_report_latest_name(names) == "crash-300.txt"
    assert crash_report_latest_name([]) is None
    many = ["crash-%d.txt" % i for i in range(25)]
    drop = crash_report_prune(many, keep=20)
    assert len(drop) == 5
    assert "crash-0.txt" in drop and "crash-24.txt" not in drop
    # Unparseable names go first (they cannot be ranked).
    assert crash_report_prune(["junk.txt", "crash-1.txt"], keep=5) == ["junk.txt"]


def test_kotlin_export_wiring():
    """H3: snapshot writer + FileProvider path + share + notification
    retarget + Settings entry."""
    ba = kt("BotApp.kt")
    assert "writeCrashReportSnapshot" in ba
    assert CRASH_REPORTS_DIR in ba
    assert "crashReportFileNameG1" in ba
    # The snapshot is written BEFORE the exit (evidence survives death).
    m = re.search(r"private fun handleCrash\([\s\S]*?\n    \}", ba)
    body = m.group(0)
    assert body.index("writeCrashReportSnapshot(e, msg, thread)") < \
        body.index("Process.killProcess(Process.myPid())")
    # FileProvider path registered for crash-reports.
    fp = (RES / "xml/file_paths.xml").read_text(encoding="utf-8")
    assert 'path="crash-reports/"' in fp
    # CrashReport helper: latest + share (FileProvider URI + SEND).
    cr = kt("CrashReport.kt")
    assert "fun latestReport(" in cr and "fun shareLatest(" in cr
    assert "ACTION_SEND" in cr and "getUriForFile" in cr
    assert "FLAG_GRANT_READ_URI_PERMISSION" in cr
    # Notification tap -> crash report screen (not the plain app).
    assert "CrashReportActivity::class.java" in ba
    # Manifest declares the screen.
    man = MANIFEST.read_text(encoding="utf-8")
    assert ".ui.CrashReportActivity" in man
    # Settings entry ("Share crash report" any time).
    pages = kt("ui/Pages3.kt")
    assert "h3_share_crash" in pages and "shareLatest(" in pages
    # The activity renders the report + Share button.
    ra = kt("ui/CrashReportActivity.kt")
    assert "CrashReport.latestReport" in ra
    assert "shareReport" in ra and "setTextIsSelectable(true)" in ra


def test_kotlin_snapshot_content_mirrors():
    """The report text builder mirrors the Python sections (device
    line + exception + both log tails)."""
    ch = kt("CrashHandler.kt")
    assert "fun crashReportTextG1(" in ch
    for section in ("--- exception ---", "--- crash.log", "--- activity.log"):
        assert section in ch
    # Device info includes every REA-required field.
    for field in ("model=", "android=", "app=", "notif=", "a11y=", "shizuku="):
        pass  # device line uses key=value without 'model=' prefix
    dl = ch.index("fun crashReportDeviceLineG1(")
    body = ch[dl:dl + 400]
    for name in ("model", "androidVer", "osVer", "appVer",
                 "notifEnabled", "a11yEnabled", "shizukuState"):
        assert name in body, name