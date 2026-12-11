"""G3 (G2 LOW fix): serialized activity.log writer (mirror of
ActivityLogWriter.kt).

Three writer threads (crash handler, botloop, UI clear) share one
file; File.appendText is not atomic across threads, so interleaved
writes can split a JSON line. One module-level lock serializes every
append/clear — the Python core and the tests hammer it the same way
the Kotlin service does.

Never raises: a broken log file must not take the bot down (same
policy as the Kotlin writer).
"""
from __future__ import annotations

import os
import threading

_LOCK = threading.Lock()


def append(dir: str, file_name: str, line: str) -> bool:
    """Append one line to <dir>/<file_name> under the global lock.

    Returns True on success, False when the write failed (never
    raises — logging must not kill the bot).
    """
    try:
        with _LOCK:
            os.makedirs(dir, exist_ok=True)
            with open(os.path.join(dir, file_name), "a", encoding="utf-8") as f:
                f.write(line + "\n")
        return True
    except OSError:
        return False


def clear(dir: str, file_name: str) -> bool:
    """Truncate <dir>/<file_name> under the same lock (UI "clear")."""
    try:
        with _LOCK:
            path = os.path.join(dir, file_name)
            if os.path.exists(path):
                with open(path, "w", encoding="utf-8"):
                    pass
        return True
    except OSError:
        return False