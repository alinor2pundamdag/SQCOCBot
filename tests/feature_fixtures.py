"""Shared synthetic-screen fixtures for feature tests (Pillow-generated)."""
from __future__ import annotations

import numpy as np
from PIL import Image, ImageDraw

from core import settings_schema as S
from core.device import MockDevice
from core.settings_map import merge_settings

# name -> (x, y, w, h) patch boxes on a 400x320 synthetic screen
BOXES = {
    "home_village": (10, 10, 24, 18),
    "popup_close": (350, 10, 20, 16),
    "collector_gold": (40, 40, 24, 18),
    "collector_elixir": (80, 40, 24, 18),
    "snack_bite": (40, 80, 24, 18),
    "clan_castle": (40, 120, 24, 18),
    "request_button": (80, 120, 24, 18),
    "request_send_button": (120, 120, 24, 18),
    "remove_unneeded_button": (160, 120, 24, 18),
    "clan_chat_button": (40, 160, 24, 18),
    "donate_button": (80, 160, 24, 18),
    "gem_donate_button": (120, 160, 24, 18),
    "build_menu_button": (40, 200, 24, 18),
    "upgrade_button": (80, 200, 24, 18),
    "upgrade_confirm_button": (120, 200, 24, 18),
    "helper_hut_button": (160, 200, 24, 18),
    "apprentice_start_button": (200, 200, 24, 18),
    "hero_gear_button": (240, 200, 24, 18),
    "gear_swap_button": (280, 200, 24, 18),
    "gear_confirm_button": (320, 200, 24, 18),
    "battle_button": (40, 240, 24, 18),
    "find_match_button": (80, 240, 24, 18),
    "attack_button": (120, 240, 24, 18),
    "deploy_point_left": (160, 240, 24, 18),
    "deploy_point_right": (200, 240, 24, 18),
    "capital_button": (40, 280, 24, 18),
    "capital_attack_button": (80, 280, 24, 18),
    "capital_attacks_left_marker": (120, 280, 24, 18),
    "capital_deploy_point": (160, 280, 24, 18),
    "builder_boat_button": (200, 280, 24, 18),
    "bb_attack_button": (240, 280, 24, 18),
    "bb_deploy_point": (280, 280, 24, 18),
    "ranked_button": (320, 280, 24, 18),
    "ranked_attack_button": (360, 280, 24, 18),
    "clan_games_button": (10, 280, 24, 18),
    "clan_games_live_marker": (350, 240, 24, 18),
    "clan_games_challenge_button": (10, 240, 24, 18),
    "forge_button": (320, 240, 24, 18),
    "forge_claim_button": (360, 200, 24, 18),
    "daily_reward_button": (10, 200, 24, 18),
    "star_bonus_button": (350, 160, 24, 18),
    "shop_free_gift_button": (320, 160, 24, 18),
    "rate_never_button": (280, 160, 24, 18),
    "disconnect_dialog": (10, 160, 24, 18),
    "reconnect_button": (40, 160, 24, 18),
    "instance_claim_button": (360, 120, 24, 18),
    "bb_wall_button": (200, 120, 24, 18),
    "bb_wall_pay_gold": (240, 120, 24, 18),
    "bb_wall_pay_elixir": (280, 120, 24, 18),
    "bb_upgrade_button": (320, 120, 24, 18),
    "bb_upgrade_confirm_button": (360, 80, 24, 18),
    "capital_upgrade_button": (10, 80, 24, 18),
    "capital_upgrade_confirm_button": (50, 80, 24, 18),
    "capital_contribute_button": (90, 80, 24, 18),
    "capital_contribute_confirm_button": (130, 80, 24, 18),
    "clan_games_deploy_point": (380, 240, 24, 18),
    "collector_dark": (120, 40, 24, 18),
    "loot_cart": (160, 40, 24, 18),
    "castle_cake": (200, 40, 24, 18),
    "spell_button": (240, 40, 24, 18),
    "hero_ability_button": (280, 40, 24, 18),
    "bb_hero_ability_button": (320, 40, 24, 18),
    "lab_assistant_start_button": (160, 160, 24, 18),
    "capital_spell_button": (200, 160, 24, 18),
    "capital_fast_exit_button": (240, 160, 24, 18),
    "capital_hall_upgrade_button": (200, 120, 24, 18),
    "forge_craft_button": (240, 120, 24, 18),
    "forge_craft_confirm_button": (280, 120, 24, 18),
    "clan_games_claim_button": (320, 120, 24, 18),
    "end_battle_button": (170, 80, 24, 18),
    "fast_forward_button": (210, 80, 24, 18),
    "return_home_button": (250, 80, 24, 18),
    "army_ready_marker": (290, 80, 24, 18),
    "bb_army_ready_marker": (330, 80, 24, 18),
    "clock_tower_button": (370, 40, 24, 18),
    "grave_button": (10, 40, 24, 18),
    "treasure_hunt_button": (50, 40, 24, 18),
}


def make_screen(names):
    """Screen with the named patches drawn; returns (image, templates)."""
    rng = np.random.default_rng(7)
    base = rng.integers(0, 60, size=(320, 400), dtype=np.uint8)
    img = Image.fromarray(base, "L").convert("RGB")
    d = ImageDraw.Draw(img)
    templates = {}
    for i, name in enumerate(names):
        x, y, w, h = BOXES[name]
        # Unique random texture per patch: solid-color patches cross-match
        # each other under NCC; noise patches do not.
        prng = np.random.default_rng(1000 + i)
        patch = Image.fromarray(
            prng.integers(0, 256, size=(h, w, 3), dtype=np.uint8), "RGB")
        img.paste(patch, (x, y))
        templates[name] = patch.copy()
    return img, templates


def clearing_device(img, names):
    """MockDevice that erases a patch when its center is tapped (UI changed)."""
    dev = MockDevice(screen=img)

    def _erase(d, x, y):
        cur = d.screen.copy()
        dr = ImageDraw.Draw(cur)
        for name in names:
            bx, by, bw, bh = BOXES[name]
            if bx <= x < bx + bw and by <= y < by + bh:
                dr.rectangle([bx, by, bx + bw - 1, by + bh - 1], fill=(0, 0, 0))
        d.screen = cur

    dev.on_tap = _erase
    return dev


def eff(prefs=None, **bot_overrides):
    """Effective settings: bot defaults + dotted overrides + app prefs."""
    bot = S.bot_defaults()
    for path, value in bot_overrides.items():
        S.set_path(bot, path.replace("__", "."), value)
    app = {"prefs": dict(prefs or {})}
    return merge_settings(bot, app)
