"""Home upgrades (checklist §3 #6) — gate: upgrades.on (default OFF, spending).

Starts up to upgrades.settings.max_per_run upgrades per run: opens the
Build menu, taps the first affordable "Upgrade" entry, confirms, repeats.
Never spends gems (no gem-confirm template is ever tapped here).
"""
from __future__ import annotations

from ._base import FeatureStep, StepContext, StepResult


class UpgradesStep(FeatureStep):
    name = "upgrades"
    gate_path = "upgrades.on"

    def run(self, ctx: StepContext) -> StepResult:
        actions: list[str] = []
        taps = 0
        max_per_run = int(ctx.get("upgrades.settings.max_per_run", 3) or 0)
        taps += ctx.tap_if_present("build_menu_button")
        if taps:
            actions.append("open_build_menu")
        # F3 (OCR-second): builders-free count + next timer from OCR
        # replace the old blind guess. No free builder -> no spend.
        pair = ctx.ocr_count_pair("builders")
        if pair is not None:
            actions.append(f"ocr_builders={pair[0]}/{pair[1]}")
            if pair[0] <= 0:
                return StepResult(self.name, "done", actions=actions, taps=taps,
                                  detail="no free builder (ocr)")
        timer = ctx.ocr_duration("upgrade_timer")
        if timer is not None:
            actions.append(f"ocr_timer_s={timer}")
        started = 0
        while started < max_per_run:
            n = ctx.tap_template("upgrade_button", 1)
            if n == 0:
                break
            taps += n
            c = ctx.tap_if_present("upgrade_confirm_button")
            taps += c
            started += 1
            actions.append("start_upgrade")
            ctx.record_stat("upgrade_started")
            if c == 0:
                break  # unconfirmed: stop, never blind-repeat a spend
        return StepResult(self.name, "done", actions=actions, taps=taps,
                          detail=f"started={started}")
