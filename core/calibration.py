"""Calibration packs (BLUEPRINT_V03 §7, Phase F3).

A calibration pack is a per-device set of real-screen template crops plus
a manifest describing each entry. The wizard (Android UI) captures the
current MediaProjection frame, the user drags a rectangle over it, picks a
logical template name, adjusts the threshold, test-matches, and saves.

On-disk layout (app-private on Android, any dir in tests)::

    templates/packs/<device-profile>/
        pack.json          manifest (version, device profile, entries)
        <name>.webp|png    cropped template images

Pack entry fields: name, file, rect_norm [x0,y0,x1,y1] in 0..1,
threshold, scale, created (epoch), calibrated=true, source="calibration",
device profile fields (model/resolution/dpi bucket/app version).

Precedence (TemplateLoader): active calibrated pack > templates/ override
> mapping.json > basename under images/. This module owns the pack
read/write + rect math so the logic is testable with mock frames; the
Kotlin mirror is Calibration.kt.
"""
from __future__ import annotations

import json
import logging
import time
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

log = logging.getLogger(__name__)

PACK_VERSION = 1
DEFAULT_THRESHOLD = 0.80


def normalize_rect(x0, y0, x1, y1, width, height) -> tuple[float, float, float, float]:
    """Pixel rect (any corner order) -> normalized (x0,y0,x1,y1) in 0..1.

    Corners are sorted and clamped to the frame; a degenerate rect
    (zero width/height after clamping) raises ValueError.
    """
    if width <= 0 or height <= 0:
        raise ValueError(f"frame size must be positive, got {width}x{height}")
    lo_x, hi_x = sorted((float(x0), float(x1)))
    lo_y, hi_y = sorted((float(y0), float(y1)))
    nx0 = min(max(lo_x / width, 0.0), 1.0)
    ny0 = min(max(lo_y / height, 0.0), 1.0)
    nx1 = min(max(hi_x / width, 0.0), 1.0)
    ny1 = min(max(hi_y / height, 0.0), 1.0)
    if nx1 <= nx0 or ny1 <= ny0:
        raise ValueError("degenerate crop rect (empty after clamping)")
    return (round(nx0, 6), round(ny0, 6), round(nx1, 6), round(ny1, 6))


def _round_half_up(v: float) -> int:
    """floor(v + 0.5): half-up rounding, identical on both sides (F4).

    Python round() is banker's rounding (round-half-even) and Kotlin
    Float.toInt() truncates; both differed from each other by 1px at
    .5 boundaries. floor(x+0.5) is the agreed rule (see Calibration.kt).
    """
    import math
    return math.floor(v + 0.5)


def rect_to_pixels(rect_norm, width, height) -> tuple[int, int, int, int]:
    """Normalized rect -> pixel (x, y, w, h), clamped to the frame.

    Rounding rule (F4, both sides): floor(x + 0.5) (half-up), NOT
    Python round() (banker's) and NOT truncation.
    """
    x0, y0, x1, y1 = (float(v) for v in rect_norm)
    px0 = max(0, min(width - 1, _round_half_up(x0 * width)))
    py0 = max(0, min(height - 1, _round_half_up(y0 * height)))
    px1 = max(px0 + 1, min(width, _round_half_up(x1 * width)))
    py1 = max(py0 + 1, min(height, _round_half_up(y1 * height)))
    return px0, py0, px1 - px0, py1 - py0


def crop_frame(frame, rect_norm):
    """Crop a PIL frame (or ndarray) by a normalized rect. Returns PIL image."""
    from PIL import Image
    if not isinstance(frame, Image.Image):
        frame = Image.fromarray(frame) if hasattr(frame, "shape") else frame
    w, h = frame.size
    x, y, cw, ch = rect_to_pixels(rect_norm, w, h)
    return frame.crop((x, y, x + cw, y + ch))


