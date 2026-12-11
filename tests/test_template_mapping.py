"""Phase D gate fixes: template mapping coverage + end-battle race + TZ.

- assets/templates/mapping.json covers all 97 TEMPLATE_NAMES; every
  resolved entry points at a real file (templates/ copy or source);
  every null carries a documented reason.
- Per step-group hit-rate > 0: every RealStep group (core/steps.py
  REAL_STEPS + support steps that look up templates) has >= 1 resolvable
  template. Villages (multi_village) looks up no templates by design.
- TemplateLoader (Python) reads the mapping first, falls back to basename.
- End-battle: BotUiState.endBattleNow / CaptureService ACTION_END_BATTLE
  only request; no stopService/stopSelf in those paths; the loop thread
  stopSelf()s in finally after runLoop returns.
- Statistics "today" cutoff uses local start-of-day, not UTC midnight.
"""
from __future__ import annotations

import json
import re
from pathlib import Path

from core.steps import REAL_STEPS, SUPPORT_STEPS
from core.template_loader import TemplateLoader

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "android/app/src/main/java/com/sqcocbot/app"
ASSETS = ROOT / "assets"
MAPPING = ASSETS / "templates" / "mapping.json"


def _template_names() -> list[str]:
    src = (KT / "TemplateLoader.kt").read_text(encoding="utf-8")
    return re.findall(r'"([a-z0-9_]+)"', src.split("TEMPLATE_NAMES")[1])


def _mapping() -> dict:
    return json.loads(MAPPING.read_text(encoding="utf-8"))["mapping"]


def _step_templates(cls) -> set[str]:
    """Template names a step class looks up (source scan of its module)."""
    src = Path(cls.__module__.replace(".", "/") + ".py")
    # core/features/<mod>.py relative to repo root
    mod_file = ROOT / "core" / "features" / (cls.__module__.rsplit(".", 1)[-1] + ".py")
    if not mod_file.exists():
        mod_file = ROOT / src
    txt = mod_file.read_text(encoding="utf-8")
    names = set(re.findall(r'(?:find|tap_if_present|tap_template)\("([a-z0-9_]+)"', txt))
    names |= set(re.findall(r'"([a-z0-9_]+)"\s*,\s*\)', txt))  # tuple members (COLLECTORS etc.)
    names |= set(re.findall(r'\("([a-z0-9_]+)",', txt))
    # tuple constants like COLLECTORS / MARKERS / DISCONNECT_TEMPLATES
    for m in re.finditer(r'(?:COLLECTORS|MARKERS|DISCONNECT_TEMPLATES)\s*=\s*\((.*?)\)', txt, re.S):
        names |= set(re.findall(r'"([a-z0-9_]+)"', m.group(1)))
    # SNACK_DEFS template column
    for m in re.finditer(r'SNACK_DEFS\s*=\s*\[(.*?)\]', txt, re.S):
        names |= set(re.findall(r'"(snack_[a-z0-9_]+)"', m.group(1)))
    return {n for n in names if n in set(_template_names())}


# ------------------------------------------------------------- mapping

def test_mapping_covers_all_97_names():
    names = _template_names()
    assert len(names) == 97 and len(set(names)) == 97
    mapping = _mapping()
    assert set(mapping) == set(names), (
        f"missing={sorted(set(names) - set(mapping))} extra={sorted(set(mapping) - set(names))}")
    doc = json.loads(MAPPING.read_text(encoding="utf-8"))
    assert doc["template_names_count"] == 97
    assert doc["resolved"] + doc["unresolved"] == 97


def test_every_resolved_entry_points_at_real_file():
    for name, entry in _mapping().items():
        if entry["asset"] is None:
            assert entry.get("reason"), f"{name}: null without documented reason"
            continue
        assert (ASSETS / entry["asset"]).is_file(), f"{name}: {entry['asset']} missing"
        assert (ASSETS / entry["source"]).is_file(), f"{name}: source {entry['source']} missing"
        assert entry["kind"] in ("exact", "fuzzy", "synonym", "proxy")
        assert entry.get("note"), f"{name}: resolved without note"


def test_mapping_coverage_report():
    mapping = _mapping()
    resolved = [n for n, e in mapping.items() if e["asset"] is not None]
    kinds = {}
    for e in mapping.values():
        kinds[e["kind"]] = kinds.get(e["kind"], 0) + 1
    print(f"\ncoverage: resolved {len(resolved)}/97 kinds={kinds} "
          f"null={97 - len(resolved)}")
    assert len(resolved) > 0
    assert kinds.get("exact", 0) >= 1  # clan_castle


def test_per_step_group_hit_rate_positive():
    """Every RealStep group has >= 1 resolvable template (hit-rate > 0).

    Villages (multi_village) looks up no templates by design (profile
    rotation only) and is exempt; every other RealStep must resolve >= 1.
    """
    mapping = _mapping()
    report = {}
    for cls in REAL_STEPS + SUPPORT_STEPS:
        used = _step_templates(cls)
        if not used:
            continue
        hit = [n for n in used if mapping.get(n, {}).get("asset") is not None]
        report[cls.name] = (len(hit), len(used))
        assert hit, f"{cls.name}: no resolvable template among {sorted(used)}"
    print(f"\nper-group hit-rate: {report}")
    # The 13 RealSteps minus template-less Villages must all appear.
    assert len(report) >= 12


