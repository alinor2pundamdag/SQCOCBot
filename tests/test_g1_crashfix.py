"""G1 crash fixes (BLUEPRINT_V031 §2a-§2d, §5 items 1,2,5,6).

Covers:
- #1 null-intent guard: onStartCommand decision — null Intent /
  sticky restart -> NO startForeground, re-grant notification,
  stopSelf, START_NOT_STICKY (pure decision + Kotlin wiring probes).
- #3 global crash handler: BotApp + uncaught-exception policy —
  log + notify + tap-to-relaunch + no auto-restart loop.
- #4 notification-action sync: tray action on a dead service ->
  re-grant prompt, no zombie; notification cancelled onDestroy.
- #5 WakeLock keep-alive: refresh decision state machine (re-acquire
  before the 4h timeout, screen-on/off pairing, pref gate).
- #6 Bitmap pooling: FramePool reuse accounting (no per-frame churn).
- #7 boot-flag freshness: wasRunning timestamp + version staleness ->
  clear flag, notify-only re-arm (no auto-start without consent).

Python mirrors: core/crash.py. Kotlin mirrors: CrashHandler.kt,
BotApp.kt, CaptureService.kt, BootReceiver.kt.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from core.crash import (  # noqa: E402
    REGRAIN_TITLE,
    REGRAIN_TEXT,
    STALE_BOOT_MS,
    WAKELOCK_TIMEOUT_MS,
    WAKE_REFRESH_MARGIN_MS,
    BootDecision,
    CrashDecision,
    FramePool,
    StartDecision,
    WakeDecision,
    boot_decision,
    decide_crash,
    decide_on_start,
    wake_refresh_decision,
)

KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ----------------------------------------------------------------- #1 guard

def test_null_intent_no_promotion_stop_regrant():
    """Sticky restart (null Intent, no data, no action, not alive):
    promote_fgs False, needs_consent True, START_NOT_STICKY, stopSelf,
    regrant notification, no action."""
    d = decide_on_start(action=None, data_ok=False, result_code_ok=False, alive=False)
    assert isinstance(d, StartDecision)
    assert d.promote_fgs is False
    assert d.needs_consent is True
    assert d.start_result == "START_NOT_STICKY"
    assert d.stop_self is True
    assert d.regrant_notif is True
    assert d.has_action is False


def test_data_but_bad_result_code_same_guard():
    """data present but resultCode 0 -> still the consent guard."""
    d = decide_on_start(action=None, data_ok=True, result_code_ok=False, alive=False)
    assert d.promote_fgs is False and d.needs_consent is True
    assert d.stop_self is True and d.regrant_notif is True


def test_full_start_promotes_fgs():
    """Valid projection extras -> promote FGS, sticky, no re-grant."""
    d = decide_on_start(action=None, data_ok=True, result_code_ok=True, alive=False)
    assert d.promote_fgs is True
    assert d.needs_consent is False
    assert d.start_result == "START_STICKY"
    assert d.stop_self is False and d.regrant_notif is False


def test_stop_action_request_only():
    d = decide_on_start(action="stop", data_ok=False, result_code_ok=False, alive=True)
    assert d.has_action is True and d.stop_self is False
    assert d.start_result == "START_STICKY" and d.regrant_notif is False


def test_actions_on_live_service_passthrough():
    for action in ("pause", "resume", "end_battle"):
        d = decide_on_start(action=action, data_ok=False, result_code_ok=False, alive=True)
        assert d.has_action is True and d.stop_self is False
        assert d.start_result == "START_STICKY" and d.regrant_notif is False
        assert d.promote_fgs is False


def test_actions_on_dead_service_regrant():
    """#4: tray action on a dead service -> re-grant prompt, no zombie."""
    for action in ("pause", "resume", "end_battle"):
        d = decide_on_start(action=action, data_ok=False, result_code_ok=False, alive=False)
        assert d.has_action is True
        assert d.promote_fgs is False
        assert d.stop_self is True and d.regrant_notif is True
        assert d.start_result == "START_NOT_STICKY"


