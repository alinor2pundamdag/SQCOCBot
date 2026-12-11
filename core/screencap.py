"""G3 Shizuku S1 screencap decisions (BLUEPRINT_V031 §3).

Pure logic mirrored 1:1 in Kotlin (ShellScreencap.kt + CaptureService
wiring). Screencap capture-source decisions: command/format choice,
decode validation (raw RGBA size vs PNG magic), the captureMethod pref
chain (auto/screencap/projection with graceful fallback), the mid-run
failure fallback, the screen-off guard (screencap grabs the Keyguard
when the screen is off) and the latency tracker (budget 200-400 ms/
frame per REA §B.2 — fine for the 0.5-1 s scan loop, not 60 fps).

S0 status machine lives in core/shizuku.py.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable, List, Optional

# ------------------------------------------------- S1 capture methods

CAP_AUTO = "auto"
CAP_SCREENCAP = "screencap"
CAP_PROJECTION = "projection"

# Latency budget per frame (REA §B.2: screencap round-trip ~0.2-0.4 s).
LATENCY_BUDGET_MIN_MS = 200
LATENCY_BUDGET_MAX_MS = 400

# Mid-run screencap failure threshold before the fallback chain kicks.
SCREENCAP_FAIL_THRESHOLD = 3

# Poll interval for the screencap loop (budget-aligned; the scan loop
# polls 0.5-1 s so 300 ms is comfortable).
SCREENCAP_INTERVAL_MS = 300

# Raw screencap: RGBA_8888 = 4 bytes/px.
RAW_BYTES_PER_PX = 4


@dataclass
class CaptureDecision:
    use_screencap: bool
    use_projection: bool
    pause: bool        # no usable source -> pause + prompt
    reason: str        # statusText copy key ("" = keep)


def capture_method_pref(raw: Optional[str]) -> str:
    """Honest pref parse: anything unknown/empty -> auto (never crash
    on a hand-edited settings file)."""
    if raw in (CAP_AUTO, CAP_SCREENCAP, CAP_PROJECTION):
        return raw
    return CAP_AUTO


def capture_decision(pref: Optional[str], shizuku_ready: bool,
                     projection_ok: bool) -> CaptureDecision:
    """Resolve prefs.captureMethod into the capture sources to use.

    Chain (G3 task spec): screencap when Shizuku is ready ->
    MediaProjection when a grant exists -> none (pause + prompt).
    An explicit pref sets the PRIORITY order; the other source still
    works as fallback so the bot never pauses while a source exists.
    (BLUEPRINT §3 listed projection-first for auto; the G3 task order
    wins — screencap needs no consent and survives OEM kills, which
    is the whole point of S1; documented in the report.)
    """
    method = capture_method_pref(pref)
    if method == CAP_SCREENCAP:
        order = (True, False)   # screencap first, projection second
    elif method == CAP_PROJECTION:
        order = (False, True)   # projection first, screencap second
    else:
        order = (True, False)   # auto: screencap first (task chain)
    want_screencap, want_projection = order
    sources = (
        [("screencap", shizuku_ready), ("projection", projection_ok)]
        if want_screencap else
        [("projection", projection_ok), ("screencap", shizuku_ready)]
    )
    for name, available in sources:
        if available:
            if name == "screencap":
                return CaptureDecision(True, False, False, "")
            return CaptureDecision(False, True, False, "")
    return CaptureDecision(False, False, True, "Needs you: no capture source")


def screencap_failure_decision(consecutive_failures: int,
                               threshold: int,
                               projection_available: bool) -> str:
    """Mid-run screencap health: keep polling below the threshold; at
    the threshold switch to projection when a grant exists, else
    pause + prompt (never spin on a dead source)."""
    if consecutive_failures < threshold:
        return "keep"
    if projection_available:
        return "switch_projection"
    return "pause"


def screen_capture_allowed(screen_on: bool) -> bool:
    """Screen-off guard: screencap captures the Keyguard when the
    screen is off — require the screen on (same rule as the bot
    today; the existing ACTION_SCREEN_ON/OFF receiver feeds this)."""
    return bool(screen_on)


def screencap_format_decision(raw_failures: int) -> str:
    """Raw-vs-PNG format adaptation: two raw failures (stride/size
    mismatch, e.g. rotation) -> stay on PNG for the rest of the run."""
    return "png" if raw_failures >= 2 else "raw"


# ------------------------------------------------- decode validation

def decode_plan(fmt: str, byte_count: int, width: int, height: int) -> str:
    """Validate one screencap payload before Bitmap decode.

    fmt "raw": expect exactly width*height*4 bytes (stride/rotation
    mismatch -> "bad", caller retries with PNG once).
    fmt "png": expect the PNG magic + plausible size.
    Returns "ok" / "bad" / "empty".
    """
    if byte_count <= 0:
        return "empty"
    if fmt == "raw":
        expected = width * height * RAW_BYTES_PER_PX
        return "ok" if byte_count == expected else "bad"
    # PNG: 8-byte magic; smallest real screencap PNG >> 100 bytes.
    png_magic = (b"\x89PNG\r\n\x1a\n")
    return "ok" if byte_count >= len(png_magic) else "bad"


def png_size_ok(payload: bytes) -> bool:
    """Cheap PNG magic check used by the Kotlin BitmapFactory path's
    pre-validation (decode itself is platform code)."""
    magic = b"\x89PNG\r\n\x1a\n"
    return payload[:8] == magic


def screencap_command(fmt: str) -> List[str]:
    """Shell command run inside the Shizuku UserService (shell uid).
    fmt "raw": `screencap <path>` (fast). fmt "png": `screencap -p
    <path>` (encode cost, but rotation-proof)."""
    if fmt == "png":
        return ["screencap", "-p"]
    return ["screencap"]


# ---------------------------------------------------- latency budget

class LatencyTracker:
    """Rolling latency window for screencap frames (scaffolding for
    the 0.2-0.4 s/frame budget; clock/sleeper injectable for tests —
    fake delay injection, no Thread.sleep in the unit tests)."""

    def __init__(self, budget_min_ms: int = LATENCY_BUDGET_MIN_MS,
                 budget_max_ms: int = LATENCY_BUDGET_MAX_MS,
                 window: int = 20,
                 clock: Optional[Callable[[], float]] = None):
        self.budget_min_ms = budget_min_ms
        self.budget_max_ms = budget_max_ms
        self.window = max(1, window)
        self._clock = clock
        self.samples: List[float] = []

    def now_ms(self) -> float:
        return self._clock() if self._clock else 0.0

    def record(self, latency_ms: float) -> None:
        self.samples.append(float(latency_ms))
        if len(self.samples) > self.window:
            self.samples = self.samples[-self.window:]

    @property
    def last_ms(self) -> float:
        return self.samples[-1] if self.samples else 0.0

    @property
    def avg_ms(self) -> float:
        return sum(self.samples) / len(self.samples) if self.samples else 0.0

    @property
    def within_budget(self) -> bool:
        """True when the average of the recorded samples sits inside
        the budget (no samples -> unknown -> False, honest)."""
        if not self.samples:
            return False
        return self.budget_min_ms <= self.avg_ms <= self.budget_max_ms