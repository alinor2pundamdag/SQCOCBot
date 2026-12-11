"""Bot control state: running/paused/stopped + stop-after-current-step.

Mirrors the tray/overlay controls: closing the UI does not stop the bot;
Pause/Stop take effect at the next step boundary (a battle is never
interrupted mid-deploy except by an explicit End-battle).
"""
from __future__ import annotations

import enum


class ControlState(enum.Enum):
    STOPPED = "stopped"
    RUNNING = "running"
    PAUSED = "paused"


class BotControl:
    def __init__(self):
        self.state = ControlState.STOPPED
        self._stop_requested = False
        self._pause_requested = False
        self._end_battle_requested = False

    def start(self) -> None:
        self.state = ControlState.RUNNING
        self._stop_requested = False
        self._pause_requested = False
        self._end_battle_requested = False

    def request_pause(self) -> None:
        self._pause_requested = True

    def is_pause_requested(self) -> bool:
        """Peek without consuming: the driver loop parks on this before
        starting a turn (run_turn's start() would otherwise clear it)."""
        return self._pause_requested

    def request_stop(self) -> None:
        self._stop_requested = True

    def is_stop_requested(self) -> bool:
        """Peek without consuming: the driver loop's pause-park polls
        this so Stop requested while paused still exits the loop."""
        return self._stop_requested

    def request_end_battle(self) -> None:
        """Explicit End-battle (overlay/notification): stop after this step."""
        self._end_battle_requested = True

    def consume_end_battle(self) -> bool:
        v = self._end_battle_requested
        self._end_battle_requested = False
        return v

    def at_step_boundary(self) -> bool:
        """True when the turn loop may continue to the next step."""
        if self._stop_requested:
            self.state = ControlState.STOPPED
            return False
        if self._pause_requested:
            self.state = ControlState.PAUSED
            return False
        return self.state is ControlState.RUNNING

    def resume(self) -> None:
        self._pause_requested = False
        if not self._stop_requested:
            self.state = ControlState.RUNNING

    def stop(self) -> None:
        self.state = ControlState.STOPPED
        self._stop_requested = True
