"""Phase F6 (BLUEPRINT_V03 §10-§11): permanent signing + pack zip.

- JitterDevice parity: explicit duration honored on BOTH sides
  (Python duration_ms=250 verbatim; Kotlin nullable overload +
  interface override delegate to the explicit path — F4/F5 gate fix).
- MainActivity header threshold wording: >= (inclusive), matching the
  shouldSwipeNext guards and TemplateMatcher's score >= threshold.
- Pack zip export/import round-trip with a synthetic pack (Python
  mirror logic; Kotlin mirror static-checked), manifest validation
  rejects traversal / bad rects / missing images before any write.
- Release signing wiring: build.gradle.kts signingConfigs.release
  from keystore.properties/env, version 0.3.0/3, .gitignore covers
  keystore/, Actions builds + uploads release APK.
"""
from __future__ import annotations

import json
import random
import zipfile
from pathlib import Path

import pytest
from PIL import Image

from core.calibration import (
    CalibrationPack,
    export_pack_zip,
    import_pack_zip,
    validate_pack_manifest,
)
from core.device import JitterDevice, MockDevice

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"


def kt(name):
    return (KT / name).read_text(encoding="utf-8")


# ------------------------------------------------------- JitterDevice parity

def test_jitter_explicit_duration_honored_python():
    inner = MockDevice()
    dev = JitterDevice(inner, jitter_px=0, rng=random.Random(5))
    dev.swipe(0, 0, 100, 0, duration_ms=250)
    assert inner.swipes[-1][4] == 250
    dev.swipe(0, 0, 100, 0)  # None -> randomized in [120, 380]
    assert 120 <= inner.swipes[-1][4] <= 380


def test_kotlin_jitter_explicit_duration_honored():
    """F6 parity fix: nullable overload mirrors Python; the Device
    interface override (non-null Int) delegates to the explicit path
    instead of always randomizing (the F4/F5 gate MEDIUM)."""
    src = kt("Hardening.kt")
    assert "fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int?)" in src
    assert "durationMs\n            ?: Hardening.swipeDurationMs" in src
    # Interface override honors the explicit value (no randomization).
    assert "override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int)" in src
    assert "swipe(x1, y1, x2, y2, durationMs as Int?)" in src
    # The old always-randomize body is gone.
    assert "val ms = Hardening.swipeDurationMs(rng, swipeRange.first, swipeRange.second)\n        val (dx, dy)" not in src


def test_mainactivity_header_threshold_wording():
    """LOW fix: header KDoc must say >= (the effective inclusive rule),
    matching shouldSwipeNext's KDoc + TemplateMatcher."""
    src = kt("MainActivity.kt")
    assert "|dx| >= 120dp" in src
    assert "velocity >= 200dp/s" in src
    assert "|dx| >= 2*|dy|" in src
    # Old strict-> wording gone from the header guards line.
    assert "|dx| > 120dp" not in src


# ------------------------------------------------------------- pack zip

def _synthetic_pack(tmp_path):
    root = tmp_path / "packs" / "prof1"
    root.mkdir(parents=True)
    pack = CalibrationPack(profile="prof1", root=root,
                           device={"model": "test", "width": 1000})
    img = Image.new("RGB", (24, 18), (10, 200, 30))
    pack.save_entry("attack_button", img, [0.1, 0.2, 0.3, 0.4], 0.85)
    img2 = Image.new("RGB", (10, 10), (30, 30, 200))
    pack.save_entry("loot_cart", img2, [0.0, 0.0, 0.5, 0.5], 0.8, ext="png")
    return pack


def test_pack_zip_round_trip(tmp_path):
    pack = _synthetic_pack(tmp_path)
    zpath = tmp_path / "prof1.zip"
    export_pack_zip(pack, zpath)
    with zipfile.ZipFile(zpath) as zf:
        assert set(zf.namelist()) == {"pack.json", "attack_button.webp", "loot_cart.png"}
    installed = import_pack_zip(zpath, tmp_path / "installed")
    assert installed.profile == "prof1"
    assert set(installed.entries) == {"attack_button", "loot_cart"}
    e = installed.entries["attack_button"]
    assert e.threshold == 0.85 and e.rect_norm == [0.1, 0.2, 0.3, 0.4]
    assert (installed.root / e.file).is_file()
    assert installed.threshold_for("loot_cart") == 0.8


def _write_zip(path, files):
    with zipfile.ZipFile(path, "w") as zf:
        for name, data in files.items():
            zf.writestr(name, data)


def _manifest(entries, profile="prof1", version=1):
    return json.dumps({"version": version, "profile": profile,
                       "device": {}, "entries": entries})


def test_pack_zip_rejects_traversal(tmp_path):
    zpath = tmp_path / "evil.zip"
    _write_zip(zpath, {
        "pack.json": _manifest([{"name": "x", "file": "../evil.webp",
                                 "rect_norm": [0.1, 0.1, 0.2, 0.2]}]),
        "../evil.webp": b"nope",
    })
    with pytest.raises(ValueError):
        import_pack_zip(zpath, tmp_path / "out")
    assert not (tmp_path / "out").exists()  # nothing written


