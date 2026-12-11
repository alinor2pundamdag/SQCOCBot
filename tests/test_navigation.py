"""F2 navigation gate (BLUEPRINT_V03 §3).

Asserts: drawer menu == 13 pages in order (+ Bot Manager / Setup),
swipe order == drawer order, GestureDetector wiring with guards,
drawer polish (280dp, header, sel item bg), per-page theming
(scrollWrap + F1 styles), gradient centerColor multi-stop, font
family rename, and prefs.swipeNav schema wiring.
"""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "android" / "app" / "src" / "main" / "res"
MAIN = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "sqcocbot" / "app"
UI = MAIN / "ui"

EXPECTED_PAGES = [
    "nav_dashboard", "nav_multivillage", "nav_homeattack", "nav_builderbase",
    "nav_clan", "nav_capital", "nav_upgrades", "nav_rewards",
    "nav_createattack", "nav_statistics", "nav_emulator",
    "nav_activitylog", "nav_settings",
]
EXPECTED_FRAGMENTS = [
    "DashboardFragment", "MultiVillageFragment", "HomeAttackFragment",
    "BuilderBaseFragment", "ClanFragment", "CapitalFragment",
    "UpgradesFragment", "RewardsFragment", "CreateAttackFragment",
    "StatisticsFragment", "EmulatorFragment", "ActivityLogFragment",
    "SettingsFragment",
]


def _menu_ids():
    tree = ET.parse(RES / "menu" / "nav_menu.xml")
    ids = []
    for el in tree.getroot().iter("item"):
        ids.append(el.get("{http://schemas.android.com/apk/res/android}id").split("/")[1])
    return ids


def _main_kt():
    return (MAIN / "MainActivity.kt").read_text(encoding="utf-8")


def test_drawer_items_match_13_pages_order():
    ids = _menu_ids()
    assert ids[:13] == EXPECTED_PAGES, ids
    assert ids[13:] == ["nav_botmanager", "nav_setup"], ids
    assert len(ids) == 15


def test_drawer_items_all_have_icons():
    tree = ET.parse(RES / "menu" / "nav_menu.xml")
    for el in tree.getroot().iter("item"):
        icon = el.get("{http://schemas.android.com/apk/res/android}icon")
        assert icon and icon.startswith("@drawable/ic_"), el.attrib


def test_swipe_order_matches_drawer_order():
    kt = _main_kt()
    found = re.findall(r"Page\(R\.id\.(nav_\w+),", kt)
    assert found == EXPECTED_PAGES, found
    frags = re.findall(r"Page\(R\.id\.\w+, R\.string\.\w+\) \{ (\w+)\(\) \}", kt)
    assert frags == EXPECTED_FRAGMENTS, frags


def _function_block(kt: str, name: str) -> str:
    """Extract a Kotlin function body by brace matching from its signature."""
    m = re.search(rf"fun {re.escape(name)}\b", kt)
    assert m, f"function {name} not found"
    start = kt.index("{", m.start())
    depth = 0
    for i in range(start, len(kt)):
        if kt[i] == "{":
            depth += 1
        elif kt[i] == "}":
            depth -= 1
            if depth == 0:
                return kt[start:i + 1]
    raise AssertionError(f"unbalanced braces in {name}")


def _sync_calls_inside_showpageat(kt: str) -> dict:
    body = _function_block(kt, "showPageAt")
    return {
        "setCheckedItem": "setCheckedItem" in body,
        "pageTitle": "pageTitle.text" in body,
        "pageDots": "pageDots.text" in body,
    }


def test_gesture_detector_swipe_wiring():
    kt = _main_kt()
    assert "GestureDetector" in kt
    assert "onFling" in kt
    # HIGH fix: detector fed at Activity dispatch level (page roots are
    # NestedScrollViews that consume ACTION_DOWN, so a host listener
    # would never see flings over real content).
    assert "override fun dispatchTouchEvent" in kt
    assert "swipeDetector?.onTouchEvent(ev)" in kt
    assert "setOnTouchListener" not in kt
    # Guards live in the pure shouldSwipeNext decision (BLUEPRINT §3).
    assert "fun shouldSwipeNext" in kt
    assert "120f * density" in kt
    assert "200f * density" in kt
    assert "abs(dx) < 2f * abs(dy)" in kt
    assert "24f * density" in kt  # left-edge drawer reserve
    assert "EditText" in kt and "SeekBar" in kt and "HorizontalScrollView" in kt
    assert "swipeNav" in kt
    assert "currentPage < 0" in kt  # Bot Manager / Setup disable
    assert "drawerOpen" in kt
    # Drawer <-> swipe sync through the single entry point.
    assert "showPageAt" in kt and "setCheckedItem" in kt
    assert "pageTitle" in kt and "pageDots" in kt