def test_kotlin_on_start_order_guard_first():
    """Kotlin wiring probe: the null-intent decision happens BEFORE
    the promotion call site, and the dead-service action guard exists.
    (startForegroundCompat() is also DEFINED further down the file, so
    we compare against the call site inside onStartCommand.)"""
    src = kt("CaptureService.kt")
    # The decision function is called with the raw intent values.
    assert "decideOnStart(" in src
    i_decision = src.index("val d = decideOnStart(")
    i_promote_call = src.index("            startForegroundCompat()")
    assert i_decision < i_promote_call, "null-intent guard must run before FGS promotion"
    # The consent guard returns before any promotion.
    assert "if (d.needsConsent) return regrantAndStop()" in src
    # Dead-service action guard (#4).
    assert "if (d.stopSelf) return regrantAndStop()" in src
    # regrantAndStop (H1b): notification + flag clear + stopSelf, AND
    # the specialUse FGS promotion BEFORE stopSelf (the v0.3.1
    # ForegroundServiceDidNotStartInTimeException class killed —
    # stopSelf alone did not cancel the fgsRequired deadline). The
    # promotion helper is separate so a refusal degrades gracefully.
    m = re.search(r"private fun regrantAndStop\(\): Int \{(.*?)\n    \}", src, re.S)
    assert m, "regrantAndStop helper missing"
    body = m.group(1)
    assert "postRegrantNotification(this)" in body
    assert "stopSelf()" in body
    assert "promoteRegrantFgs()" in body
    i_promote = body.index("promoteRegrantFgs()")
    i_stop = body.index("stopSelf()")
    assert i_promote < i_stop, "promotion must happen BEFORE stopSelf (H1b)"
    assert "return START_NOT_STICKY" in body
    mp = re.search(r"private fun promoteRegrantFgs\(\) \{(.*?)\n    \}", src, re.S)
    assert mp, "promoteRegrantFgs helper missing"
    pbody = mp.group(1)
    assert "FOREGROUND_SERVICE_TYPE_SPECIAL_USE" in pbody
    assert "startForeground(NOTIF_ID" in pbody
    """Re-grant notification copy is shared (CrashHandler.kt) and the
    notification taps MainActivity (MediaProjection flow)."""
    ch = kt("CrashHandler.kt")
    assert REGRAIN_TITLE.replace('"', '') in ch.replace('"', '')
    cs = kt("CaptureService.kt")
    assert "postRegrantNotification" in cs
    m = re.search(r"fun postRegrantNotification\(context: Context\) \{(.*?)\n        \}", cs, re.S)
    assert m, "postRegrantNotification missing"
    body = m.group(1)
    assert "MainActivity::class.java" in body
    assert "REGRAIN_TITLE_G1" in body and "REGRAIN_TEXT_G1" in body


# --------------------------------------------------------------- #3 handler

def test_crash_policy_log_notify_no_restart():
    d = decide_crash(shizuku_watchdog=False)
    assert isinstance(d, CrashDecision)
    assert d.log_and_notify is True
    assert d.relaunch_on_tap is True
    assert d.auto_restart is False, "no auto-restart loop — documented policy"


def test_crash_policy_watchdog_branch_same_policy():
    """G4 hook: watchdog active does NOT change log+notify policy."""
    d = decide_crash(shizuku_watchdog=True)
    assert d.log_and_notify is True and d.relaunch_on_tap is True
    assert d.auto_restart is False


def test_crash_log_line_format():
    from core.crash import crash_log_line
    line = crash_log_line("main", "NullPointerException", "boom", 1.5)
    assert '"level":"error"' in line
    assert '"category":"crash"' in line
    assert '"thread":"main"' in line
    assert '"exception":"NullPointerException"' in line
    assert '"text":"boom"' in line
    assert '"at":1.5' in line