def test_loader_reads_mapping_first(tmp_path):
    # Real mapping copied into a fixture assets root.
    import shutil
    (tmp_path / "templates").mkdir(parents=True)
    shutil.copy(MAPPING, tmp_path / "templates" / "mapping.json")
    shutil.copytree(ASSETS / "templates", tmp_path / "templates", dirs_exist_ok=True)
    shutil.copytree(ASSETS / "images", tmp_path / "images")
    loader = TemplateLoader(tmp_path)
    # clan_castle: exact basename + mapping agree
    assert loader.path_for("clan_castle") is not None
    # snack_bite: no basename asset; resolves only via mapping -> templates/
    p = loader.path_for("snack_bite")
    assert p is not None and "templates" in str(p)
    # documented null: resolves to None (no basename fallback)
    assert loader.path_for("deploy_point_left") is None
    assert loader.load("deploy_point_left") is None
    assert "deploy_point_left" in loader.missing
    # unknown name: basename fallback path still works (missing here)
    assert loader.path_for("no_such_template_xyz") is None


def test_loader_mapping_wins_over_basename(tmp_path):
    from PIL import Image
    (tmp_path / "images").mkdir(parents=True)
    (tmp_path / "templates").mkdir(parents=True)
    Image.new("RGB", (8, 8), (10, 10, 10)).save(tmp_path / "images" / "x.webp", "WEBP")
    Image.new("RGB", (8, 8), (250, 250, 250)).save(tmp_path / "templates" / "x.webp", "WEBP")
    (tmp_path / "templates" / "mapping.json").write_text(json.dumps(
        {"mapping": {"x": {"asset": "templates/x.webp", "source": "images/x.webp",
                           "kind": "proxy", "note": "test"}}}))
    loader = TemplateLoader(tmp_path)
    assert "templates" in str(loader.path_for("x"))


# ---------------------------------------------------------- end-battle

def _kt(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def test_end_battle_now_only_requests():
    src = _kt("BotUiState.kt")
    body = src.split("fun endBattleNow")[1].split("\n    }")[0]
    assert "requestEndBattle()" in body
    assert "stopService" not in body and "stopSelf" not in body


def _code_only(src: str) -> str:
    """Strip // line comments and KDoc /* */ blocks (prose mentions of
    stopService/stopSelf in docs must not trip the static checks)."""
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return "\n".join(re.sub(r"//.*$", "", ln) for ln in src.splitlines())


def test_capture_service_end_battle_action_does_not_stop_self():
    src = _code_only(_kt("CaptureService.kt"))
    body = src.split("ACTION_END_BATTLE -> {")[1].split("}")[0]
    assert "endBattleNow" in body
    assert "stopService" not in body
    # G1 #4: request-only when the loop is alive (endBattleNow below);
    # the only stop path is the shared dead-service guard helper.
    assert "if (d.stopSelf) return regrantAndStop()" in body
    assert "stopSelf()" not in body.replace("d.stopSelf", "")
    # Loop thread stops the service itself after runLoop returns
    # (the finally block that follows runLoop, not the image-close one).
    tail = src.split("runLoop")[1]
    fi = tail.index("finally")
    depth = 0
    end = fi
    for idx in range(fi, len(tail)):
        if tail[idx] == "{":
            depth += 1
        elif tail[idx] == "}":
            depth -= 1
            if depth == 0:
                end = idx
                break
    loop_finally = tail[fi:end + 1]
    assert "stopSelf()" in loop_finally


def test_no_mid_deploy_kill_path_in_control_paths():
    # No control path may stopService/stopSelf immediately: Stop and
    # End-battle are request-only; the loop thread stopSelf()s in
    # finally after runLoop returns. The only remaining stopSelf()s in
    # CaptureService are the loop finally + the shared regrantAndStop
    # helper (null-intent / dead-service guard).
    ui = _code_only(_kt("BotUiState.kt"))
    assert "stopService" not in ui and "stopSelf" not in ui
    svc = _code_only(_kt("CaptureService.kt"))
    assert "stopService" not in svc  # service stops itself, never via intent
    assert svc.count("stopSelf()") == 2  # loop finally + regrantAndStop
    overlay = _code_only(_kt("OverlayController.kt"))
    assert "stopService" not in overlay  # toggle routes via BotUiState.stop


# ------------------------------------------------------------------ TZ

def test_statistics_today_uses_local_start_of_day():
    src = _kt("ui/Pages3.kt")
    assert "Calendar.getInstance(TimeZone.getDefault())" in src
    code = "\n".join(re.sub(r"//.*$", "", ln) for ln in src.splitlines())
    assert "% 86400" not in code.split("val dayStart")[0].split("summarize")[-1]  # UTC math gone
    assert "dayStart" in src
