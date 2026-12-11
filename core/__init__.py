"""SQCOCBot core: template matcher, catalogs, bot loop."""
from .matcher import find_template, find_template_detailed, Match
from .catalog import Catalog
from .bot_loop import BotLoop, MockDevice, State

__all__ = ["find_template", "find_template_detailed", "Match",
           "Catalog", "BotLoop", "MockDevice", "State"]