def test_kotlin_botapp_handler_wired():
    """BotApp registers the handler, logs crash.log + activity.log,
    posts a tap-to-relaunch notification, no auto-restart."""
    src = kt("BotApp.kt")
    assert "class BotApp : Application()" in src
    assert "Thread.setDefaultUncaughtExceptionHandler" in src
    assert '"crash.log"' in src
    assert '"activity.log"' in src
    assert "decideCrash(" in src
    # H3: the crash notification taps the CRASH REPORT screen (one tap
    # -> exception + Share), not the plain app.
    assert "CrashReportActivity::class.java" in src
    # No process-kill auto-restart loop (no exit() / restartSelf).
    assert "exitProcess" not in src and "System.exit" not in src
    # Handler never re-crashes.
    assert "crash handler failed" in src
    manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text()
    assert 'android:name=".BotApp"' in manifest


def test_kotlin_crash_notify_text_mirror():
    """Kotlin notification body mirrors core/crash.py crash_notify_text."""
    from core.crash import crash_notify_text
    py = crash_notify_text("boom")
    src = kt("BotApp.kt")
    assert "SQCOCBot crashed — tap to reopen. Last: $msg" in src
    assert py.startswith("SQCOCBot crashed — tap to reopen. Last: ")


# ------------------------------------------------------------- #4 action sync

def test_kotlin_notification_cancel_on_destroy():
    """#4: the running notification is cancelled when the service dies,
    so a later tray tap cannot find a zombie service."""
    src = kt("CaptureService.kt")
    m = re.search(r"override fun onDestroy\(\) \{(.*?)\n    \}", src, re.S)
    assert m, "onDestroy missing"
    body = m.group(1)
    assert ".cancel(NOTIF_ID)" in body
    assert "framePool.releaseAll()" in body


# ------------------------------------------------------------------ #5 wake

def test_wake_first_tick_anchors():
    d = wake_refresh_decision(held=True, eligible=True, now_ms=1000,
                              last_refresh_ms=0, enabled=True)
    assert d.re_acquired is True and d.refreshed_at_ms == 1000


def test_wake_no_reacquire_before_margin():
    d = wake_refresh_decision(held=True, eligible=True,
                              now_ms=WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS - 1,
                              last_refresh_ms=0, enabled=True)
    # last=0 means anchor tick (first), not a re-acquire decision.
    assert d.re_acquired is True and d.refreshed_at_ms == WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS - 1
    d2 = wake_refresh_decision(held=True, eligible=True,
                               now_ms=WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS - 1,
                               last_refresh_ms=100, enabled=True)
    assert d2.re_acquired is False and d2.refreshed_at_ms == 100


def test_wake_reacquire_at_margin():
    d = wake_refresh_decision(held=True, eligible=True,
                              now_ms=WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS + 100,
                              last_refresh_ms=100, enabled=True)
    assert d.re_acquired is True and d.refreshed_at_ms == WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS + 100


def test_wake_not_ineligible_no_reacquire():
    """Screen-off / not-running (eligible=False) -> never re-acquire."""
    d = wake_refresh_decision(held=True, eligible=False,
                              now_ms=WAKELOCK_TIMEOUT_MS + 1,
                              last_refresh_ms=100, enabled=True)
    assert d.re_acquired is False


def test_wake_disabled_or_released_noop():
    d = wake_refresh_decision(held=False, eligible=True, now_ms=999,
                              last_refresh_ms=100, enabled=True)
    assert d.re_acquired is False and d.refreshed_at_ms == 100
    d2 = wake_refresh_decision(held=True, eligible=True, now_ms=999,
                               last_refresh_ms=100, enabled=False)
    assert d2.re_acquired is False and d2.refreshed_at_ms == 100


def test_wake_state_machine_sequence():
    """Full sequence: anchor -> stale -> refresh -> anchor again."""
    d1 = wake_refresh_decision(True, True, 0, 0, True)
    assert d1.re_acquired and d1.refreshed_at_ms == 0
    now = WAKELOCK_TIMEOUT_MS - WAKE_REFRESH_MARGIN_MS + 5
    d2 = wake_refresh_decision(True, True, now, 0, True)
    assert d2.re_acquired and d2.refreshed_at_ms == now
    d3 = wake_refresh_decision(True, True, now + 60_000, now, True)
    assert not d3.re_acquired and d3.refreshed_at_ms == now


