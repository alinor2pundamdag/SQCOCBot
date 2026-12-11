"""RealStep registry (checklist §4): the 13 turn steps, in order.

HomeReady, Collect, Snacks, Request, Donate, Upgrades, Attacks, Capital,
CapitalGold, BuilderBase, Ranked, Villages, ClanGames.

Every step re-reads settings at its start (load_settings callback supplied
by the turn loop — no cross-step cache), is gated by its Phase A setting,
and is matcher-driven via templates loaded from assets/. Spending steps
default OFF in the schema.
"""
from __future__ import annotations

from .features import (BattleConditionsStep, BbUpgradesStep, BuilderBaseStep,
                       ClanGamesStep, CollectStep, ConnectionGuardStep,
                       CapitalGoldStep, CapitalRaidsStep, DonateStep,
                       EmulatorClaimsStep, ForgeStep, HelperHutStep,
                       HeroGearStep, HomeAttacksStep, HomeReadyStep,
                       LicenseIntegrityStep, MultiVillageStep, RankedStep,
                       RequestStep, RewardsStep, SnacksStep, StatsBookStep,
                       UpgradesStep, WatchdogStep, WorkersStep)
from .features._base import StepContext, StepResult

# The 13 RealSteps, in turn order (checklist §4).
REAL_STEPS = [
    HomeReadyStep, CollectStep, SnacksStep, RequestStep, DonateStep,
    UpgradesStep, HomeAttacksStep, CapitalRaidsStep, CapitalGoldStep,
    BuilderBaseStep, RankedStep, MultiVillageStep, ClanGamesStep,
]

# Support steps run around/inside the turn (checklist §3 B2/B3 groups).
SUPPORT_STEPS = [
    HelperHutStep, HeroGearStep, BattleConditionsStep, BbUpgradesStep,
    ForgeStep, RewardsStep, WatchdogStep, ConnectionGuardStep,
    EmulatorClaimsStep, StatsBookStep, LicenseIntegrityStep, WorkersStep,
]

STEP_NAMES = [s.name for s in REAL_STEPS]

SPENDING_STEPS = {"request", "donate", "upgrades", "hero_gear", "attacks",
                  "capital", "capital_gold", "forge", "bb_upgrades",
                  "helper_hut", "clan_games"}


def build_steps() -> list:
    """Fresh step instances in turn order (RealSteps first, then support)."""
    return [cls() for cls in REAL_STEPS] + [cls() for cls in SUPPORT_STEPS]


def load_settings(settings_store, village_profiles=None, account=None) -> dict:
    """Re-read every settings file and merge for the loaded village.

    Precedence: bot.json defaults < bot.json file < raw app prefs <
    per-village settings.json (raw). Called at every step start.
    """
    from .settings_map import merge_settings
    if settings_store is None:
        village = {}
        if village_profiles is not None and account:
            village = village_profiles.load_settings_raw(account)
        return merge_settings({}, None, village)
    all_ = settings_store.reload_all()
    raw_app = settings_store.load_raw("app")  # unset prefs don't stomp bot.json
    village = {}
    if village_profiles is not None and account:
        village = village_profiles.load_settings_raw(account)
    return merge_settings(all_["bot"], raw_app, village)


def make_context(device, settings: dict, templates: dict | None = None,
                 threshold: float = 0.8, account: str | None = None,
                 village_profiles=None, stats=None, checkpoint=None,
                 ocr=None, thresholds: dict | None = None,
                 ocr_rects: dict | None = None) -> StepContext:
    return StepContext(device=device, settings=settings,
                       templates=templates or {}, threshold=threshold,
                       account=account, village_profiles=village_profiles,
                       stats=stats, checkpoint=checkpoint, ocr=ocr,
                       thresholds=thresholds or {}, ocr_rects=ocr_rects or {})


def run_step(step, ctx: StepContext) -> StepResult:
    return step.execute(ctx)
