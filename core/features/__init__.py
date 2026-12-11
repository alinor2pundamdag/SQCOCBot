"""Feature steps (checklist §3, 26 groups). Each module is one group."""
from ._base import FeatureStep, StepContext, StepResult
from .home_ready import HomeReadyStep
from .collect import CollectStep
from .snacks import SnacksStep
from .request import RequestStep
from .donate import DonateStep
from .upgrades import UpgradesStep
from .helper_hut import HelperHutStep
from .hero_gear import HeroGearStep
from .home_attacks import HomeAttacksStep
from .ranked import RankedStep
from .attack_record import AttackPlan, AttackRecordStep, RecordingDevice
from .battle_conditions import BattleConditionsStep, should_end_battle
from .bb_attacks import BuilderBaseStep
from .bb_upgrades import BbUpgradesStep
from .capital_raids import CapitalRaidsStep
from .capital_gold import CapitalGoldStep
from .forge import ForgeStep
from .clan_games import ClanGamesStep
from .multi_village import MultiVillageStep, rotation_order
from .rewards import RewardsStep
from .watchdog import Watchdog, WatchdogStep
from .connection_guard import ConnectionGuardStep
from .emulator_claims import EmulatorClaimsStep, InstanceClaims
from .stats_book import StatsBook, StatsBookStep
from .license_integrity import LicenseIntegrityStep, check_key_format, verify_assets
from .workers import (ActionsWorker, NavigationWorker, PlannerWorker,
                      StateReaderWorker, WorkersStep)

__all__ = [
    "FeatureStep", "StepContext", "StepResult",
    "HomeReadyStep", "CollectStep", "SnacksStep", "RequestStep", "DonateStep",
    "UpgradesStep", "HelperHutStep", "HeroGearStep", "HomeAttacksStep",
    "RankedStep", "AttackPlan", "AttackRecordStep", "RecordingDevice",
    "BattleConditionsStep", "should_end_battle", "BuilderBaseStep",
    "BbUpgradesStep", "CapitalRaidsStep", "CapitalGoldStep", "ForgeStep",
    "ClanGamesStep", "MultiVillageStep", "rotation_order", "RewardsStep",
    "Watchdog", "WatchdogStep", "ConnectionGuardStep", "EmulatorClaimsStep",
    "InstanceClaims", "StatsBook", "StatsBookStep", "LicenseIntegrityStep",
    "check_key_format", "verify_assets", "ActionsWorker", "NavigationWorker",
    "PlannerWorker", "StateReaderWorker", "WorkersStep",
]