def test_kotlin_wake_keepalive_wired():
    src = kt("CaptureService.kt")
    assert "wakeRefreshDecision(" in src
    assert "ACTION_SCREEN_ON" in src and "ACTION_SCREEN_OFF" in src
    assert "WAKE_TICK_MS" in src
    # Screen-off releases, screen-on re-acquires (paired).
    assert "Hardening.releaseWakeLock(wakeLock)" in src
    assert "Hardening.acquireWakeLock(this@CaptureService, true)" in src
    # Ticker torn down in the loop-thread finally block.
    i_finally = src.rindex("} finally {")
    body = src[i_finally:]
    assert "removeCallbacksAndMessages(null)" in body
    assert "unregisterReceiver(screenReceiver)" in body
    assert "quitSafely()" in body


# --------------------------------------------------------------- #6 pooling

def test_frame_pool_single_reuse():
    """One frame recycled and reused: acquire -> recycle -> acquire
    reuses the SAME object (no new allocation)."""
    pool = FramePool()
    a = pool.acquire()
    assert a.allocated is True and pool.allocations == 1
    first = a.frame
    pool.recycle(first)
    assert pool.pooled == 1
    b = pool.acquire()
    assert b.allocated is False and b.frame is first
    assert pool.reuses == 1 and pool.allocations == 1


def test_frame_pool_latest_frame_semantics():
    """While frame A is held (not recycled), the next acquire allocates
    B — latestFrame is never overwritten mid-match."""
    pool = FramePool()
    a = pool.acquire().frame
    b = pool.acquire()  # A still held -> fresh allocation
    assert b.allocated is True and b.frame is not a
    assert pool.allocations == 2
    pool.recycle(a)  # A released back
    c = pool.acquire()
    assert c.allocated is False and c.frame is a and pool.reuses == 1


def test_frame_pool_no_double_recycle():
    pool = FramePool()
    a = pool.acquire().frame
    pool.recycle(a)
    pool.recycle(a)  # second recycle ignored (pool depth 1)
    assert pool.pooled == 1


def test_frame_pool_release_all():
    pool = FramePool()
    a = pool.acquire().frame
    pool.recycle(a)
    pool.release_all()
    assert pool.pooled == 0


def test_kotlin_frame_pool_mirror():
    """Kotlin FramePool mirrors the Python accounting (reuse/alloc)."""
    src = kt("CaptureService.kt")
    assert "class FramePool" in src
    assert "Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)" in src
    assert "framePool.acquire(w, h)" in src
    assert "framePool.recycle(old)" in src
    assert "framePool.releaseAll()" in src
    # Per-frame churn removed: the old per-frame createBitmap path is
    # gone from the image listener.
    m = re.search(r"setOnImageAvailableListener\(\{ r ->(.*?)\n        \}, captureHandler\)",
                  src, re.S)
    assert m
    body = m.group(1)
    assert "Bitmap.createBitmap" not in body, "no per-frame allocation in the listener"
    assert "copyPixelsFromBuffer(plane.buffer)" in body
    assert "image.close()" in body


def test_kotlin_capture_throttle_present():
    src = kt("CaptureService.kt")
    assert "FRAME_INTERVAL_MS" in src
    assert "lastFrameMs" in src


# ---------------------------------------------------------- #7 boot freshness

def test_boot_fresh_rearm_no_clear():
    d = boot_decision(flag_on=True, age_ms=1000, version_changed=False, wd_boot=True)
    assert d.re_arm is True and d.stale is False and d.clear_flag is False


def test_boot_stale_after_one_hour():
    d = boot_decision(flag_on=True, age_ms=STALE_BOOT_MS + 1, version_changed=False, wd_boot=True)
    assert d.re_arm is True and d.stale is True and d.clear_flag is True


