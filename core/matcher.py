"""Multi-scale template matching.

Uses OpenCV when available, otherwise a pure numpy/Pillow fallback
(normalized cross-correlation, chunked sliding windows). Termux-friendly:
no scipy required.

API:
    find_template(screen, template, threshold=0.8, roi=None, scales=(1.0,))
        -> (found: bool, x: int, y: int, score: float)

screen/template may be: file path, PIL.Image, or numpy array (H,W) /
(H,W,3|4). Coordinates are the top-left corner of the match in the
*full* screen (ROI offset already added). x/y are -1 when not found.
roi is (x, y, width, height).
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image

try:  # optional acceleration
    import cv2  # type: ignore
except Exception:  # pragma: no cover
    cv2 = None  # type: ignore


@dataclass
class Match:
    found: bool
    x: int
    y: int
    score: float
    scale: float = 1.0


def to_gray(img) -> np.ndarray:
    """Normalize path / PIL / ndarray input to float32 grayscale (H,W)."""
    if isinstance(img, (str, Path)):
        arr = np.asarray(Image.open(img).convert("L"), dtype=np.float32)
    elif isinstance(img, Image.Image):
        arr = np.asarray(img.convert("L"), dtype=np.float32)
    elif isinstance(img, np.ndarray):
        a = img
        if a.ndim == 3:
            a = a[..., :3].astype(np.float32)
            arr = (0.299 * a[..., 0] + 0.587 * a[..., 1] + 0.114 * a[..., 2])
        else:
            arr = a.astype(np.float32)
    else:
        raise TypeError(f"unsupported image type: {type(img)!r}")
    return np.ascontiguousarray(arr, dtype=np.float32)


def _resize(t: np.ndarray, scale: float) -> np.ndarray:
    if scale == 1.0:
        return t
    h, w = t.shape
    nh, nw = max(1, round(h * scale)), max(1, round(w * scale))
    return np.asarray(
        Image.fromarray(t.astype(np.uint8)).resize((nw, nh), Image.BILINEAR),
        dtype=np.float32)


def _ncc_best(screen: np.ndarray, tpl: np.ndarray):
    """Best NCC score/location via chunked sliding windows. Returns (score,x,y)."""
    H, W = screen.shape
    h, w = tpl.shape
    if h > H or w > W or h == 0 or w == 0:
        return -1.0, -1, -1
    tc = tpl - tpl.mean()
    t_norm = float(np.sqrt(np.sum(tc * tc)))
    if t_norm < 1e-6:  # flat template: correlation undefined
        return -1.0, -1, -1

    # Integral images for window sum / sum-of-squares.
    def integral(a):
        return np.pad(a, ((1, 0), (1, 0))).cumsum(0).cumsum(1)

    ii = integral(screen)
    ii2 = integral(screen * screen)
    n = float(h * w)

    best, bx, by = -2.0, -1, -1
    out_h, out_w = H - h + 1, W - w + 1
    chunk = 32
    for y0 in range(0, out_h, chunk):
        y1 = min(out_h, y0 + chunk)
        rows = screen[y0:y1 + h - 1]                      # (rows+h-1, W)
        win = np.lib.stride_tricks.sliding_window_view(rows, (h, w))
        win = win.reshape(y1 - y0, out_w, h * w)
        numer = win @ tc.ravel()                          # sum((win-mean)*tc)
        # window sums via integral image, vectorized per row:
        top = ii[y0:y1, :]          # (rows, W+1)
        bot = ii[y0 + h:y1 + h, :]
        s = (bot[:, w:] - top[:, w:] - bot[:, :-w] + top[:, :-w])
        top2 = ii2[y0:y1, :]
        bot2 = ii2[y0 + h:y1 + h, :]
        sq = (bot2[:, w:] - top2[:, w:] - bot2[:, :-w] + top2[:, :-w])
        var = np.maximum(sq - s * s / n, 0.0)
        denom = t_norm * np.sqrt(var)
        with np.errstate(invalid="ignore", divide="ignore"):
            scores = np.where(denom > 1e-6, numer / np.where(denom > 1e-6, denom, 1), -1.0)
        idx = int(np.argmax(scores))
        if scores.flat[idx] > best:
            best = float(scores.flat[idx])
            by, bx = divmod(idx, out_w)
            by += y0
    return best, int(bx), int(by)


def _cv2_best(screen: np.ndarray, tpl: np.ndarray):
    res = cv2.matchTemplate(screen, tpl, cv2.TM_CCOEFF_NORMED)
    _, mx, _, loc = cv2.minMaxLoc(res)
    return float(mx), int(loc[0]), int(loc[1])


def _find_template_full(screen, template, threshold: float = 0.8,
                        roi=None, scales=(1.0,)) -> Match:
    s = to_gray(screen)
    t = to_gray(template)
    ox = oy = 0
    if roi is not None:
        x, y, w, h = (int(v) for v in roi)
        x0, y0 = max(0, x), max(0, y)
        x1, y1 = min(s.shape[1], x + w), min(s.shape[0], y + h)
        if x1 <= x0 or y1 <= y0:
            return Match(False, -1, -1, -1.0, 1.0)
        s = s[y0:y1, x0:x1]
        ox, oy = x0, y0

    best_score, bx, by, best_scale = -2.0, -1, -1, 1.0
    for scale in scales:
        scale = float(scale)
        ts = _resize(t, scale)
        if ts.shape[0] > s.shape[0] or ts.shape[1] > s.shape[1]:
            continue
        if cv2 is not None:
            score, x, y = _cv2_best(s, ts)
        else:
            score, x, y = _ncc_best(s, ts)
        if score > best_score:
            best_score, bx, by, best_scale = score, x, y, scale

    if best_score >= threshold and bx >= 0:
        return Match(True, bx + ox, by + oy, float(best_score), best_scale)
    return Match(False, -1, -1, float(best_score), best_scale)


def find_template(screen, template, threshold: float = 0.8,
                  roi=None, scales=(1.0,)) -> tuple[bool, int, int, float]:
    """Find `template` in `screen`. Returns (found, x, y, score)."""
    m = _find_template_full(screen, template, threshold, roi, scales)
    return m.found, m.x, m.y, m.score


def find_template_detailed(screen, template, threshold: float = 0.8,
                           roi=None, scales=(1.0,)) -> Match:
    return _find_template_full(screen, template, threshold, roi, scales)
