"""License / integrity — SQCOCBot's OWN local check only (checklist §3 #25).

No server, no upstream endpoints, no third-party keys. Two local checks:
1. Key format: optional local key file must match SQCOC-XXXX-XXXX-XXXX
   (our own format; the value is never logged or sent anywhere).
2. Asset integrity: every file under assets/ must match the sha256 in
   assets/MANIFEST.json (written by tools/migrate_assets.py). Missing or
   mismatched files are reported, never auto-"fixed" from the network.
"""
from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

from ._base import FeatureStep, StepContext, StepResult

KEY_RE = re.compile(r"^SQCOC-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$")


def check_key_format(key: str | None) -> bool:
    """True when no key is configured (free/local mode) or the format is
    valid. Never raises; never echoes the key."""
    if not key:
        return True
    return bool(KEY_RE.match(str(key).strip()))


def verify_assets(root) -> dict:
    """Compare assets/ against MANIFEST.json sha256 entries."""
    root = Path(root)
    manifest_path = root / "MANIFEST.json"
    result = {"ok": False, "checked": 0, "missing": [], "mismatch": []}
    if not manifest_path.exists():
        result["detail"] = "no MANIFEST.json"
        return result
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except Exception as e:
        result["detail"] = f"manifest unreadable: {type(e).__name__}"
        return result
    files = manifest.get("files", manifest) if isinstance(manifest, dict) else {}
    if not isinstance(files, dict):
        result["detail"] = "manifest has no file table"
        return result
    for rel, expected in files.items():
        result["checked"] += 1
        p = root / rel
        if not p.exists():
            result["missing"].append(rel)
            continue
        digest = hashlib.sha256(p.read_bytes()).hexdigest()
        want = expected.get("sha256") if isinstance(expected, dict) else expected
        if want and digest != want:
            result["mismatch"].append(rel)
    result["ok"] = not result["missing"] and not result["mismatch"]
    return result


class LicenseIntegrityStep(FeatureStep):
    name = "license_integrity"
    gate_path = None  # local check, always available

    def run(self, ctx: StepContext) -> StepResult:
        key_ok = check_key_format(ctx.settings.get("_license_key")
                                  if isinstance(ctx.settings, dict) else None)
        assets_root = ctx.settings.get("_assets_root") if isinstance(ctx.settings, dict) else None
        report = verify_assets(assets_root) if assets_root else {"ok": True, "checked": 0}
        ok = key_ok and report.get("ok", True)
        return StepResult(self.name, "done" if ok else "failed",
                          actions=[f"key_format_ok={key_ok}",
                                   f"assets_ok={report.get('ok')} checked={report.get('checked', 0)}"],
                          detail="local integrity only; no server contacted")