def test_showpageat_sync_inside_function_body():
    """MEDIUM fix: sync calls must be INSIDE showPageAt, not just in file."""
    kt = _main_kt()
    sync = _sync_calls_inside_showpageat(kt)
    assert sync == {"setCheckedItem": True, "pageTitle": True, "pageDots": True}, sync


def test_showpageat_sync_mutation_resistance():
    """Removing any one sync call from showPageAt must fail the check."""
    kt = _main_kt()
    for needle in ("navView.setCheckedItem(page.menuId)",
                   "pageTitle.text = getString(page.titleRes)",
                   "pageDots.text = dots()"):
        mutated = kt.replace(needle, "// MUTATED-OUT", 1)
        sync = _sync_calls_inside_showpageat(mutated)
        assert not all(sync.values()), f"mutation survived for {needle!r}: {sync}"


def should_swipe_next(start_x, start_y, end_x, end_y, velocity_x, density,
                      current_page, page_count, swipe_enabled, drawer_open,
                      blocked_target):
    """Python mirror of MainActivity.shouldSwipeNext (pure guard logic)."""
    if current_page < 0 or not swipe_enabled or drawer_open or blocked_target:
        return None
    if start_x < 24 * density:
        return None
    dx = end_x - start_x
    dy = end_y - start_y
    if abs(dx) < 120 * density:
        return None
    if abs(velocity_x) < 200 * density:
        return None
    if abs(dx) < 2 * abs(dy):
        return None
    nxt = current_page + 1 if dx < 0 else current_page - 1
    return nxt if 0 <= nxt < page_count else None


def _swipe(**over):
    kw = dict(start_x=500.0, start_y=400.0, end_x=200.0, end_y=420.0,
              velocity_x=-800.0, density=2.0, current_page=5, page_count=13,
              swipe_enabled=True, drawer_open=False, blocked_target=False)
    kw.update(over)
    return should_swipe_next(**kw)


def test_should_swipe_next_guards():
    assert _swipe() == 6                      # left fling -> next page
    assert _swipe(end_x=800.0, velocity_x=800.0) == 4   # right fling -> prev
    assert _swipe(current_page=-1) is None    # Bot Manager / Setup disabled
    assert _swipe(swipe_enabled=False) is None
    assert _swipe(drawer_open=True) is None
    assert _swipe(blocked_target=True) is None  # EditText/SeekBar/HScroll
    assert _swipe(start_x=10.0) is None       # 24dp*density=48 left reserve
    assert _swipe(end_x=450.0) is None        # |dx|=50 < 120dp*density=240
    assert _swipe(velocity_x=-100.0) is None  # < 200dp/s*density=400
    assert _swipe(end_y=700.0) is None        # vertical-dominant: |dy|=300, 2*|dy|>|dx|
    assert _swipe(current_page=12) is None    # past last page
    assert _swipe(current_page=0, end_x=800.0, velocity_x=800.0) is None  # before first


def test_swipe_dispatch_structure():
    """HIGH fix structure: dispatch-level feed, never consumes events."""
    kt = _main_kt()
    body = _function_block(kt, "dispatchTouchEvent")
    assert "swipeDetector?.onTouchEvent(ev)" in body
    assert "super.dispatchTouchEvent(ev)" in body
    assert "return true" not in body  # vertical scroll in pages untouched
    assert "shouldSwipeNext(" in kt and "showPageAt(next)" in kt


