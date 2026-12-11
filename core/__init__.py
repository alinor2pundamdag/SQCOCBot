"""SQCOCBot core: template matcher, catalogs, bot loop."""
from .matcher import find_template, find_template_detailed, Match
from .catalog import Catalog
from .bot_loop import BotLoop, State
from .device import Device, MockDevice, wait_for_template

__all__ = ["find_template", "find_template_detailed", "Match",
           "Catalog", "BotLoop", "Device", "MockDevice", "State", "wait_for_template"]