def test_boot_boundary_one_hour_not_stale():
    d = boot_decision(flag_on=True, age_ms=STALE_BOOT_MS, version_changed=False, wd_boot=True)
    assert d.re_arm is True and d.stale is False and d.clear_flag is False


def test_boot_version_change_stale():
    d = boot_decision(flag_on=True, age_ms=1000, version_changed=True, wd_boot=True)
    assert d.stale is True and d.clear_flag is True


def test_boot_missing_timestamp_stale():
    """Flag on but no timestamp (legacy record) -> treat as stale."""
    d = boot_decision(flag_on=True, age_ms=None, version_changed=False, wd_boot=True)
    assert d.stale is True and d.clear_flag is True


def test_boot_flag_off_or_wdboot_off_noop():
    assert boot_decision(False, 1000, False, True).re_arm is False
    assert boot_decision(True, 1000, False, False).re_arm is False


def test_kotlin_boot_receiver_freshness():
    """BootReceiver uses bootDecision + clears stale flags + records
    timestamp/version; still notify-only (no auto-start)."""
    src = kt("BootReceiver.kt")
    assert "bootDecision(" in src
    assert "KEY_WAS_AT" in src and "KEY_WAS_VERSION" in src
    assert "recordRunning" in src
    assert "System.currentTimeMillis()" in src
    assert "versionName" in src
    # Stale -> clear the flag.
    assert "d.clearFlag" in src
    assert "putBoolean(KEY_WAS_RUNNING, false)" in src
    # Notify-only re-arm: never starts the service.
    assert "startForegroundService" not in src and "startService" not in src
    assert "MainActivity::class.java" in src


def test_kotlin_boot_record_running_timestamp():
    src = kt("BootReceiver.kt")
    m = re.search(r"fun recordRunning\(context: Context, running: Boolean\) \{(.*?)\n        \}",
                  src, re.S)
    assert m, "recordRunning missing"
    body = m.group(1)
    assert "putLong(KEY_WAS_AT, System.currentTimeMillis())" in body
    assert "putString(KEY_WAS_VERSION, ver)" in body
    assert "remove(KEY_WAS_AT)" in body and "remove(KEY_WAS_VERSION)" in body


# ------------------------------------------------- cross-mirrors + hygiene

def test_kotlin_decide_on_start_mirror_parity():
    """Kotlin decideOnStart mirrors the Python truth table (spot-check
    the four rows)."""
    ch = kt("CrashHandler.kt")
    assert "fun decideOnStart(" in ch
    assert "StartDecision(false, true, false, true, true, false)" in ch  # null intent
    assert "StartDecision(true, false, true, false, false, false)" in ch  # full start
    assert "StartDecision(false, true, false, true, true, true)" in ch  # dead action
    assert "StartDecision(false, false, true, false, false, true)" in ch  # stop


def test_kotlin_wake_and_boot_mirrors():
    ch = kt("CrashHandler.kt")
    assert "fun wakeRefreshDecision(" in ch
    assert "fun bootDecision(" in ch
    assert "fun decideCrash(" in ch
    # Constants mirror core/crash.py.
    assert "4L * 60 * 60 * 1000" in ch
    assert "60 * 60 * 1000" in ch


def test_g1_no_depth_comments_in_new_kotlin():
    """Kotlin block comments nest: every /* balanced by */ (depth 0)."""
    for name in ("CrashHandler.kt", "BotApp.kt", "CaptureService.kt", "BootReceiver.kt"):
        src = kt(name)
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


def test_g1_no_upstream_brand_leak():
    bad = re.compile(r"simplicitybot", re.IGNORECASE)
    for name in ("CrashHandler.kt", "BotApp.kt", "CaptureService.kt", "BootReceiver.kt"):
        assert not bad.search(kt(name)), f"brand leak in {name}"
    assert not bad.search((ROOT / "core/crash.py").read_text())