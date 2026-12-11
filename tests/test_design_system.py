"""F1 design-system gate (BLUEPRINT_V03 §2 / DESIGN_AUDIT §1).

Asserts the shipped Android resources match the recovered design tokens
exactly: 3 themes x 14 values, status/resource/stop colors, fonts wired,
component drawables present, generated vector icons present, launcher
icon densities present, and no upstream brand leak in shipped resources.
"""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "android" / "app" / "src" / "main" / "res"

# DESIGN_AUDIT §1.1 table (positional contract; 14th key name inferred).
EXPECTED_THEMES = {
    "gold": {
        "bg": "#0d0b08", "bg2": "#110e0a", "panel": "#17130d", "panel2": "#211a11",
        "border": "#3a2e1c", "accent": "#f2b632", "accent2": "#ffd36b",
        "deep": "#a3700e", "shadow": "#5e3f06", "text": "#f6ecd8",
        "muted": "#bba98a", "hover": "#2a1b02", "sel": "#2a2116", "extra": "#2e2412",
    },
    "blue": {
        "bg": "#080c15", "bg2": "#0a101c", "panel": "#0f1726", "panel2": "#152138",
        "border": "#22324f", "accent": "#3d9bff", "accent2": "#8fcbff",
        "deep": "#1b5bb5", "shadow": "#0c2f63", "text": "#e7effd",
        "muted": "#a2b3cf", "hover": "#03142b", "sel": "#1a2944", "extra": "#16294a",
    },
    "red": {
        "bg": "#110809", "bg2": "#150a0c", "panel": "#1b0f11", "panel2": "#271518",
        "border": "#45232a", "accent": "#ff4d5e", "accent2": "#ff9ca6",
        "deep": "#b01f2e", "shadow": "#5f0c15", "text": "#fcebed",
        "muted": "#cba4a9", "hover": "#2b0408", "sel": "#33191d", "extra": "#3a1519",
    },
}
ROLES = ["bg", "bg2", "panel", "panel2", "border", "accent", "accent2", "deep",
         "shadow", "text", "muted", "hover", "sel", "extra"]

EXPECTED_STATUS = {
    "sq_ok": "#43d17f", "sq_ok_text": "#7ff0b0",
    "sq_warn": "#f5a623", "sq_warn_text": "#ffc970",
    "sq_bad": "#e5484d", "sq_bad_text": "#ff9a9a",
    "sq_info": "#9cc3ff",
    "sq_badge_ok_bg": "#1f43d17f", "sq_badge_ok_border": "#5943d17f",
    "sq_badge_warn_bg": "#1ff5a623", "sq_badge_warn_border": "#59f5a623",
    "sq_badge_bad_bg": "#24e5484d", "sq_badge_bad_border": "#66e5484d",
    "sq_badge_info_bg": "#246eaaFF", "sq_badge_info_border": "#596eaaFF",
    "sq_card_ok_border": "#2f6b49", "sq_card_warn_border": "#7a5a1e",
    "sq_card_bad_border": "#7a2c30",
    "sq_inset_base": "#38000000", "sq_inset_warn": "#12f5a623",
    "sq_inset_bad": "#12e5484d",
    "sq_res_gold": "#f5c542", "sq_res_elixir": "#c45cf0", "sq_res_dark": "#6d5bd0",
    "sq_res_bb_gold": "#e8b23c", "sq_res_bb_elixir": "#5fd0ff", "sq_res_plus": "#43d17f",
    "sq_stop_top": "#ff8f8f", "sq_stop_mid": "#e5484d", "sq_stop_bottom": "#a3242a",
    "sq_stop_border": "#a3242a", "sq_stop_bottom_border": "#6d1418",
    "sq_stop_hover_top": "#ffa3a3", "sq_stop_hover_mid": "#ef5a5f",
    "sq_stop_hover_bottom": "#b52b31",
    "sq_radial_top": "#8fd0ff", "sq_radial_bottom": "#1f6fd1",
    "sq_radial_border": "#cfe9ff",
    "sq_icon_bg": "#3E2464",
}

COMPONENT_DRAWABLES = [
    "bg_card", "bg_card_ok", "bg_card_warn", "bg_card_bad", "bg_card_accent",
    "bg_inset", "bg_inset_warn", "bg_inset_bad",
    "bg_badge_ok", "bg_badge_warn", "bg_badge_bad", "bg_badge_info", "bg_badge_accent",
    "bg_chip", "bg_chip_bad",
    "bg_seg_frame", "bg_seg_btn_selector",
    "bg_toggle_track", "bg_toggle_thumb",
    "bg_toast", "bg_toast_ok", "bg_toast_warn", "bg_toast_bad",
    "bg_stat_tile", "bg_progress_bar", "bg_resource_track",
    "bg_btn_primary_selector", "bg_btn_stop_selector", "bg_btn_ghost", "bg_btn_big",
    "bg_input_selector", "bg_nav_item_selector", "bg_topbar", "bg_radial_chip",
]

NAV_ICONS = [
    "ic_i_dash", "ic_i_vill", "ic_i_sword", "ic_i_hammer", "ic_i_users",
    "ic_i_castle", "ic_i_up", "ic_i_gift", "ic_i_rec", "ic_i_chart",
    "ic_i_chip", "ic_i_list", "ic_i_gear", "ic_i_window", "ic_i_bolt",
    "ic_i_play", "ic_c_play", "ic_c_pause", "ic_c_stop",
]


