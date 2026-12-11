"""On-device OCR parsing + reader interface (BLUEPRINT_V03 §6, Phase F3).

Decision (blueprint §6): ML Kit Text Recognition v2, bundled model
(``com.google.mlkit:text-recognition:16.0.0``) on Android — on-device,
no network calls, no tessdata downloads, no native .so of our own.
Honest caveat: the ML Kit artifact still resolves through Google Play
Services at install/build time in the Actions Gradle build; at runtime
the bundled Latin model runs on-device with no network. See
docs/ARCHITECTURE.md F3 section.

This Python module is the parity reference:
- Pure parsers (parse_amount / parse_duration / parse_percent /
  parse_count_pair) — unit-tested without any OCR runtime.
- ``OcrReader`` interface: ``read_lines(image, rect_norm=None)`` ->
  list of ``OcrLine(text, x0, y0, x1, y1)`` (normalized bounds).
  The default implementation uses pytesseract when importable AND the
  tesseract binary exists; otherwise it returns [] and logs once —
  interface-only with reason, never a crash, never a network call.
  On Android the real implementation is OcrReader.kt (ML Kit).
"""
from __future__ import annotations

import logging
import re
from dataclasses import dataclass

log = logging.getLogger(__name__)


@dataclass(frozen=True)
class OcrLine:
    text: str
    x0: float = 0.0
    y0: float = 0.0
    x1: float = 1.0
    y1: float = 1.0


# ---------------------------------------------------------------- parsers

_AMOUNT_RE = re.compile(r"(\d[\d.,]*)\s*([kKmMbB])?", re.I)
_SUFFIX_MULT = {"k": 1_000, "m": 1_000_000, "b": 1_000_000_000}


def parse_amount(text) -> int | None:
    """First resource amount in [text]: '1.2M', '450K', '12,345', '900'.

    Handles k/M/B suffixes, comma/space thousand separators, and decimal
    commas ('1,5M' -> 1_500_000). Returns None when no number is present.
    """
    if text is None:
        return None
    m = _AMOUNT_RE.search(str(text))
    if not m:
        return None
    num = m.group(1).replace(" ", "")
    suffix = (m.group(2) or "").lower()
    mult = _SUFFIX_MULT.get(suffix, 1)
    try:
        if "," in num and "." in num:
            # 1,234.5 (en) or 1.234,5 (eu): last separator is decimal.
            if num.rfind(",") > num.rfind("."):
                num = num.replace(".", "").replace(",", ".")
            else:
                num = num.replace(",", "")
        elif "," in num:
            parts = num.split(",")
            if len(parts) == 2 and len(parts[1]) != 3:
                num = num.replace(",", ".")  # decimal comma: 1,5
            else:
                num = num.replace(",", "")   # thousand separator: 12,345
        return int(round(float(num) * mult))
    except ValueError:
        return None


_DURATION_RE = re.compile(r"(?:(\d+)\s*h)?\s*(?:(\d+)\s*m)?\s*(?:(\d+)\s*s)?", re.I)
_CLOCK_RE = re.compile(r"(\d+):(\d{1,2})(?::(\d{1,2}))?")


def parse_duration(text) -> int | None:
    """Timer text -> seconds: '12:34', '1:02:03', '2h 5m', '45s', '3m'.

    Returns None when nothing duration-like is present.
    """
    if text is None:
        return None
    s = str(text).strip()
    m = _CLOCK_RE.search(s)
    if m:
        a = int(m.group(1)); b = int(m.group(2))
        if m.group(3) is not None:  # h:mm:ss
            return a * 3600 + b * 60 + int(m.group(3))
        return a * 60 + b  # mm:ss
    m = _DURATION_RE.search(s.lower())
    if m and any(m.groups()):
        h, mi, sec = (int(g) if g else 0 for g in m.groups())
        return h * 3600 + mi * 60 + sec
    # F4 alignment: a present-but-zero duration ("0h", "0m", "0s") is a
    # real reading -> 0 on BOTH sides (Kotlin previously returned null
    # because it tested h==0 && mi==0 && sec==0). No duration-like token
    # at all -> None (handled above: all groups empty).
    return None


def parse_percent(text) -> float | None:
    """'73%' -> 73.0; '73.5%' -> 73.5; None when absent."""
    if text is None:
        return None
    m = re.search(r"(\d+(?:[.,]\d+)?)\s*%", str(text))
    if not m:
        return None
    try:
        return float(m.group(1).replace(",", "."))
    except ValueError:
        return None


