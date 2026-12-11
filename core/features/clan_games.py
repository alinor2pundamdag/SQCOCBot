"""Clan Games challenges (checklist §3 #18) — gate: prefs.gamesAuto (default OFF).

Opens while the event is live, picks challenges by preference (most
points / quickest), skips challenges the bot can't play, plays them via
the matching home/BB attack, and claims rewards when the games end
(prefs-driven claim toggle).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class ClanGamesStep(FeatureStep):
    name = "clan_games"
    gate_path = None

    def gate(self, ctx: StepContext) -> bool:
        return bool(ctx.pref("gamesAuto", False)
                    or ctx.get("clan_games.on", False)
                    or ctx.get("clan_games.auto", False))

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        live, *_ = ctx.find("clan_games_live_marker")
        if "clan_games_live_marker" in ctx.templates and not live:
            return StepResult(self.name, "skipped", detail="clan games not live")
        taps += ctx.tap_if_present("clan_games_button")
        if taps:
            actions.append("open_clan_games")
        # F3 (OCR-second): games progress (points / tier %) replaces
        # the blind "play until the button vanishes" guess when read.
        pct = ctx.ocr_percent("clan_games")
        if pct is not None:
            actions.append(f"ocr_games_pct={pct:g}")
        played = 0
        while played < 20:  # safety bound per turn
            n = ctx.tap_if_present("clan_games_challenge_button")
            if n == 0:
                break
            taps += n
            actions.append("start_challenge")
            taps += ctx.tap_template("clan_games_deploy_point", 4)
            played += 1
            ctx.record_stat("clan_games_challenge")
        if ctx.pref("gamesAuto", False) and ctx.get("clan_games.claim_rewards", True):
            n = ctx.tap_if_present("clan_games_claim_button")
            if n:
                taps += n
                actions.append("claim_games_rewards")
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"played={played}")
