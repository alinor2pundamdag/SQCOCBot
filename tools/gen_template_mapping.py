"""Generate assets/templates/mapping.json + templates/ override copies.

The shipped asset tree (assets/images/**, 976 webp / 941 unique basenames)
is a catalog tree (units/buildings/snacks/icons), NOT UI screenshots, so
logical step template names (TEMPLATE_NAMES, 97) almost never match an
asset basename (only clan_castle does). This tool maps every logical name
to the closest real asset:

  exact      basename == logical name
  synonym    curated known-synonym / normalized match (see SYNONYMS)
  proxy      closest real asset copied to templates/<name>.webp (documented
             in mapping.json "note"); the copy is a stand-in marker, NOT a
             screenshot of the in-game button — steps still verify via
             template matching, so a wrong proxy simply never matches.
  null       no asset exists and no honest proxy exists; loader logs +
             skips with the documented reason (steps treat as absent).

Re-run after asset changes:  python3 tools/gen_template_mapping.py
"""
from __future__ import annotations

import json
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IMAGES = ROOT / "assets" / "images"
TEMPLATES = ROOT / "assets" / "templates"
MAPPING_OUT = TEMPLATES / "mapping.json"
LOADER_KT = ROOT / "android/app/src/main/java/com/sqcocbot/app/TemplateLoader.kt"

