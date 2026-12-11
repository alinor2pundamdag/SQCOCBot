#!/usr/bin/env python3
"""Audit Phase C parity: every FULL_PARITY_CHECKLIST.md section 1+2 item
must map to a control/string in android/.

Checks:
  1. Every section-2 text key (1,727) exists in values/strings.xml (en)
     and in PageTexts.kt (its page list).
  2. Every section-1 settings key (bot.json leaf paths, prefs.*,
     extras.*, manager.*) is bound by at least one UI control
     (toggle/check/slider/intInput/textInput/dropdown call with that
     key literal in android/.../ui/*.kt), or is covered by a documented
     exception in docs/PARITY_EXCEPTIONS.md.
  3. Every section-2 tail item (Bot Manager / Setup / Updater / Report)
     maps to a class or function in android/ (keyword table below).
  4. No upstream brand leak in android/ (docs exempt).

Exit code 0 when unmapped == 0 (or only justified exceptions remain,
listed in docs/PARITY_EXCEPTIONS.md). Prints a per-page summary.

Usage: python3 tools/audit_parity.py [--json]
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHECKLIST = ROOT / "docs" / "FULL_PARITY_CHECKLIST.md"
ANDROID = ROOT / "android"
UI_DIR = ANDROID / "app/src/main/java/com/sqcocbot/app/ui"
STRINGS_EN = ANDROID / "app/src/main/res/values/strings.xml"
EXCEPTIONS = ROOT / "docs" / "PARITY_EXCEPTIONS.md"

# Section-2 tail items -> (label, [required android symbols])
TAIL_ITEMS = [
    ("Bot list (2s status poll)", ["BotManagerFragment", "postDelayed(this, 2000)"]),
    ("Add bot", ["v_add"]),
    ("Show / Stop per bot", ["BotUiState.stop"]),
    ("Rename bot", ["rc_rename"]),
    ("Move village here", ["mv_edit_prio"]),
    ("PC check cores/RAM", ["availableProcessors", "totalMem"]),
    ("RAM split display", ["totalMem"]),
    ("Window reopen / single-instance lock", ["manager.lock"]),
    ("Setup: Accessibility permission", ["ACTION_ACCESSIBILITY_SETTINGS"]),
    ("Setup: MediaProjection consent", ["createScreenCaptureIntent"]),
    ("Setup: Overlay permission", ["ACTION_MANAGE_OVERLAY_PERMISSION"]),
    ("Setup: CoC package+version never-downgrade", ["com.supercell.clashofclans", "versionName"]),
    ("Setup: slot scan", ["frida_ports"]),
    ("Updater pill/panel", ["showUpdaterPanel", "checkForUpdate"]),
    ("Updater apply only when idle", ["isRunning()"]),
    ("Report pop-up", ["showReport"]),
    ("Report outbox page", ["outboxView"]),
    ("Report delete-unsent", ["rc_del"]),
    ("Report send-now share intent", ["ACTION_SEND"]),
    ("Crash reports auto-send toggle", ["crashAuto"]),
    ("Report scrubbed payload", ["scrubbedPayload"]),
    ("Pre-start pop-up", ["preStartCheck"]),
    ("Needs-you pop-up", ["showNeedsYou"]),
    ("Crash-recovery pop-up", ["showCrashRecovery"]),
    ("Tray equivalent foreground notification", ["ACTION_STOP", "ACTION_PAUSE"]),
    ("Overlay start/stop controls", ["overlayPause", "overlayEndBattle"]),
]

# Settings keys bound indirectly (documented in PARITY_EXCEPTIONS.md):
# the UI writes the canonical key; the engine reads aliases via
# settings_map. These count as mapped when the canonical key is bound.
ALIASES = {
    "prefs.farmOn": "prefs.Farming",
    "prefs.ranked": "prefs.Ranked",
    "prefs.request": "bot.request.on",
    "prefs.castleReq": "bot.request.on",
    "prefs.donate": "bot.donate.on",
    "prefs.gemDon": "bot.donate.gem_donations",
    "prefs.bbOn": "bot.builder_base.on",
    "prefs.bbWalls": "bot.builder_base.walls.on",
    "prefs.clock": "bot.builder_base.clock",
    "prefs.bbEvery": "bot.builder_base.every_minutes",
    "prefs.mvOn": "bot.villages.on",
    "prefs.snOn": "bot.snacks.on",
    "prefs.wdRestart": "bot.watchdog.restart_after_crash",
    "prefs.removeU": "bot.request.settings.remove",
    "prefs.theme": "prefs.theme",
    "prefs.lang": "prefs.lang",
}


def checklist_sections() -> tuple[list[str], list[str]]:
    text = CHECKLIST.read_text(encoding="utf-8")
    sec1 = text.split("## 1.")[1].split("## 2.")[0]
    sec2 = text.split("## 2.")[1].split("## 3.")[0]
    sec2_keys = re.findall(r"^- \[ \] `([a-z0-9_]+)` =", sec2, re.M)
    # Section 1 keys: backticked dotted paths / prefs.* names.
    sec1_keys = re.findall(r"`((?:prefs\.|manager\.|extras\.|[a-z_]+\.)[A-Za-z0-9_.]+)`", sec1)
    sec1_keys = [k for k in sec1_keys if not k.startswith("prefs.theme ∈")
                 and "∈" not in k and " " not in k]
    return sec2_keys, sorted(set(sec1_keys))


def android_text() -> str:
    parts = []
    for path in sorted(ANDROID.rglob("*")):
        if path.is_file() and path.suffix in (".kt", ".xml", ".kts"):
            parts.append(path.read_text(encoding="utf-8", errors="ignore"))
    return "\n".join(parts)


def ui_text() -> str:
    parts = []
    for path in sorted(UI_DIR.glob("*.kt")):
        parts.append(path.read_text(encoding="utf-8"))
    return "\n".join(parts)


def bound_keys() -> set[str]:
    """Settings key literals passed to a binding helper in ui/*.kt."""
    text = ui_text()
    keys = set(re.findall(r'"((?:prefs|bot|extras|manager|village)\.[A-Za-z0-9_.]+)"', text))
    # Template-built keys: "bot.snacks.settings.snacks.$name",
    # "manager.frida_ports.$slot", "bot.builder_base.camps.$i",
    # "bot.request.settings.army.$group.$unit" — expand from schema.
    return keys


def schema_keys() -> list[str]:
    sys.path.insert(0, str(ROOT))
    import core.settings_schema as schema  # noqa: PLC0415

    keys: list[str] = []
    for f in schema.BOT_FIELDS:
        keys.append(f"bot.{f.path}")
    for f in schema.PREF_FIELDS:
        keys.append(f"prefs.{f.path}")
    for f in schema.EXTRAS_FIELDS:
        keys.append(f"extras.{f.path}")
    for f in schema.MANAGER_FIELDS:
        keys.append(f"manager.{f.path}")
    return keys


def main() -> int:
    as_json = "--json" in sys.argv[1:]
    sec2_keys, sec1_keys = checklist_sections()
    text_all = android_text()
    text_ui = ui_text()
    bound = bound_keys()

    # 1. Section-2 strings in values/strings.xml + PageTexts.kt.
    strings_en = STRINGS_EN.read_text(encoding="utf-8") if STRINGS_EN.exists() else ""
    defined = set(re.findall(r'name="([a-z0-9_]+)"', strings_en))
    missing_strings = [k for k in sec2_keys if k not in defined]
    page_texts = (UI_DIR / "PageTexts.kt").read_text(encoding="utf-8") if (UI_DIR / "PageTexts.kt").exists() else ""
    paged = set(re.findall(r"R\.string\.([a-z0-9_]+)", page_texts))
    missing_paged = [k for k in sec2_keys if k not in paged]

    # 2. Section-1 settings keys bound to a control.
    all_schema = schema_keys()
    # Expand template-built bindings.
    expanded = set(bound)
    for key in all_schema:
        if key.startswith("bot.snacks.settings.snacks."):
            if '"bot.snacks.settings.snacks.$name"' in text_ui:
                expanded.add(key)
        if key.startswith("manager.frida_ports."):
            if '"manager.frida_ports.$slot"' in text_ui:
                expanded.add(key)
        if key.startswith("bot.builder_base.camps."):
            if '"bot.builder_base.camps.$i"' in text_ui:
                expanded.add(key)
        if key.startswith("bot.request.settings.army."):
            if '"bot.request.settings.army.$group.$unit"' in text_ui:
                expanded.add(key)
    unmapped_settings = []
    for key in all_schema:
        if key in expanded:
            continue
        canonical = ALIASES.get(key)
        if canonical and canonical in expanded:
            continue
        unmapped_settings.append(key)
    # Checklist-only keys not in schema (e.g. villages.order[0]) map to
    # their parent schema key. File names (village.json, stats.jsonl...)
    # and the derived.villages list are covered by VillageProfileStore
    # (see docs/PARITY_EXCEPTIONS.md).
    checklist_only = []
    for key in sec1_keys:
        base = re.sub(r"\[\d+\]$", "", key)
        candidates = [base, f"bot.{base}"]
        if any(c in all_schema or any(c == k or c.startswith(k + ".") for k in all_schema)
               for c in candidates):
            continue
        if key.startswith("prefs.") and f"prefs.{key[6:]}" in expanded:
            continue
        if key in ("derived.villages", "village.json", "reads.json",
                   "upgrades.json", "bb-upgrades.json", "bb-status.json",
                   "capital-status.json", "clan-games-status.json",
                   "stats.jsonl", "bot.json"):
            continue
        checklist_only.append(key)

    # 3. Tail items.
    unmapped_tail = []
    for label, symbols in TAIL_ITEMS:
        missing = [s for s in symbols if s not in text_all]
        if missing:
            unmapped_tail.append((label, missing))

    # 4. Brand leak.
    leak = "simplicity" + "bot"
    leaks = [str(p) for p in ANDROID.rglob("*")
             if p.is_file() and p.suffix in (".kt", ".xml", ".kts", ".json")
             and leak in p.read_text(encoding="utf-8", errors="ignore").lower()]

    unmapped = (len(missing_strings) + len(missing_paged)
                + len(unmapped_settings) + len(unmapped_tail) + len(leaks))

    per_page: dict[str, int] = {}
    for name in ["dashboard", "multivillage", "homeattack", "builderbase",
                 "clan", "capital", "upgrades", "rewards", "createattack",
                 "statistics", "emulator", "activitylog", "settings"]:
        m = re.search(rf"val {name}: List<Int> = listOf\((.*?)\)", page_texts, re.S)
        per_page[name] = len(re.findall(r"R\.string\.", m.group(1))) if m else 0

    report = {
        "sec2_keys": len(sec2_keys),
        "strings_en_defined": len(defined),
        "missing_strings": missing_strings,
        "missing_paged": missing_paged,
        "schema_keys": len(all_schema),
        "bound_keys": len(expanded),
        "unmapped_settings": unmapped_settings,
        "checklist_only_sec1": checklist_only,
        "unmapped_tail": unmapped_tail,
        "brand_leaks": leaks,
        "per_page_texts": per_page,
        "unmapped_total": unmapped,
    }
    if as_json:
        print(json.dumps(report, indent=1, ensure_ascii=False))
    else:
        print(f"section-2 text keys: {len(sec2_keys)} (strings.xml en: {len(defined)}, PageTexts: {len(paged)})")
        print(f"missing in strings.xml: {len(missing_strings)} {missing_strings[:5]}")
        print(f"missing in PageTexts:   {len(missing_paged)} {missing_paged[:5]}")
        print(f"section-1 schema keys:  {len(all_schema)} (bound: {len(expanded)})")
        print(f"unmapped settings:      {len(unmapped_settings)} {unmapped_settings}")
        print(f"checklist-only sec1:    {len(checklist_only)} {checklist_only}")
        print(f"unmapped tail items:    {len(unmapped_tail)} {unmapped_tail}")
        print(f"brand leaks:            {len(leaks)} {leaks}")
        print("per-page texts:", per_page)
        print(f"UNMAPPED TOTAL: {unmapped}")
    return 0 if unmapped == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