@dataclass
class PackEntry:
    name: str
    file: str
    rect_norm: list
    threshold: float = DEFAULT_THRESHOLD
    scale: float = 1.0
    created: float = 0.0
    calibrated: bool = True
    source: str = "calibration"

    def to_dict(self) -> dict:
        return {"name": self.name, "file": self.file,
                "rect_norm": [float(v) for v in self.rect_norm],
                "threshold": float(self.threshold), "scale": float(self.scale),
                "created": float(self.created), "calibrated": bool(self.calibrated),
                "source": self.source}


@dataclass
class CalibrationPack:
    """One device profile's calibrated templates + manifest."""
    profile: str
    root: Path
    entries: dict[str, PackEntry] = field(default_factory=dict)
    device: dict = field(default_factory=dict)
    version: int = PACK_VERSION

    @property
    def manifest_path(self) -> Path:
        return self.root / "pack.json"

    @classmethod
    def load(cls, root) -> "CalibrationPack | None":
        """Load pack.json from [root]; None when absent/unreadable."""
        root = Path(root)
        mp = root / "pack.json"
        if not mp.is_file():
            return None
        try:
            doc = json.loads(mp.read_text(encoding="utf-8"))
        except Exception as exc:
            log.warning("calibration pack unreadable: %s (%s)", mp, exc)
            return None
        pack = cls(profile=str(doc.get("profile", root.name)), root=root,
                   device=dict(doc.get("device", {})),
                   version=int(doc.get("version", PACK_VERSION)))
        for raw in doc.get("entries", []):
            try:
                e = PackEntry(name=str(raw["name"]), file=str(raw["file"]),
                              rect_norm=[float(v) for v in raw["rect_norm"]],
                              threshold=float(raw.get("threshold", DEFAULT_THRESHOLD)),
                              scale=float(raw.get("scale", 1.0)),
                              created=float(raw.get("created", 0.0)),
                              calibrated=bool(raw.get("calibrated", True)),
                              source=str(raw.get("source", "calibration")))
            except Exception:
                continue
            pack.entries[e.name] = e
        return pack

    def save_manifest(self) -> Path:
        self.root.mkdir(parents=True, exist_ok=True)
        doc = {"version": self.version, "profile": self.profile,
               "device": self.device,
               "entries": [self.entries[k].to_dict() for k in sorted(self.entries)]}
        self.manifest_path.write_text(json.dumps(doc, indent=1, sort_keys=True),
                                      encoding="utf-8")
        return self.manifest_path

    def path_for(self, name: str) -> Path | None:
        e = self.entries.get(name)
        if e is None:
            return None
        p = self.root / e.file
        return p if p.is_file() else None

    def threshold_for(self, name: str) -> float | None:
        e = self.entries.get(name)
        return e.threshold if e is not None else None

    def save_entry(self, name: str, image, rect_norm, threshold: float = DEFAULT_THRESHOLD,
                   scale: float = 1.0, ext: str = "webp", now: float | None = None) -> PackEntry:
        """Write the cropped image + manifest entry (calibrated=true)."""
        self.root.mkdir(parents=True, exist_ok=True)
        ext = ext.lower().lstrip(".")
        if ext not in ("webp", "png"):
            raise ValueError(f"unsupported template ext: {ext!r}")
        fname = f"{name}.{ext}"
        path = self.root / fname
        fmt = "WEBP" if ext == "webp" else "PNG"
        image.save(path, fmt)
        entry = PackEntry(name=name, file=fname,
                          rect_norm=[float(v) for v in rect_norm],
                          threshold=float(threshold), scale=float(scale),
                          created=float(now if now is not None else time.time()),
                          calibrated=True, source="calibration")
        self.entries[name] = entry
        self.save_manifest()
        return entry