# logical name -> (asset path relative to assets/, note)
SYNONYMS: dict[str, tuple[str, str]] = {
    "castle_cake": ("images/snacks/clan_castle_cake.webp",
                    "synonym: castle_cake is the Clan Castle Cake snack asset"),
    "collector_dark": ("images/buildings/hv_dark_elixir_drill.webp",
                       "synonym: dark-elixir collector building asset"),
    "collector_elixir": ("images/buildings/hv_elixir_collector.webp",
                         "synonym: elixir collector building asset"),
    "collector_gold": ("images/buildings/hv_gold_mine.webp",
                       "synonym: gold collector is the gold mine asset"),
    "loot_cart": ("images/snacks/loot_cart_lolly.webp",
                  "synonym: loot cart asset is the Loot Cart Lolly snack icon"),
    "snack_bake2": ("images/snacks/2x_battle_bake.webp",
                    "synonym: 2x Battle Bake snack asset"),
    "snack_bake3": ("images/snacks/3x_battle_bake.webp",
                    "synonym: 3x Battle Bake snack asset"),
    "snack_bake4": ("images/snacks/4x_battle_bake.webp",
                    "synonym: 4x Battle Bake snack asset"),
    "snack_bite": ("images/snacks/builder_bite.webp",
                   "synonym: Builder Bite snack asset"),
    "snack_cake": ("images/snacks/clan_castle_cake.webp",
                   "synonym: Clan Castle Cake snack asset"),
    "snack_contract": ("images/icons/target.webp",
                       "proxy: no Challenger Contract asset; target icon is closest"),
    "snack_lolly": ("images/snacks/loot_cart_lolly.webp",
                    "synonym: Loot Cart Lolly snack asset"),
    "snack_morsel": ("images/snacks/mighty_morsel.webp",
                     "synonym: Mighty Morsel snack asset"),
    "snack_pancakes": ("images/snacks/power_pancakes.webp",
                       "synonym: Power Pancakes snack asset"),
    "snack_slice": ("images/snacks/clan_castle_slice.webp",
                    "synonym: Clan Castle Slice snack asset"),
    "snack_soup": ("images/snacks/study_soup.webp",
                   "synonym: Study Soup snack asset"),
    "snack_star": ("images/snacks/star_bonus_snack.webp",
                   "synonym: Star Bonus Snack asset"),
    "snack_treat": ("images/snacks/training_treat.webp",
                    "synonym: Training Treat snack asset"),
    "bb_wall_button": ("images/buildings/bb_wall.webp",
                       "synonym: BB wall building asset"),
    "clock_tower_button": ("images/buildings/bb_clock_tower.webp",
                           "synonym: BB clock tower building asset"),
    "helper_hut_button": ("images/buildings/hv_helper_hut.webp",
                          "synonym: helper hut building asset"),
    "apprentice_start_button": ("images/units/apprentice-warden.webp",
                                "proxy: apprentice unit asset (no UI button asset)"),
    "lab_assistant_start_button": ("images/buildings/hv_laboratory.webp",
                                   "proxy: laboratory building asset (no UI button asset)"),
    "capital_button": ("images/icons/capital.webp",
                       "synonym: capital icon asset"),
    "clan_games_button": ("images/icons/games.webp",
                          "synonym: clan games icon asset"),
    "attack_button": ("images/icons/attack.webp",
                      "synonym: attack icon asset"),
    "bb_attack_button": ("images/icons/attack.webp",
                         "proxy: attack icon asset (no BB-specific attack asset)"),
    "capital_attack_button": ("images/icons/attack.webp",
                              "proxy: attack icon asset (no capital-specific attack asset)"),
    "ranked_attack_button": ("images/icons/attack.webp",
                             "proxy: attack icon asset (no ranked-specific attack asset)"),
    "battle_button": ("images/icons/attack.webp",
                      "proxy: attack icon asset (no battle-button asset)"),
    "find_match_button": ("images/icons/target.webp",
                          "proxy: target icon asset (no find-match asset)"),
    "capital_spell_button": ("images/capital/spell-storage.webp",
                             "proxy: capital spell storage asset (no spell-button asset)"),
    "spell_button": ("images/icons/siege.webp",
                     "proxy: siege icon asset (no spell-button asset)"),
    "hero_ability_button": ("images/icons/pekka.webp",
                            "proxy: hero icon asset (no ability-button asset)"),
    "bb_hero_ability_button": ("images/icons/pekka.webp",
                               "proxy: hero icon asset (no BB ability-button asset)"),
    "hero_gear_button": ("images/gear/life-gem.webp",
                         "proxy: hero gear asset (no gear-button asset)"),
    "gear_swap_button": ("images/icons/swap.webp",
                         "synonym: swap icon asset"),
    "gear_confirm_button": ("images/icons/up.webp",
                            "proxy: up/confirm icon asset (no confirm-button asset)"),
    "upgrade_button": ("images/icons/up.webp",
                       "synonym: up icon asset"),
    "bb_upgrade_button": ("images/icons/up.webp",
                          "proxy: up icon asset (no BB upgrade-button asset)"),
    "capital_upgrade_button": ("images/icons/up.webp",
                               "proxy: up icon asset (no capital upgrade-button asset)"),
    "capital_hall_upgrade_button": ("images/buildings/cc_capital_hall.webp",
                                    "proxy: capital hall building asset"),
    "upgrade_confirm_button": ("images/icons/up.webp",
                               "proxy: up icon asset (no confirm-button asset)"),
    "bb_upgrade_confirm_button": ("images/icons/up.webp",
                                  "proxy: up icon asset (no BB confirm-button asset)"),
    "capital_upgrade_confirm_button": ("images/icons/up.webp",
                                       "proxy: up icon asset (no capital confirm-button asset)"),
    "forge_craft_confirm_button": ("images/icons/up.webp",
                                   "proxy: up icon asset (no forge confirm-button asset)"),
    "capital_contribute_confirm_button": ("images/icons/up.webp",
                                          "proxy: up icon asset (no contribute-confirm asset)"),
    "bb_wall_pay_gold": ("images/icons/gold.webp",
                         "synonym: gold resource icon asset"),
    "bb_wall_pay_elixir": ("images/icons/elixir.webp",
                           "synonym: elixir resource icon asset"),
    "capital_contribute_button": ("images/capital/capgold.webp",
                                  "proxy: capital gold asset (no contribute-button asset)"),
    "forge_button": ("images/icons/target.webp",
                     "proxy: target icon asset (no forge-button asset)"),
    "forge_claim_button": ("images/icons/target.webp",
                           "proxy: target icon asset (no forge-claim asset)"),
    "forge_craft_button": ("images/icons/target.webp",
                           "proxy: target icon asset (no forge-craft asset)"),
    "donate_button": ("images/clan_games/Home_Donate_Troops.webp",
                      "proxy: donate-troops challenge icon (no donate-button asset)"),
    "clan_chat_button": ("images/icons/castle.webp",
                         "proxy: castle icon asset (no chat-button asset)"),
    "request_button": ("images/icons/castle.webp",
                       "proxy: castle icon asset (no request-button asset)"),
    "request_send_button": ("images/icons/castle.webp",
                            "proxy: castle icon asset (no request-send asset)"),
    "remove_unneeded_button": ("images/icons/target.webp",
                               "proxy: target icon asset (no remove-button asset)"),
    "builder_boat_button": ("images/icons/target.webp",
                            "proxy: target icon asset (no boat-button asset)"),
    "build_menu_button": ("images/icons/target.webp",
                          "proxy: target icon asset (no build-menu asset)"),
    "bb_build_menu_button": ("images/icons/target.webp",
                             "proxy: target icon asset (no BB build-menu asset)"),
    "return_home_button": ("images/icons/play.webp",
                           "proxy: play icon asset (no return-home asset)"),
    "end_battle_button": ("images/icons/pause.webp",
                          "proxy: pause icon asset (no end-battle asset)"),
    "fast_forward_button": ("images/icons/play.webp",
                            "proxy: play icon asset (no fast-forward asset)"),
    "ranked_button": ("images/icons/trophy.webp",
                      "proxy: trophy icon asset (no ranked-button asset)"),
    "home_village": ("images/icons/logo.png",
                     "proxy: app logo asset (no home-village marker asset)"),
    "clan_castle": ("images/buildings/clan_castle.webp",
                    "exact: basename match"),
    "daily_reward_button": ("images/css/oi-ex-daily.webp",
                            "synonym: daily-reward icon asset"),
    "shop_free_gift_button": ("images/css/oi-ex-gift.webp",
                              "synonym: free-gift icon asset"),
    "treasure_hunt_button": ("images/css/oi-ex-treasure.webp",
                             "synonym: treasure icon asset"),
    "grave_button": ("images/css/oi-ex-grave.webp",
                     "synonym: grave icon asset"),
    "rate_never_button": ("images/css/oi-ex-rate.webp",
                          "synonym: rate-dialog icon asset"),
    "star_bonus_button": ("images/icons/s3.webp",
                          "proxy: 3-star icon asset (no star-bonus button asset)"),
    "popup_close": ("images/css/oi-ex-close.webp",
                    "synonym: close icon asset"),
    "disconnect_dialog": ("images/css/oi-ex-close.webp",
                          "proxy: close icon asset (no disconnect-dialog screenshot asset)"),
    "connection_lost_dialog": ("images/css/oi-ex-close.webp",
                               "proxy: close icon asset (no connection-lost screenshot asset)"),
    "other_device_dialog": ("images/css/oi-ex-close.webp",
                            "proxy: close icon asset (no other-device screenshot asset)"),
    "reconnect_button": ("images/icons/play.webp",
                         "proxy: play icon asset (no reconnect-button asset)"),
    "instance_claim_button": ("images/icons/memu.webp",
                              "proxy: emulator icon asset (no instance-claim asset)"),
    "instance_take_button": ("images/icons/memu.webp",
                             "proxy: emulator icon asset (no instance-take asset)"),
}

