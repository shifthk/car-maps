"""One car running Car Maps: what it last reported, and the commands waiting for it."""

from __future__ import annotations

import asyncio
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime
import time
from typing import Any

from homeassistant.core import CALLBACK_TYPE, callback
from homeassistant.util import dt as dt_util

from .const import COMMAND_TTL, CONNECTED_WINDOW


@dataclass
class Location:
    """Where the car is."""

    latitude: float
    longitude: float
    accuracy: float = 0
    speed: float | None = None  # km/h
    heading: float | None = None  # degrees from north
    altitude: float | None = None  # metres


@dataclass
class Navigation:
    """The trip the car is guiding to, if any."""

    active: bool = False
    destination: str | None = None
    latitude: float | None = None
    longitude: float | None = None
    arrival: datetime | None = None
    distance: float | None = None  # km left
    duration: float | None = None  # minutes left
    next_instruction: str | None = None


@dataclass
class Command:
    """Something for the car to do, kept until the car says it has it."""

    id: int
    type: str
    data: dict[str, Any] = field(default_factory=dict)
    created: float = field(default_factory=time.monotonic)

    def as_json(self) -> dict[str, Any]:
        """The command as the app reads it."""
        return {"id": self.id, "type": self.type, **self.data}


def _float(value: Any) -> float | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if number == number else None  # drop NaN


class Car:
    """State and command queue for one config entry."""

    def __init__(self) -> None:
        """Start with nothing known."""
        self.location: Location | None = None
        self.navigation = Navigation()
        self.last_seen: datetime | None = None
        self.app_version: str | None = None
        self.last_destination: str | None = None
        self._commands: list[Command] = []
        self._last_id = 0
        self._arrived = asyncio.Event()
        self._listeners: list[Callable[[], None]] = []

    # ---- listeners (entities)

    @callback
    def add_listener(self, listener: Callable[[], None]) -> CALLBACK_TYPE:
        """Call listener whenever anything changes; returns the function that stops it."""
        self._listeners.append(listener)

        @callback
        def remove() -> None:
            if listener in self._listeners:
                self._listeners.remove(listener)

        return remove

    @callback
    def notify(self) -> None:
        """Tell the entities to write their state."""
        for listener in list(self._listeners):
            listener()

    # ---- from the car

    @property
    def connected(self) -> bool:
        """Whether the car has been heard from lately."""
        return self.last_seen is not None and dt_util.utcnow() - self.last_seen < CONNECTED_WINDOW

    @callback
    def touch(self, app_version: str | None = None) -> None:
        """The car got in touch (a poll or an update)."""
        was = self.connected
        self.last_seen = dt_util.utcnow()
        if app_version:
            self.app_version = app_version
        if not was:
            self.notify()

    @callback
    def update(self, payload: dict[str, Any]) -> None:
        """Take a report from the app."""
        self.last_seen = dt_util.utcnow()
        if version := payload.get("app_version"):
            self.app_version = str(version)

        loc = payload.get("location")
        if isinstance(loc, dict):
            lat, lon = _float(loc.get("latitude")), _float(loc.get("longitude"))
            if lat is not None and lon is not None and -90 <= lat <= 90 and -180 <= lon <= 180:
                speed = _float(loc.get("speed"))
                self.location = Location(
                    latitude=lat,
                    longitude=lon,
                    accuracy=max(0.0, _float(loc.get("accuracy")) or 0.0),
                    speed=None if speed is None else round(speed * 3.6, 1),  # sent in m/s
                    heading=_float(loc.get("heading")),
                    altitude=_float(loc.get("altitude")),
                )

        nav = payload.get("navigation")
        if isinstance(nav, dict):
            arrival = _float(nav.get("arrival"))
            distance = _float(nav.get("distance"))
            duration = _float(nav.get("duration"))
            self.navigation = Navigation(
                active=bool(nav.get("active")),
                destination=nav.get("destination") or None,
                latitude=_float(nav.get("latitude")),
                longitude=_float(nav.get("longitude")),
                arrival=None if arrival is None else dt_util.utc_from_timestamp(arrival),
                distance=None if distance is None else round(distance / 1000, 1),  # sent in metres
                duration=None if duration is None else round(duration / 60),  # sent in seconds
                next_instruction=nav.get("next") or None,
            )
        self.notify()

    # ---- to the car

    @callback
    def queue(self, kind: str, data: dict[str, Any] | None = None) -> Command:
        """Add a command and wake any waiting poll."""
        # Ids are times, so they still go up after Home Assistant restarts and the queue is lost.
        self._last_id = max(self._last_id + 1, int(time.time() * 1000))
        command = Command(self._last_id, kind, data or {})
        if kind in ("navigate", "stop"):
            # Only the newest trip instruction matters.
            self._commands = [c for c in self._commands if c.type not in ("navigate", "stop")]
        self._commands.append(command)
        self._arrived.set()
        self._arrived = asyncio.Event()
        return command

    @callback
    def pending(self, after: int) -> list[Command]:
        """Commands the car hasn't confirmed; ones up to `after` are confirmed and dropped."""
        limit = time.monotonic() - COMMAND_TTL.total_seconds()
        self._commands = [c for c in self._commands if c.id > after and c.created >= limit]
        return list(self._commands)

    async def wait(self, after: int, timeout: float) -> list[Command]:
        """Pending commands, waiting up to timeout seconds for one if there are none."""
        loop = asyncio.get_running_loop()
        deadline = loop.time() + timeout
        while True:
            if found := self.pending(after):
                return found
            remaining = deadline - loop.time()
            if remaining <= 0:
                return []
            arrived = self._arrived
            try:
                async with asyncio.timeout(remaining):
                    await arrived.wait()
            except TimeoutError:
                return []