def parse_count_pair(text) -> tuple[int, int] | None:
    """'3/5' builders-free style counts -> (3, 5); None when absent."""
    if text is None:
        return None
    m = re.search(r"(\d+)\s*/\s*(\d+)", str(text))
    if not m:
        return None
    return int(m.group(1)), int(m.group(2))


def first_amount(lines) -> int | None:
    """First parseable amount across OCR lines (strings or OcrLine)."""
    for ln in lines or []:
        v = parse_amount(getattr(ln, "text", ln))
        if v is not None:
            return v
    return None


def first_duration(lines) -> int | None:
    for ln in lines or []:
        v = parse_duration(getattr(ln, "text", ln))
        if v is not None:
            return v
    return None


def first_percent(lines) -> float | None:
    for ln in lines or []:
        v = parse_percent(getattr(ln, "text", ln))
        if v is not None:
            return v
    return None


def first_count_pair(lines) -> tuple[int, int] | None:
    for ln in lines or []:
        v = parse_count_pair(getattr(ln, "text", ln))
        if v is not None:
            return v
    return None


# ---------------------------------------------------------------- reader

class OcrReader:
    """OCR interface. Default impl: pytesseract if available, else [].

    ``read_lines(image, rect_norm=None)`` crops to the normalized rect
    first (calibrated OCR region), then recognizes. Bounds are returned
    normalized to the *full* frame. No network, ever.
    """

    def __init__(self, engine=None):
        self._engine = engine  # callable(image) -> list[OcrLine]; None = auto
        self._warned = False

    def available(self) -> bool:
        if self._engine is not None:
            return True
        try:
            import pytesseract  # noqa: F401
            import shutil
            return shutil.which("tesseract") is not None
        except Exception:
            return False

    def read_lines(self, image, rect_norm=None) -> list[OcrLine]:
        if image is None:
            return []
        frame = image
        ox = oy = 0.0
        fw = fh = 1
        try:
            fw, fh = image.size
        except Exception:
            pass
        if rect_norm is not None:
            from .calibration import crop_frame, rect_to_pixels
            x, y, w, h = rect_to_pixels(rect_norm, fw, fh)
            ox, oy = x / fw, y / fh
            frame = crop_frame(image, rect_norm)
        if self._engine is not None:
            try:
                raw = self._engine(frame) or []
            except Exception as exc:
                log.warning("ocr engine failed: %s", exc)
                return []
            out = []
            for ln in raw:
                if isinstance(ln, OcrLine):
                    # engine bounds are relative to the crop; re-map.
                    out.append(OcrLine(ln.text,
                                       ox + ln.x0 * (w / fw), oy + ln.y0 * (h / fh),
                                       ox + ln.x1 * (w / fw), oy + ln.y1 * (h / fh)))
                else:
                    out.append(OcrLine(str(ln), ox, oy, ox + w / fw, oy + h / fh))
            return out
        if not self.available():
            if not self._warned:
                self._warned = True
                log.warning("ocr unavailable on this host (no pytesseract/"
                            "tesseract); interface-only, returning []")
            return []
        try:
            import pytesseract
            data = pytesseract.image_to_data(frame, output_type=pytesseract.Output.DATAFRAME)
            lines: list[OcrLine] = []
            for _, row in data.iterrows():
                txt = str(row.get("text", "")).strip()
                if not txt:
                    continue
                lines.append(OcrLine(
                    txt,
                    ox + float(row.get("left", 0)) / fw,
                    oy + float(row.get("top", 0)) / fh,
                    ox + (float(row.get("left", 0)) + float(row.get("width", 0))) / fw,
                    oy + (float(row.get("top", 0)) + float(row.get("height", 0))) / fh))
            return lines
        except Exception as exc:
            log.warning("pytesseract failed: %s", exc)
            return []

    # Convenience reads used by feature steps (template-first, OCR-second).
    def read_amount(self, image, rect_norm=None) -> int | None:
        return first_amount(self.read_lines(image, rect_norm))

    def read_duration(self, image, rect_norm=None) -> int | None:
        return first_duration(self.read_lines(image, rect_norm))

    def read_percent(self, image, rect_norm=None) -> float | None:
        return first_percent(self.read_lines(image, rect_norm))

    def read_count_pair(self, image, rect_norm=None) -> tuple[int, int] | None:
        return first_count_pair(self.read_lines(image, rect_norm))