# No asset exists and no honest proxy exists: loader logs + skips.
NULLS: dict[str, str] = {
    "army_ready_marker": "no army-ready marker asset in catalog tree; step degrades to not-ready",
    "bb_army_ready_marker": "no BB army-ready marker asset in catalog tree; step degrades to not-ready",
    "bb_deploy_point": "deploy points are screen positions, not assets; step swipes fixed points",
    "builders_free_marker": "no builders-free marker asset in catalog tree; worker read degrades to unknown",
    "capital_attacks_left_marker": "no attacks-left marker asset in catalog tree; step degrades to unknown count",
    "capital_deploy_point": "deploy points are screen positions, not assets; step swipes fixed points",
    "capital_fast_exit_button": "no fast-exit button asset in catalog tree; step relies on back gesture",
    "clan_games_challenge_button": "no challenge-button asset in catalog tree; step skips challenge tap",
    "clan_games_claim_button": "no claim-button asset in catalog tree; step skips claim tap",
    "clan_games_deploy_point": "deploy points are screen positions, not assets; step swipes fixed points",
    "clan_games_live_marker": "no live marker asset in catalog tree; step degrades to not-live",
    "deploy_point_left": "deploy points are screen positions, not assets; step swipes fixed points",
    "deploy_point_right": "deploy points are screen positions, not assets; step swipes fixed points",
    "deploy_point_top": "deploy points are screen positions, not assets; step swipes fixed points",
    "star_bonus_claimed_marker": "no claimed marker asset in catalog tree; BB step degrades to unclaimed",
    "storages_almost_full_marker": "no storage marker asset in catalog tree; forge step degrades to not-full",
    "storages_full_marker": "no storage marker asset in catalog tree; worker read degrades to unknown",
}


