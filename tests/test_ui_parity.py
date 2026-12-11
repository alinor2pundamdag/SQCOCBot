"""Phase C UI parity tests (checklist sec.1 + sec.2 -> android/).

- Every sec.2 text key exists in values/strings.xml (en) and PageTexts.kt.
- strings.xml generated for all 17 langs, valid XML, English fallback.
- Every sec.1 schema key bound to a UI control (audit logic).
- No upstream brand leak in android/ (docs exempt).
- gen_strings --check passes (generated files are current).
"""
from __future__ import annotations

import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
ANDROID = ROOT / "android"
RES = ANDROID / "app/src/main/res"
UI_DIR = ANDROID / "app/src/main/java/com/sqcocbot/app/ui"
LANGS = ["en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
         "hi", "zh", "ja", "ko", "id", "vi", "th"]


def sec2_keys() -> list[str]:
    text = (ROOT / "docs/FULL_PARITY_CHECKLIST.md").read_text(encoding="utf-8")
    sec2 = text.split("## 2.")[1].split("## 3.")[0]
    return re.findall(r"^- \[ \] `([a-z0-9_]+)` =", sec2, re.M)


def strings_names(lang: str) -> set[str]:
    folder = RES / ("values" if lang == "en" else f"values-{lang}")
    tree = ET.parse(folder / "strings.xml")
    return {e.get("name") for e in tree.getroot()}


def test_all_17_langs_generated():
    for lang in LANGS:
        folder = RES / ("values" if lang == "en" else f"values-{lang}")
        assert (folder / "strings.xml").exists(), f"missing strings.xml for {lang}"


def test_sec2_keys_in_english_strings():
    defined = strings_names("en")
    missing = [k for k in sec2_keys() if k not in defined]
    assert missing == [], f"missing in values/strings.xml: {missing[:10]}"


def test_sec2_keys_in_every_lang():
    keys = set(sec2_keys())
    for lang in LANGS:
        defined = strings_names(lang)
        missing = keys - defined
        assert not missing, f"{lang} missing {sorted(missing)[:5]}"


def test_sec2_keys_in_page_texts():
    page_texts = (UI_DIR / "PageTexts.kt").read_text(encoding="utf-8")
    paged = set(re.findall(r"R\.string\.([a-z0-9_]+)", page_texts))
    missing = [k for k in sec2_keys() if k not in paged]
    assert missing == [], f"missing in PageTexts.kt: {missing[:10]}"


def test_no_brand_leak_in_android():
    leak = "simplicity" + "bot"
    offenders = []
    for path in ANDROID.rglob("*"):
        if path.is_file() and path.suffix in (".kt", ".xml", ".kts", ".json"):
            if leak in path.read_text(encoding="utf-8", errors="ignore").lower():
                offenders.append(str(path.relative_to(ROOT)))
    assert offenders == [], f"brand leak in: {offenders}"


def test_audit_parity_zero_unmapped():
    proc = subprocess.run(
        [sys.executable, str(ROOT / "tools/audit_parity.py")],
        capture_output=True, text=True, timeout=120,
    )
    assert proc.returncode == 0, proc.stdout + proc.stderr
    assert "UNMAPPED TOTAL: 0" in proc.stdout


def test_gen_strings_check():
    proc = subprocess.run(
        [sys.executable, str(ROOT / "tools/gen_strings.py"), "--check"],
        capture_output=True, text=True, timeout=120,
    )
    assert proc.returncode == 0, proc.stdout + proc.stderr


def test_every_page_fragment_exists():
    expected = {
        "DashboardFragment", "MultiVillageFragment", "HomeAttackFragment",
        "BuilderBaseFragment", "ClanFragment", "CapitalFragment",
        "UpgradesFragment", "RewardsFragment", "CreateAttackFragment",
        "StatisticsFragment", "EmulatorFragment", "ActivityLogFragment",
        "SettingsFragment", "BotManagerFragment", "OnboardingFragment",
    }
    text = ""
    for path in UI_DIR.glob("*.kt"):
        text += path.read_text(encoding="utf-8")
    for cls in expected:
        assert f"class {cls}" in text, f"missing fragment {cls}"


def test_main_activity_hosts_pages():
    main = (ANDROID / "app/src/main/java/com/sqcocbot/app/MainActivity.kt").read_text(encoding="utf-8")
    for frag in ["DashboardFragment", "MultiVillageFragment", "HomeAttackFragment",
                 "BuilderBaseFragment", "ClanFragment", "CapitalFragment",
                 "UpgradesFragment", "RewardsFragment", "CreateAttackFragment",
                 "StatisticsFragment", "EmulatorFragment", "ActivityLogFragment",
                 "SettingsFragment"]:
        assert frag in main, f"MainActivity does not host {frag}"


def test_no_comment_nesting_traps():
    """Kotlin block comments nest: a glob like core/features/*.py inside
    a KDoc swallows the file (Phase B bug). Guard every UI file by
    scanning block-comment depth outside string literals."""
    for path in ANDROID.rglob("*.kt"):
        text = path.read_text(encoding="utf-8")
        stripped = re.sub(r'"(?:\\.|[^"\\])*"', '""', text)
        depth = 0
        i = 0
        while i < len(stripped) - 1:
            pair = stripped[i:i + 2]
            if pair == "/*":
                depth += 1
                i += 2
            elif pair == "*/":
                depth -= 1
                assert depth >= 0, f"{path.name}: stray */ at offset {i}"
                i += 2
            else:
                i += 1
        assert depth == 0, f"{path.name}: unbalanced block comments (depth {depth})"
        assert "/*.py" not in text and "/*.kt" not in text


@pytest.mark.parametrize("page", [
    "dashboard", "multivillage", "homeattack", "builderbase", "clan",
    "capital", "upgrades", "rewards", "createattack", "statistics",
    "emulator", "activitylog", "settings",
])
def test_page_text_counts(page):
    page_texts = (UI_DIR / "PageTexts.kt").read_text(encoding="utf-8")
    m = re.search(rf"val {page}: List<Int> = listOf\((.*?)\)", page_texts, re.S)
    assert m, f"PageTexts.{page} missing"
    assert len(re.findall(r"R\.string\.", m.group(1))) > 0
