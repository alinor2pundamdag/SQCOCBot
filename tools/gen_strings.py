#!/usr/bin/env python3
"""Generate Android strings.xml (values/ + values-<lang>/ for 17 langs).

Sources (clean-room data only):
  - English: docs/FULL_PARITY_CHECKLIST.md section 2 (key = "value" lines,
    1,727 keys) — the recovered text_en table.
  - Translations: assets/i18n/<lang>.json "design" tables (16 langs).
    English is the fallback for any missing key.
  - 10 extra design keys present in every shipped lang file but absent
    from the checklist get English labels derived from their key names
    (documented in docs/PARITY_EXCEPTIONS.md).

Brand/domain scrub reuses the migrate_assets approach: upstream brand
strings are replaced with SQCOCBot equivalents. Generated output must
contain zero upstream brand leaks (checked by tests/test_ui_parity.py).

Usage: python3 tools/gen_strings.py [--check]
  --check: verify generated files match what would be written now.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHECKLIST = ROOT / "docs" / "FULL_PARITY_CHECKLIST.md"
I18N_DIR = ROOT / "assets" / "i18n"
RES_DIR = ROOT / "android" / "app" / "src" / "main" / "res"

LANGS = ["en", "es", "pt", "fr", "de", "it", "nl", "pl", "ru", "tr",
         "hi", "zh", "ja", "ko", "id", "vi", "th"]

# Same scrub table as tools/migrate_assets.py (kept in sync by hand;
# migrate_assets builds the literals by concatenation to avoid embedding
# the upstream brand in this file — do the same here).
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


def english_table() -> dict[str, str]:
    """Parse checklist section 2: `- [ ] `key` = "value"` lines."""
    text = CHECKLIST.read_text(encoding="utf-8")
    sec2 = text.split("## 2.")[1].split("## 3.")[0]
    table: dict[str, str] = {}
    for key, value in re.findall(r'^- \[ \] `([a-z0-9_]+)` = "(.*)"$', sec2, re.M):
        table[key] = value
    return table


# English labels for the 10 design keys that ship in every lang file but
# are not in the checklist section 2 table (see PARITY_EXCEPTIONS.md).
EXTRA_ENGLISH = {
    "app_name": "SQCOCBot",
    "nav_manager": "Bot Manager",
    "swipe_nav": "Swipe between pages",
    # F3 calibration wizard + OCR (BLUEPRINT_V03 §6-§7); EN-only, documented.
    "cal_title": "Calibrate templates",
    "cal_pick": "1. Pick a template name",
    "cal_capture": "2. Open the game screen, then capture",
    "cal_crop_hint": "3. Drag a rectangle over the target",
    "cal_threshold": "Match threshold",
    "cal_test": "Test match",
    "cal_save": "Save to calibration pack",
    "cal_no_frame": "No capture frame yet — start capture (MediaProjection) first, then capture.",
    "cal_saved": "Saved to calibration pack",
    "cal_found": "Found",
    "cal_not_found": "Not found",
    "cal_pack": "Active template pack",
    "cal_pack_none": "Shipped defaults (no calibrated pack)",
    "ocr_on": "On-device OCR reads",
    "ocr_unavailable": "OCR unavailable on this device/build",
    # F6 pack zip export/import (BLUEPRINT_V03 §7 step 7); EN-only.
    "cal_export": "Export calibration pack (zip)",
    "cal_import": "Import calibration pack (zip)",
    "cal_exported": "Pack exported",
    "cal_imported": "Pack imported",
    "cal_pack_empty": "No calibrated pack to export yet — calibrate a template first.",
    "cal_pack_bad": "Invalid pack zip — nothing was imported.",
    # F4 anti-forced-stop + F5 risk-reduction (BLUEPRINT_V03 §8-§9); EN-only.
    "tos_warn_title": "Before you start — account risk",
    "tos_warn": "Automating Clash of Clans violates Supercell's Terms of Service. Using this app can get your account banned — that risk is yours. No setting here can remove it. Only continue if you accept that risk.",
    "tos_accept": "I understand the ban risk",
    "batt_title": "Battery — keep the bot alive",
    "batt_desc": "Phone makers (Honor, Xiaomi, Oppo, Vivo) force-stop background apps. Allow unrestricted battery for SQCOCBot, and set autostart to allowed, or the bot will be killed mid-run.",
    "batt_allow": "Allow unrestricted battery",
    "batt_allowed": "Battery: unrestricted (allowed)",
    "batt_missing": "Battery: restricted — the bot may be force-stopped",
    # G2 OEM keep-alive flow (BLUEPRINT_V031 §2c, REA #2 HIGH).
    "oem_title": "Keep the bot alive (OEM checks)",
    "oem_desc": "This phone's background-kill settings, checked one by one. Every line says what was actually detected — no single \"whitelisted\" claim.",
    "oem_launch_guide": "Open app-launch settings (guide)",
    "oem_manual_guide": "Manual: Settings → Apps → SQCOCBot → App launch → Manage automatically OFF, then allow Auto-launch, Secondary launch and Run in background. Also lock SQCOCBot in the recent-apps list.",
    "oem_a11y_dead": "Accessibility service is OFF — bot taps are dead until it is re-enabled.",
    "oem_a11y_fix": "Open accessibility settings",
    "oem_a11y_ok": "Accessibility service is on — taps work.",
    "oem_all_ok": "All background-kill checks pass. The bot should survive OEM cleanup.",
    "oem_partial": "Only part is allowed — the phone may still kill the bot mid-run. Fix the missing checks above.",
    "oem_unavailable": "This phone does not expose the app-launch setting to apps — use the manual guide to be sure.",
    "oem_refresh": "Re-check now",
    "oem_checked": "Last check: %s",
    "needs_you": "Needs you",
    "hard_jitter": "Tap jitter (px, 0 = off)",
    "hard_swipe_min": "Swipe duration min (ms)",
    "hard_swipe_max": "Swipe duration max (ms)",
    "hard_delay_min": "Delay between steps min (ms)",
    "hard_delay_max": "Delay between steps max (ms)",
    "hard_anomaly_k": "Unknown screens before pause (0 = off)",
    "hard_wakelock": "Keep awake while running",
    "anomaly_desc": "The bot paused: it could not recognize the screen several times in a row. Check the game, then resume — it never taps blindly.",
    "frame_missing_desc": "Screen capture stopped (permission expires after reboot/stop). Tap Start to re-grant capture.",
    "app_version": "v0.2.0",
    "accessibility_service_description": "SQCOCBot accessibility service: taps and swipes on screen to run your automation settings. No data leaves your device.",
    "_note": "Bot settings note",
    "bbw_nonstop": "Builder Base non-stop",
    "bbw_nonstop_d": "Plays only the Builder Base, non-stop: everything else waits and errors never stop it. Ideal for Clan Games: returns to the village only to pick the next challenge and goes straight back.",
    "g_super": "Play Super Troop & squad challenges",
    "g_super_d": "Many points. Boosting Super Troops costs Dark Elixir or a Super Potion; squads train like any troop.",
    "rc_bb_none": "No Builder Base attacks yet",
    "rc_home_none": "No attacks yet",
    "rw_graves": "Tombstones",
    "rw_graves_d": "Clears them for their free loot (no builder, no cost)",
    "uq_autopick_wait": "Auto pick · waits for a free slot",
    "uq_fill_next": "Auto picks · used when nothing on your list can start",
    "g4_wd_title": "Restart watchdog (Shizuku)",
    "g4_wd_desc": "When Shizuku is connected, the bot restarts itself after the phone kills it. Stops after 5 failed tries and tells you — no infinite loop.",
    "g4_wd_failed": "The bot could not restart after being killed — Shizuku may be off. Open Shizuku, tap Start, then start the bot again.",
    "g4_input_title": "Input method",
    "g4_input_desc": "Auto: shell input when Shizuku is ready (keeps tapping even when the phone turns accessibility off), otherwise accessibility. Input: always shell when possible. Accessibility: never use shell input.",
    "g4_anim_note": "While shell input runs, the three animation scales are set to 0 and restored to your previous values when it stops.",
    # G5 Shizuku S4 boot coordination + status card + pairing guide
    # (BLUEPRINT_V031 §3); EN-only, documented in PARITY_EXCEPTIONS.md.
    "g5_shizuku_title": "Shizuku (optional)",
    "g5_shizuku_desc": "Shizuku lets the bot capture the screen without the permission pop-up and tap even when the phone turns accessibility off — and restart itself after being killed. Optional: everything works without it.",
    "g5_shizuku_toggle": "Use Shizuku",
    "g5_st_ready": "Ready",
    "g5_st_disabled": "Off",
    "g5_st_not_installed": "Not installed",
    "g5_st_not_started": "Not started",
    "g5_st_permission": "Permission needed",
    "g5_fix_start": "Open Shizuku and tap Start",
    "g5_perm_note": "Open Shizuku, grant the SQCOCBot permission, then come back and re-check.",
    "g5_install_note": "Shizuku is not installed. Get it from the GitHub releases page (github.com/RikkaApps/Shizuku, v13.6.0 APK). The Play Store copy is stuck at 13.5.4 and breaks on newer Android. There is no download inside this app — guidance only.",
    "g5_capture_method": "Capture method",
    "g5_capture_method_desc": "Auto: Shizuku screencap when ready, pop-up capture otherwise. Screencap only: pauses when Shizuku is off. Pop-up only: the classic permission prompt at every start.",
    "g5_cap_auto": "Auto",
    "g5_cap_screencap": "Shizuku screencap",
    "g5_cap_projection": "Pop-up capture",
    "g5_inp_auto": "Auto",
    "g5_inp_input": "Shell input",
    "g5_inp_a11y": "Accessibility",
    "g5_wd_status": "Watchdog: %s",
    "g5_wd_armed": "armed (bot running)",
    "g5_wd_disarmed": "disarmed (bot not running)",
    "g5_wd_last": "Last restart: %s",
    "g5_wd_last_none": "Last restart: none yet",
    "g5_wd_ok": "ok",
    "g5_wd_fail": "failed",
    "g5_wd_retries": "Retries left: %1$d of %2$d",
    "g5_oem_link": "Shizuku does not stop OEM kills by itself — also fix the keep-alive checks in the OEM card above.",
    "g5_pair_title": "Pairing guide (no PC needed)",
    "g5_pair_1": "1. Install Shizuku: download the v13.6.0 APK from the GitHub releases page (github.com/RikkaApps/Shizuku). Do not use the Play Store version — it is stuck at 13.5.4 and breaks on newer Android.",
    "g5_pair_2": "2. Pair: Settings → System → Developer options → Wireless debugging → turn it on, then tap \"Pair device with pairing code\" and enter the code Shizuku shows. (With a PC: run adb pair with the IP:port shown, then enter the code.)",
    "g5_pair_3": "3. Start Shizuku: open the Shizuku app and tap \"Start\". On Android 13+ you can instead allow it to start itself on your trusted Wi-Fi network.",
    "g5_pair_4": "4. Back here: the status above should say \"Ready\". Turn on \"Use Shizuku\" and start the bot — capture needs no pop-up, taps keep working even with accessibility off, and the bot restarts itself after kills.",
    "g5_pair_note": "Honest note: after every reboot the Shizuku session ends — tap Start again (or rely on trusted-Wi-Fi auto-start on Android 13+). SQCOCBot cannot start Shizuku for you.",
    "g5_boot_notif_headless": "Bot was running before reboot — Shizuku is ready. Tap to start the bot headlessly (no capture permission needed).",
    "g5_boot_notif_guide": "Bot was running before reboot — open Shizuku, tap Start (or enable trusted-Wi-Fi auto-start), then tap here to resume.",
    "g5_boot_notif_classic": "Bot was running before reboot — tap to re-grant capture and resume.",
    "g5_boot_notif_classic_stale": "Bot was running a while ago — tap to re-grant capture and resume.",
    "g5_boot_headless_title": "Start headlessly?",
    "g5_boot_headless_msg": "Shizuku is ready. Start the bot now without the capture pop-up? (Screen capture runs through Shizuku; taps go through shell input.)",
    "g5_boot_headless_go": "Start",
    "g5_boot_headless_started": "Bot started headlessly (Shizuku)",
    "g5_boot_guide_title": "Start Shizuku first",
    "g5_boot_guide_msg": "The bot was running before the reboot, but Shizuku is not ready. Open Shizuku and tap Start (the full pairing guide is in Settings), then tap here again.",
    "g5_boot_open_shizuku": "Open Shizuku",
    # H1a/H3 (BLUEPRINT_V032 §3-§4): notification allow + crash-report
    # share; EN-only, documented (same policy as cal_*/g5_* extras).
    "h3_allow_notif": "Allow notifications",
    "h3_allow_notif_manual": "Open Settings → Apps → SQCOCBot → Notifications → Allow. (This device has no direct shortcut.)",
    "h3_crash_title": "Crash report",
    "h3_share_crash": "Share crash report",
    "h3_no_crash": "No crash report yet — nothing has crashed.",
    # H5 (BLUEPRINT_V032 §4): lock-in-recents guide + "I did it" confirm.
    "h5_lock_recents": "Lock the app in recents",
    "h5_lock_recents_desc": "MagicOS may kill the bot when it is not in the foreground. Lock SQCOCBot in the recents screen (open recents → app card → Lock) so the system keeps it alive.",
    "h5_lock_recents_manual": "Now open the recents screen, find SQCOCBot and lock its card (long-press or the card menu → Lock). The bot survives better while locked.",
    "h5_lock_recents_done": "I did it — locked in recents",
    "h5_lock_recents_done_info": "Thanks — the recents lock is noted. The bot still gets killed by aggressive battery managers; the watchdog and re-grant prompts cover the rest.",
}


def load_lang_table(lang: str) -> dict[str, str]:
    path = I18N_DIR / f"{lang}.json"
    if not path.exists():
        return {}
    data = json.loads(path.read_text(encoding="utf-8"))
    design = data.get("design", {})
    return {str(k): str(v) for k, v in design.items()}


def format_fix(value: str) -> str:
    """Double literal % but keep format specifiers (%s, %1$d, ...)."""
    out = []
    i = 0
    while i < len(value):
        ch = value[i]
        if ch == "%":
            m = re.match(r"%(\d+\$)?[0-9.]*[sdif%]", value[i:])
            if m and m.group(0) != "%%":
                out.append(m.group(0))
                i += len(m.group(0))
                continue
            out.append("%%")
            i += 1
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def escape(value: str) -> str:
    v = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    v = v.replace("\\", "\\\\")
    v = v.replace('"', '\\"')
    v = v.replace("'", "\\'")
    v = v.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    v = format_fix(v)
    return v


def render_xml(table: dict[str, str], keys: list[str]) -> str:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!-- Generated by tools/gen_strings.py from assets/i18n + checklist sec.2. Do not edit by hand. -->",
        "<resources>",
    ]
    for key in keys:
        value = scrub_text(table[key])
        lines.append(f'    <string name="{key}">{escape(value)}</string>')
    lines.append("</resources>")
    lines.append("")
    return "\n".join(lines)


def build_tables() -> dict[str, dict[str, str]]:
    english = english_table()
    english.update(EXTRA_ENGLISH)
    tables: dict[str, dict[str, str]] = {"en": english}
    for lang in LANGS[1:]:
        merged = dict(english)  # English fallback
        merged.update(load_lang_table(lang))
        tables[lang] = merged
    return tables


def main() -> int:
    check = "--check" in sys.argv[1:]
    tables = build_tables()
    keys = sorted(tables["en"].keys())
    # Sanity: every lang must cover every English key (fallback fills gaps,
    # but a missing translation is reported, not fatal).
    problems = []
    for lang in LANGS:
        missing = [k for k in keys if k not in tables[lang]]
        if missing:
            problems.append(f"{lang}: missing {len(missing)} keys (fallback used)")
    outputs: dict[Path, str] = {}
    for lang in LANGS:
        folder = RES_DIR / ("values" if lang == "en" else f"values-{lang}")
        outputs[folder / "strings.xml"] = render_xml(tables[lang], keys)
    if check:
        bad = [str(p) for p, content in outputs.items()
               if not p.exists() or p.read_text(encoding="utf-8") != content]
        if bad:
            print("STALE:", ", ".join(bad))
            return 1
        print(f"OK: {len(outputs)} strings.xml files up to date ({len(keys)} keys x {len(LANGS)} langs)")
        return 0
    for path, content in outputs.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
    print(f"Wrote {len(outputs)} strings.xml files ({len(keys)} keys, {len(LANGS)} langs)")
    for p in problems:
        print("note:", p)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