def _colors():
    tree = ET.parse(RES / "values" / "colors.xml")
    return {el.get("name"): (el.text or "").strip()
            for el in tree.getroot().iter("color")}


def _styles():
    tree = ET.parse(RES / "values" / "themes.xml")
    out = {}
    for st in tree.getroot().iter("style"):
        items = {it.get("name"): (it.text or "").strip()
                 for it in st.iter("item")}
        out[st.get("name")] = items
    return out


def test_theme_color_values_match_audit():
    colors = _colors()
    for theme, vals in EXPECTED_THEMES.items():
        for role in ROLES:
            name = f"sq_{theme}_{role}"
            assert name in colors, f"missing color {name}"
            assert colors[name].lower() == vals[role].lower(), (
                f"{name}: {colors[name]} != audit {vals[role]}")


def test_status_resource_stop_colors_match_audit():
    colors = _colors()
    for name, expected in EXPECTED_STATUS.items():
        assert name in colors, f"missing color {name}"
        assert colors[name].lower() == expected.lower(), (
            f"{name}: {colors[name]} != {expected}")


def test_themes_wire_all_14_attrs():
    styles = _styles()
    for theme, style_name in (("gold", "Theme.SQCOCBot.Gold"),
                              ("blue", "Theme.SQCOCBot.Blue"),
                              ("red", "Theme.SQCOCBot.Red")):
        assert style_name in styles, f"missing style {style_name}"
        items = styles[style_name]
        for role in ROLES:
            attr = "sq" + role[0].upper() + role[1:]
            assert items.get(attr) == f"@color/sq_{theme}_{role}", (
                f"{style_name}.{attr} = {items.get(attr)}")


def test_attrs_declared():
    tree = ET.parse(RES / "values" / "attrs.xml")
    names = {el.get("name") for el in tree.getroot().iter("attr")}
    for role in ROLES:
        assert "sq" + role[0].upper() + role[1:] in names


def test_fonts_wired():
    # F2: lilita family xml renamed lilita_one_family (basename collided
    # with lilita_one.ttf self-reference); nunito keeps its name.
    assert (RES / "font" / "lilita_one_family.xml").is_file()
    assert (RES / "font" / "lilita_one.ttf").is_file()
    assert (RES / "font" / "lilita_one.ttf").stat().st_size > 1000
    assert (RES / "font" / "nunito_family.xml").is_file()
    assert (RES / "font" / "nunito.ttf").is_file()
    assert (RES / "font" / "nunito.ttf").stat().st_size > 1000
    themes = (RES / "values" / "themes.xml").read_text(encoding="utf-8")
    assert "@font/nunito_family" in themes
    styles = (RES / "values" / "styles.xml").read_text(encoding="utf-8")
    assert "@font/lilita_one_family" in styles and "@font/nunito_family" in styles


def test_component_drawables_exist_and_parse():
    for name in COMPONENT_DRAWABLES:
        p = RES / "drawable" / f"{name}.xml"
        assert p.is_file(), f"component drawable {name} missing"
        ET.parse(p)  # must be well-formed XML


def test_icons_generated():
    for name in NAV_ICONS:
        p = RES / "drawable" / f"{name}.xml"
        assert p.is_file(), f"nav/action icon {name} missing"
        ET.parse(p)
    generated = list((RES / "drawable").glob("ic_*.xml"))
    assert len(generated) >= 50, f"only {len(generated)} vector icons generated"


def test_launcher_icon_densities():
    for dens in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        for base in ("ic_launcher", "ic_launcher_round",
                     "ic_launcher_foreground", "ic_launcher_background"):
            assert (RES / f"mipmap-{dens}" / f"{base}.png").is_file(), (
                f"mipmap-{dens}/{base}.png missing")
    for name in ("ic_launcher", "ic_launcher_round"):
        assert (RES / "mipmap-anydpi-v26" / f"{name}.xml").is_file()
        assert (RES / "mipmap-anydpi-v33" / f"{name}.xml").is_file()
    manifest = (ROOT / "android" / "app" / "src" / "main"
                / "AndroidManifest.xml").read_text(encoding="utf-8")
    assert 'android:icon="@mipmap/ic_launcher"' in manifest
    assert 'android:roundIcon="@mipmap/ic_launcher_round"' in manifest


def test_theme_switching_wired():
    main = (ROOT / "android" / "app" / "src" / "main" / "java" / "com"
            / "sqcocbot" / "app" / "MainActivity.kt").read_text(encoding="utf-8")
    assert "ThemeManager.applyTheme(this)" in main
    # applyTheme must run before super.onCreate
    assert main.index("ThemeManager.applyTheme(this)") < main.index("super.onCreate")
    mgr = (ROOT / "android" / "app" / "src" / "main" / "java" / "com"
           / "sqcocbot" / "app" / "ThemeManager.kt").read_text(encoding="utf-8")
    assert "prefs" in mgr and "recreate" in mgr
    uic = (ROOT / "android" / "app" / "src" / "main" / "java" / "com"
           / "sqcocbot" / "app" / "ui" / "UiCommon.kt").read_text(encoding="utf-8")
    assert "recreateIfChanged" in uic


def test_no_upstream_brand_leak_in_shipped_resources():
    bad = re.compile(r"simplicitybot", re.IGNORECASE)
    hits = []
    for p in RES.rglob("*"):
        if p.is_file() and p.suffix in (".xml", ".kt"):
            if bad.search(p.read_text(encoding="utf-8", errors="ignore")):
                hits.append(str(p.relative_to(ROOT)))
    assert not hits, f"upstream brand leak in: {hits}"