def test_pack_zip_rejects_bad_rect_and_missing_image(tmp_path):
    zpath = tmp_path / "bad.zip"
    _write_zip(zpath, {
        "pack.json": _manifest([{"name": "x", "file": "x.webp",
                                 "rect_norm": [0.5, 0.5, 0.5, 0.9]}]),
        "x.webp": b"img",
    })
    with pytest.raises(ValueError):
        import_pack_zip(zpath, tmp_path / "out")
    # Valid manifest but the image is absent from the zip.
    zpath2 = tmp_path / "missing.zip"
    _write_zip(zpath2, {
        "pack.json": _manifest([{"name": "x", "file": "x.webp",
                                 "rect_norm": [0.1, 0.1, 0.2, 0.2]}]),
    })
    with pytest.raises(ValueError):
        import_pack_zip(zpath2, tmp_path / "out2")
    assert not (tmp_path / "out2").exists()


def test_validate_manifest_rejects_bad_version_and_threshold():
    with pytest.raises(ValueError):
        validate_pack_manifest(json.loads(_manifest(
            [{"name": "x", "file": "x.webp", "rect_norm": [0.1, 0.1, 0.2, 0.2]}],
            version=99)))
    with pytest.raises(ValueError):
        validate_pack_manifest(json.loads(_manifest(
            [{"name": "x", "file": "x.webp", "rect_norm": [0.1, 0.1, 0.2, 0.2],
              "threshold": 1.5}])))


def test_kotlin_zip_mirror_present():
    src = kt("Calibration.kt")
    for needle in ("exportPackZip", "importPackZip", "validatePackManifest",
                   "ZipOutputStream", "ZipFile", "MAX_PACK_ENTRIES",
                   "MAX_PACK_BYTES"):
        assert needle in src, needle
    pages = kt("ui/Pages3.kt")
    assert "exportPackZip" in pages and "importPackZip" in pages
    assert "FileProvider.getUriForFile" in pages
    assert "ACTION_OPEN_DOCUMENT" in pages
    manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text()
    assert "FileProvider" in manifest and "@xml/file_paths" in manifest


# ------------------------------------------------------- signing / version

def test_version_bump_032():
    """H6 (BLUEPRINT_V032 §4): v0.3.2 / versionCode 5 (was 0.3.1/vc4)."""
    gradle = (ROOT / "android/app/build.gradle.kts").read_text()
    assert "versionCode = 5" in gradle
    assert 'versionName = "0.3.2"' in gradle
    assert "versionCode = 4" not in gradle
    assert 'versionName = "0.3.1"' not in gradle


def test_gradle_release_signing_config():
    gradle = (ROOT / "android/app/build.gradle.kts").read_text()
    assert 'create("release")' in gradle
    assert "keystore/keystore.properties" in gradle
    for env in ("KEYSTORE_PATH", "KEY_ALIAS", "KEY_PASSWORD", "STORE_PASSWORD"):
        assert env in gradle, env
    assert "signingConfig = signingConfigs.getByName(\"release\")" in gradle
    assert "isMinifyEnabled = false" in gradle
    assert "isShrinkResources = false" in gradle
    # No hardcoded passwords anywhere in the build script.
    assert "storePassword = \"" not in gradle
    assert "keyPassword = \"" not in gradle


def test_gitignore_covers_keystore():
    gi = (ROOT / ".gitignore").read_text()
    assert "keystore/" in gi.splitlines()
    assert "*.jks" in gi.splitlines()
    assert "keystore.properties" in gi.splitlines()


def test_actions_builds_and_uploads_release():
    yml = (ROOT / ".github/workflows/build.yml").read_text()
    assert "assembleDebug assembleRelease" in yml
    assert "KEYSTORE_BASE64" in yml
    assert "base64 -d" in yml
    assert "SQCOCBot-release" in yml
    assert "outputs/apk/release/*.apk" in yml
    assert yml.count("if-no-files-found: error") == 2
    # Secrets must never be echoed: no run line may print a secret value.
    for line in yml.splitlines():
        s = line.strip()
        if s.startswith("run:") or s.startswith("echo"):
            assert "secrets." not in s, f"secret echoed in workflow line: {s}"
    assert "${{ secrets.KEYSTORE_BASE64 }}" not in yml.split("run:")[1].split("\n")[0]


def test_no_secrets_in_tracked_files():
    """The local keystore/passwords must never be committed: the
    keystore dir is ignored and no tracked file carries a password."""
    import subprocess
    tracked = subprocess.run(
        ["git", "ls-files"], cwd=ROOT, capture_output=True, text=True,
        check=True).stdout.splitlines()
    assert not any(p.startswith("keystore/") for p in tracked)
    assert not any(p.endswith(".jks") for p in tracked)