def device_profile_name(model: str, width: int, height: int, dpi: int) -> str:
    """Stable pack directory name, e.g. 'honor200pro-2400x1080-440dpi'."""
    def slug(s: str) -> str:
        return "".join(c if c.isalnum() else "-" for c in str(s).lower()).strip("-") or "device"
    # F4 DPI bucket rule (both sides): ((dpi + 20) // 40) * 40 — half-up
    # to the nearest 40. Python round() is banker's (round(420/40)=10 ->
    # 400) while Kotlin ((dpi+20)/40)*40 gives 440; the integer formula
    # is unambiguous: 260->280, 420->440, 440->440.
    bucket = ((int(dpi) + 20) // 40) * 40 if dpi else 0
    return f"{slug(model)}-{int(width)}x{int(height)}-{bucket}dpi"


def test_match(frame, template, threshold: float = DEFAULT_THRESHOLD):
    """Wizard test-match: run the matcher on the current frame.

    Returns (found, x, y, score) — same contract as matcher.find_template.
    """
    from .matcher import find_template
    return find_template(frame, template, threshold)


# ---------------------------------------------------------------------------
# F6 zip export/import (BLUEPRINT_V03 §7 step 7, deferred from F3).
# A pack zip is a flat archive: pack.json + the entry image files at the
# archive root. Import validates the manifest (version, entries, file
# names, rects) BEFORE writing anything, rejects path traversal, and
# installs into packs/<profile>/. Kotlin mirror: Calibration.kt
# exportPackZip / importPackZip.
# ---------------------------------------------------------------------------

MAX_PACK_ENTRIES = 512
MAX_PACK_BYTES = 64 * 1024 * 1024  # 64 MiB uncompressed ceiling


def _safe_pack_filename(name: str) -> str:
    """Entry file must be a bare filename (no dirs, no traversal)."""
    base = Path(str(name)).name
    if base != str(name) or base in ("", ".", ".."):
        raise ValueError(f"unsafe pack entry file: {name!r}")
    if not base.lower().endswith((".webp", ".png")):
        raise ValueError(f"unsupported pack entry file: {name!r}")
    return base


def validate_pack_manifest(doc: dict) -> list[PackEntry]:
    """Validate a parsed pack.json document; returns its entries.

    Raises ValueError on any structural problem (bad version, missing
    fields, unsafe file names, degenerate rects). Shared by zip import
    so a hostile/corrupt zip never reaches the filesystem.
    """
    if not isinstance(doc, dict):
        raise ValueError("pack manifest is not an object")
    version = int(doc.get("version", 0))
    if version != PACK_VERSION:
        raise ValueError(f"unsupported pack version: {version}")
    raw_entries = doc.get("entries")
    if not isinstance(raw_entries, list) or not raw_entries:
        raise ValueError("pack manifest has no entries")
    if len(raw_entries) > MAX_PACK_ENTRIES:
        raise ValueError(f"pack has too many entries: {len(raw_entries)}")
    entries: list[PackEntry] = []
    seen: set[str] = set()
    for raw in raw_entries:
        if not isinstance(raw, dict):
            raise ValueError("pack entry is not an object")
        name = str(raw.get("name", ""))
        if not name or "/" in name or "\\" in name:
            raise ValueError(f"unsafe pack entry name: {name!r}")
        if name in seen:
            raise ValueError(f"duplicate pack entry: {name!r}")
        seen.add(name)
        fname = _safe_pack_filename(str(raw.get("file", "")))
        rect = raw.get("rect_norm")
        if (not isinstance(rect, list) or len(rect) != 4
                or not all(isinstance(v, (int, float)) for v in rect)):
            raise ValueError(f"bad rect_norm for entry {name!r}")
        x0, y0, x1, y1 = (float(v) for v in rect)
        if not (0.0 <= x0 < x1 <= 1.0 and 0.0 <= y0 < y1 <= 1.0):
            raise ValueError(f"degenerate rect_norm for entry {name!r}")
        thr = float(raw.get("threshold", DEFAULT_THRESHOLD))
        if not (0.0 < thr <= 1.0):
            raise ValueError(f"bad threshold for entry {name!r}")
        entries.append(PackEntry(
            name=name, file=fname, rect_norm=[x0, y0, x1, y1],
            threshold=thr, scale=float(raw.get("scale", 1.0)),
            created=float(raw.get("created", 0.0)),
            calibrated=bool(raw.get("calibrated", True)),
            source=str(raw.get("source", "calibration"))))
    return entries


def export_pack_zip(pack: CalibrationPack, out_path) -> Path:
    """Write [pack] (manifest + entry images) as a flat zip at [out_path]."""
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    pack.save_manifest()
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.write(pack.manifest_path, "pack.json")
        for entry in pack.entries.values():
            src = pack.root / entry.file
            if not src.is_file():
                raise ValueError(f"pack entry image missing: {entry.file}")
            zf.write(src, entry.file)
    return out_path


def import_pack_zip(zip_path, packs_root) -> CalibrationPack:
    """Validate + install a pack zip into packs_root/<profile>/.

    Validation happens fully in memory first (manifest structure,
    entry files present, sizes bounded, no traversal); only then are
    files written. Returns the installed pack.
    """
    zip_path = Path(zip_path)
    packs_root = Path(packs_root)
    with zipfile.ZipFile(zip_path) as zf:
        names = zf.namelist()
        if "pack.json" not in names:
            raise ValueError("pack zip has no pack.json manifest")
        if len(names) > MAX_PACK_ENTRIES + 1:
            raise ValueError(f"pack zip has too many files: {len(names)}")
        total = sum(info.file_size for info in zf.infolist())
        if total > MAX_PACK_BYTES:
            raise ValueError(f"pack zip too large: {total} bytes")
        for info in zf.infolist():
            if info.filename.startswith(("/", "\\")) or ".." in Path(info.filename).parts:
                raise ValueError(f"unsafe path in pack zip: {info.filename!r}")
        doc = json.loads(zf.read("pack.json").decode("utf-8"))
        entries = validate_pack_manifest(doc)
        profile = str(doc.get("profile", "")).strip()
        if not profile or "/" in profile or "\\" in profile or profile in (".", ".."):
            raise ValueError(f"unsafe pack profile: {profile!r}")
        blobs: dict[str, bytes] = {}
        for entry in entries:
            if entry.file not in names:
                raise ValueError(f"pack zip missing entry image: {entry.file}")
            blobs[entry.file] = zf.read(entry.file)
    root = packs_root / profile
    root.mkdir(parents=True, exist_ok=True)
    for fname, data in blobs.items():
        (root / fname).write_bytes(data)
    pack = CalibrationPack(profile=profile, root=root,
                           device=dict(doc.get("device", {})),
                           version=int(doc.get("version", PACK_VERSION)))
    for entry in entries:
        pack.entries[entry.name] = entry
    pack.save_manifest()
    return pack


def calibrate(frame, name: str, rect_norm, pack: CalibrationPack,
              threshold: float = DEFAULT_THRESHOLD, scale: float = 1.0,
              ext: str = "webp", now: float | None = None) -> dict:
    """Full wizard save step (logic layer, mock-frame testable):
    crop -> test-match on the same frame -> save to pack when accepted.

    The crop trivially matches its own source frame at scale 1.0, so the
    test-match proves the matcher/threshold wiring; on device the user
    re-tests against a fresh frame. Returns a result dict; nothing is
    written when the test-match fails.
    """
    crop = crop_frame(frame, rect_norm)
    found, x, y, score = test_match(frame, crop, threshold)
    result = {"name": name, "found": bool(found), "x": int(x), "y": int(y),
              "score": float(score), "threshold": float(threshold),
              "rect_norm": [float(v) for v in rect_norm]}
    if not found:
        result["saved"] = False
        return result
    entry = pack.save_entry(name, crop, rect_norm, threshold, scale, ext, now)
    result["saved"] = True
    result["file"] = entry.file
    return result
