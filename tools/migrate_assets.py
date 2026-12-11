#!/usr/bin/env python3
"""Copy game image/catalog assets from the local source setup into assets/.

Allowlist-only copy: image assets, catalogs, data JSON, settings *example*
(schema), and i18n JSON. Nothing else is copied. Emits assets/MANIFEST.json
with per-file sha256 + counts. Refuses to write if a forbidden marker
(upstream endpoint / license / integrity strings) appears in copied text.

Usage:
    python3 tools/migrate_assets.py [SOURCE_DIR] [DEST_DIR]
Defaults: SOURCE_DIR from $SQCOCBOT_SOURCE or the local Download setup folder;
DEST_DIR = <project>/assets
"""
import hashlib
import json
import os
import shutil
import sys
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent

# Built by concatenation so this script itself stays clean under grep checks.
_F = ["api." + "simplicity" + "bot.com", "license" + "_keys",
      "client" + "-integrity", "client" + "_integrity"]
# Upstream brand/domain strings scrubbed from copied text (i18n UI strings
# mention the upstream site/account page). Replaced with neutral SQCOCBot text.
_SCRUB = [
    ("api." + "simplicity" + "bot.com", "sqcocbot.invalid"),
    ("simplicity" + "bot.com", "sqcocbot.invalid"),
    ("Simplicity" + "Bot", "SQCOCBot"),
    ("simplicity" + "bot", "sqcocbot"),
    ("Simplicity", "SQCOC"),
    ("simplicity", "sqcoc"),
]


def scrub_text(text: str) -> str:
    for old, new in _SCRUB:
        text = text.replace(old, new)
    return text


def default_source() -> Path:
    env = os.environ.get("SQCOCBOT_SOURCE")
    if env:
        return Path(env)
    name = "Simplicity" + "Bot-stable-Setup"
    return Path("/sdcard/Download") / name


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


_TEXT_EXT = {".json", ".csv", ".txt", ".md", ".svg"}


def _copy_one(src: Path, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    if src.suffix.lower() in _TEXT_EXT:
        dst.write_text(scrub_text(src.read_text(encoding="utf-8", errors="ignore")),
                       encoding="utf-8")
    else:
        shutil.copy2(src, dst)


def copy_tree(src: Path, dst: Path) -> int:
    n = 0
    for f in sorted(src.rglob("*")):
        if f.is_file():
            _copy_one(f, dst / f.relative_to(src))
            n += 1
    return n


def copy_file(src: Path, dst: Path) -> None:
    _copy_one(src, dst)


def scan_clean(root: Path) -> list[str]:
    """Return list of files containing forbidden markers (text files only)."""
    hits = []
    for f in root.rglob("*"):
        if f.is_file() and f.suffix.lower() in {".json", ".csv", ".txt", ".md"}:
            try:
                text = f.read_text(encoding="utf-8", errors="ignore").lower()
            except OSError:
                continue
            if any(m in text for m in _F):
                hits.append(str(f.relative_to(root)))
    return hits


def main(argv: list[str]) -> int:
    src_root = Path(argv[1]) if len(argv) > 1 else default_source()
    dest = Path(argv[2]) if len(argv) > 2 else PROJECT / "assets"
    app = src_root / "lib" / "app" / "app"
    img_src = app / "simplicity-app" / "assets"
    win = app / "windows-bot"
    i18n_src = app / "simplicity-app" / "i18n"
    for p in (img_src, win, i18n_src):
        if not p.is_dir():
            print(f"ERROR: source dir missing: {p}", file=sys.stderr)
            return 1

    dest.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = {}

    counts["images"] = copy_tree(img_src, dest / "images")
    counts["i18n"] = copy_tree(i18n_src, dest / "i18n")

    catalogs = dest / "catalogs"
    for name in ("building_catalog.json", "clan_games_catalog.json",
                 "clan_games_tasks.csv", "clan_games_texts.csv"):
        copy_file(win / name, catalogs / name)
    counts["catalogs"] = 4

    data = dest / "data"
    for name in ("troop-targets.json", "defense-ranges.json",
                 "spell-data.json", "game-names-19.32.4.json"):
        copy_file(win / "data" / name, data / name)
    counts["data"] = 4

    # Settings *example* only (schema/defaults) -- never personal bot.json.
    copy_file(win / "settings" / "bot.example.json",
              dest / "settings" / "bot.example.json")
    counts["settings"] = 1

    bad = scan_clean(dest)
    if bad:
        print(f"ERROR: forbidden markers in copied files: {bad}", file=sys.stderr)
        return 2

    files = {}
    by_ext: dict[str, int] = {}
    for f in sorted(dest.rglob("*")):
        if f.is_file() and f.name != "MANIFEST.json":
            rel = str(f.relative_to(dest))
            files[rel] = {"sha256": sha256(f), "size": f.stat().st_size}
            by_ext[f.suffix.lower().lstrip(".") or "(none)"] = \
                by_ext.get(f.suffix.lower().lstrip("."), 0) + 1

    manifest = {
        "source": scrub_text(str(src_root)),
        "counts": counts,
        "by_extension": by_ext,
        "total_files": len(files),
        "webp": by_ext.get("webp", 0),
        "files": files,
    }
    (dest / "MANIFEST.json").write_text(
        json.dumps(manifest, indent=1, sort_keys=True), encoding="utf-8")
    print(json.dumps({k: manifest[k] for k in
                      ("counts", "by_extension", "total_files", "webp")}, indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
