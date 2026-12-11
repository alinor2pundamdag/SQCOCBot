"""G3 Shizuku S0 decisions (BLUEPRINT_V031 §3).

Pure logic mirrored 1:1 in Kotlin (ShizukuBridge.kt). The app is
100% functional WITHOUT Shizuku (progressive enhancement): every
probe is exception-free by construction — the Kotlin bridge wraps the
rikka.shizuku calls in try/catch and feeds this pure function, so a
dead/absent Shizuku yields a non-ready status, never a crash.

S1 screencap capture-source decisions live in core/screencap.py.
"""
from __future__ import annotations

from dataclasses import dataclass

# Shizuku status kinds (UI copy arrives in G5; the constants are the
# contract between the Kotlin bridge and the tests).
ST_DISABLED = "disabled"             # prefs.shizukuEnabled master gate OFF
ST_NOT_INSTALLED = "not_installed"   # Shizuku app package absent
ST_NOT_STARTED = "not_started"       # binder dead/too old — user taps Start
ST_PERMISSION = "permission_denied"  # binder alive, permission not granted
ST_READY = "ready"                   # everything above passed

SHIZUKU_MIN_VERSION = 11  # pre-v11 unsupported (Shizuku-API README)


@dataclass
class ShizukuProbe:
    """Raw probe results fed into [shizuku_status].

    installed:      the Shizuku app package is present (PackageManager
                    probe; moe.shizuku.manager is declared in the
                    manifest <queries> so API 30+ does not hide it).
    binder_alive:   Shizuku.pingBinder() — daemon running AND binder ok.
    version_ok:     service version >= 11 (isPreV11() == False).
    permission:     checkSelfPermission() == PERMISSION_GRANTED.
    enabled:        prefs.shizukuEnabled master gate (default OFF).
    """
    installed: bool
    binder_alive: bool
    version_ok: bool
    permission: bool
    enabled: bool


def shizuku_status(probe: ShizukuProbe) -> str:
    """Pure S0 status decision (never raises — the Kotlin probe fills
    defaults when a rikka.shizuku call throws).

    Order matters: master gate first (disabled hides everything), then
    installed (honest "not installed" vs "not started"), then binder
    and version (same user action: open Shizuku, tap Start / update),
    then permission last.
    """
    if not probe.enabled:
        return ST_DISABLED
    if not probe.installed:
        return ST_NOT_INSTALLED
    if not probe.binder_alive or not probe.version_ok:
        return ST_NOT_STARTED
    if not probe.permission:
        return ST_PERMISSION
    return ST_READY


def shizuku_is_ready(probe: ShizukuProbe) -> bool:
    return shizuku_status(probe) == ST_READY


def binder_received_decision(had_binder: bool) -> str:
    """Binder lifecycle decision (S0 listeners).

    OnBinderReceived fires on connect (and immediately with the sticky
    variant when the binder is already alive — process-restart safe).
    OnBinderDead fires when the Shizuku daemon restarts or our binding
    drops. The bridge re-probes after either event; this pure function
    decides whether the transition is meaningful (no redundant status
    churn while the state is unchanged).
    """
    return "reprobe" if had_binder else "first_bind"


def shizuku_status_tone(status: str) -> str:
    """G5 Settings-card badge tone for a status kind (Kotlin mirror:
    shizukuStatusToneG5). Tones match the design-system badge drawables
    (UiCommon.badge): ready=ok, off=info, missing=bad, needs-action=warn.
    Unknown kinds degrade to info (never crash the card)."""
    return {
        ST_READY: "ok",
        ST_DISABLED: "info",
        ST_NOT_INSTALLED: "bad",
        ST_NOT_STARTED: "warn",
        ST_PERMISSION: "warn",
    }.get(status, "info")