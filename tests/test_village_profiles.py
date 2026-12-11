from core import settings_schema as S
from core.village_profiles import VillageProfiles


def test_ensure_creates_all_files(tmp_path):
    vp = VillageProfiles(tmp_path)
    d = vp.ensure("acc1", name="Village One", row=2, profile=3)
    for f in S.VILLAGE_FILES:
        assert (d / f).exists(), f
    assert vp.list_accounts() == ["acc1"]
    v = vp.load_village("acc1")
    assert v["name"] == "Village One" and v["row"] == 2 and v["profile"] == 3


def test_isolation_between_villages(tmp_path):
    vp = VillageProfiles(tmp_path)
    vp.ensure("a"); vp.ensure("b")
    sa = vp.load_settings("a"); sa["attacks"]["on"] = True
    vp.save_settings("a", sa)
    assert vp.load_settings("a")["attacks"]["on"] is True
    assert vp.load_settings("b")["attacks"]["on"] is False  # untouched


def test_settings_defaults_and_roundtrip(tmp_path):
    vp = VillageProfiles(tmp_path)
    vp.ensure("x")
    assert vp.load_settings("x") == S.bot_defaults()
    s = vp.load_settings("x"); s["builder_base"]["walls"]["to_level"] = 9
    vp.save_settings("x", s)
    assert vp.load_settings("x")["builder_base"]["walls"]["to_level"] == 9


def test_delete(tmp_path):
    vp = VillageProfiles(tmp_path)
    vp.ensure("gone")
    vp.delete("gone")
    assert vp.list_accounts() == []