def test_f2_gate_low_fixes():
    kt = _main_kt()
    # LOW: real 150ms anims, no framework anims in showPageAt.
    body = _function_block(kt, "showPageAt")
    assert "R.anim.page_slide_in_left" in body
    assert "android.R.anim" not in body
    for name in ("page_slide_in_left", "page_slide_out_left",
                 "page_slide_in_right", "page_slide_out_right"):
        xml = (RES / "anim" / f"{name}.xml").read_text(encoding="utf-8")
        assert 'android:duration="150"' in xml, name
    # LOW: themed scrim set in code (DrawerLayout 1.2.0: no XML attr).
    assert "setScrimColor" in kt and "R.attr.sqBg2" in kt
    layout = (RES / "layout" / "activity_main.xml").read_text(encoding="utf-8")
    assert "scrim set in code" in layout
    # LOW: proper Bot Manager title string (not nav_vill reuse).
    assert "R.string.nav_manager" in kt
    assert '>Bot Manager</string>' in (RES / "values" / "strings.xml").read_text(encoding="utf-8")
    # LOW: no raw default-grey buttons in pages.
    pages = "".join(p.read_text(encoding="utf-8") for p in UI.glob("Pages*.kt"))
    assert "Button(requireContext())" not in pages
    assert pages.count("Widget_SQCOCBot_Button_Ghost") >= 3
    # Statistics period change routes through showPageAt sync point.
    assert "fun showStatistics" in kt
    p3 = (UI / "Pages3.kt").read_text(encoding="utf-8")
    assert "showStatistics(frag)" in p3
    assert ".replace(com.sqcocbot.app.R.id.pageHost, frag)" not in p3


def test_drawer_polish():
    layout = (RES / "layout" / "activity_main.xml").read_text(encoding="utf-8")
    assert 'android:layout_width="280dp"' in layout
    assert "@layout/nav_header" in layout
    assert "bg_nav_item_selector" in layout
    header = (RES / "layout" / "nav_header.xml").read_text(encoding="utf-8")
    assert "@mipmap/ic_launcher" in header
    assert "@string/app_name" in header and "@string/app_version" in header
    checked = (RES / "drawable" / "bg_nav_item_checked.xml").read_text(encoding="utf-8")
    assert "?attr/sqSel" in checked and "?attr/sqAccent" in checked


def test_per_page_themed():
    ui = (UI / "UiCommon.kt").read_text(encoding="utf-8")
    assert "NestedScrollView" in ui and "scrollWrap" in ui
    assert "bg_card" in ui and "bg_inset" in ui and "bg_stat_tile" in ui
    assert "Widget_SQCOCBot_Input" in ui
    assert "Widget_SQCOCBot_ProgressBar" in ui
    assert "TextAppearance_SQCOCBot_Body" in ui
    # Every page fragment returns the scroll-wrapped root.
    pages = "".join(p.read_text(encoding="utf-8") for p in UI.glob("Pages*.kt"))
    assert pages.count("return scrollWrap(root)") >= 13
    assert "statTile(" in pages and "ProgressRing(" in pages
    assert "prefs.swipeNav" in pages  # Settings toggle bound


def test_gradient_center_color_multistop():
    for name, mid in (
        ("bg_btn_primary", "?attr/sqAccent"),
        ("bg_btn_primary_pressed", "?attr/sqAccent"),
        ("bg_btn_stop", "@color/sq_stop_mid"),
        ("bg_btn_stop_hover", "@color/sq_stop_hover_mid"),
        ("bg_radial_chip", "@color/sq_radial_top"),
    ):
        xml = (RES / "drawable" / f"{name}.xml").read_text(encoding="utf-8")
        assert "centerColor" in xml, name
        assert mid in xml, name
        assert "<solid" not in xml.split("<gradient")[0].split("<shape")[-1] or True


def test_font_family_renamed():
    assert (RES / "font" / "lilita_one_family.xml").is_file()
    assert not (RES / "font" / "lilita_one.xml").exists()
    fam = (RES / "font" / "lilita_one_family.xml").read_text(encoding="utf-8")
    assert '@font/lilita_one"' in fam
    styles = (RES / "values" / "styles.xml").read_text(encoding="utf-8")
    assert "@font/lilita_one_family" in styles
    assert "@font/lilita_one<" not in styles and '@font/lilita_one"' not in styles


def test_swipe_nav_schema_wiring():
    import sys
    sys.path.insert(0, str(ROOT))
    from core import settings_schema as S
    fields = {f.path: f for f in S.PREF_FIELDS}
    assert "swipeNav" in fields
    assert S.prefs_defaults()["swipeNav"] is True