def template_names() -> list[str]:
    src = LOADER_KT.read_text(encoding="utf-8")
    block = src.split("TEMPLATE_NAMES")[1]
    return re.findall(r'"([a-z0-9_]+)"', block)


def normalize(s: str) -> str:
    return re.sub(r"[^a-z0-9]", "", s.lower())


def main() -> int:
    names = template_names()
    basenames: dict[str, Path] = {}
    for p in sorted(IMAGES.rglob("*.webp")):
        basenames.setdefault(p.stem, p)
    for p in sorted(IMAGES.rglob("*.png")):
        basenames.setdefault(p.stem, p)
    norm_index: dict[str, str] = {}
    for stem in basenames:
        norm_index.setdefault(normalize(stem), stem)

    TEMPLATES.mkdir(parents=True, exist_ok=True)
    mapping: dict[str, dict] = {}
    resolved = 0
    for name in names:
        if name in NULLS:
            mapping[name] = {"asset": None, "kind": "null", "reason": NULLS[name]}
            continue
        if name in SYNONYMS:
            rel, note = SYNONYMS[name]
            kind = "exact" if note.startswith("exact") else (
                "synonym" if note.startswith("synonym") else "proxy")
        elif name in basenames:
            rel, note, kind = f"images/{basenames[name].relative_to(IMAGES).as_posix()}", "exact: basename match", "exact"
        elif normalize(name) in norm_index:
            stem = norm_index[normalize(name)]
            rel = f"images/{basenames[stem].relative_to(IMAGES).as_posix()}"
            note, kind = "fuzzy: normalized basename match", "fuzzy"
        else:
            mapping[name] = {"asset": None, "kind": "null",
                             "reason": "no asset or proxy assigned; add to SYNONYMS/NULLS in tools/gen_template_mapping.py"}
            continue
        src = ROOT / "assets" / rel
        if not src.exists():
            print(f"MISSING SOURCE for {name}: {rel}", file=sys.stderr)
            return 1
        # Copy the closest real asset to templates/<name>.<ext> so the
        # loader's override path resolves it even when the source tree
        # layout changes; mapping.json records the source of truth.
        dst = TEMPLATES / f"{name}{src.suffix}"
        shutil.copyfile(src, dst)
        mapping[name] = {"asset": f"templates/{dst.name}", "source": rel,
                         "kind": kind, "note": note}
        resolved += 1

    doc = {
        "version": 1,
        "generated_by": "tools/gen_template_mapping.py",
        "template_names_count": len(names),
        "resolved": resolved,
        "unresolved": len(names) - resolved,
        "mapping": mapping,
    }
    MAPPING_OUT.write_text(json.dumps(doc, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"wrote {MAPPING_OUT}: resolved {resolved}/{len(names)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
