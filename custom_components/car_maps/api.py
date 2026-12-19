"""The endpoints Car Maps talks to, with the same long-lived access token as the rest of the API."""

from __future__ import annotations

from http import HTTPStatus
import logging
from typing import TYPE_CHECKING, Any

from aiohttp import web

from homeassistant.components.http import HomeAssistantView
from homeassistant.core import HomeAssistant, callback

from .const import CONF_DEVICE_ID, DEFAULT_WAIT_SECONDS, DOMAIN, MAX_WAIT_SECONDS

if TYPE_CHECKING:
    from . import CarMapsConfigEntry

_LOGGER = logging.getLogger(__name__)

NO_CAR = (
    "Home Assistant has no free Car Maps entry for this car. Add one in Settings, "
    "Devices & services, Add integration, Car Maps."
)


@callback
def _entry_for(hass: HomeAssistant, device_id: str) -> CarMapsConfigEntry | None:
    """The entry this app belongs to, pairing it with a free entry the first time."""
    from . import loaded_entries  # noqa: PLC0415 - avoids an import cycle

    entries = loaded_entries(hass)
    for entry in entries:
        if entry.data.get(CONF_DEVICE_ID) == device_id:
            return entry
    free = [e for e in entries if not e.data.get(CONF_DEVICE_ID)]
    if free:
        chosen = free[0]
    elif len(entries) == 1:
        # One car and a new app id: the app was reinstalled or its data cleared. Take it over.
        chosen = entries[0]
        _LOGGER.info("Car Maps on %s now has a new app id; pairing it again", chosen.title)
    else:
        return None
    hass.config_entries.async_update_entry(
        chosen, data={**chosen.data, CONF_DEVICE_ID: device_id}
    )
    return chosen


def _device_id(value: Any) -> str | None:
    if not isinstance(value, str):
        return None
    value = value.strip()
    return value if 0 < len(value) <= 100 else None


def _no_car() -> web.Response:
    return web.json_response({"error": NO_CAR}, status=HTTPStatus.NOT_FOUND)


class UpdateView(HomeAssistantView):
    """The app reports where the car is and the trip it is on."""

    url = "/api/car_maps/update"
    name = "api:car_maps:update"

    async def post(self, request: web.Request) -> web.Response:
        """Take one report."""
        hass: HomeAssistant = request.app["hass"]
        try:
            payload = await request.json()
        except ValueError:
            return self.json_message("Not JSON", HTTPStatus.BAD_REQUEST)
        if not isinstance(payload, dict) or not (device_id := _device_id(payload.get("device_id"))):
            return self.json_message("device_id is missing", HTTPStatus.BAD_REQUEST)
        entry = _entry_for(hass, device_id)
        if entry is None:
            return _no_car()
        entry.runtime_data.update(payload)
        return self.json({"car": entry.title})


class CommandsView(HomeAssistantView):
    """The app waits here for destinations; it confirms each by asking again with `after`."""

    url = "/api/car_maps/commands"
    name = "api:car_maps:commands"

    async def get(self, request: web.Request) -> web.Response:
        """Return waiting commands, holding the request open a while if there are none."""
        hass: HomeAssistant = request.app["hass"]
        query = request.query
        device_id = _device_id(query.get("device_id"))
        if device_id is None:
            return self.json_message("device_id is missing", HTTPStatus.BAD_REQUEST)
        try:
            after = int(query.get("after", "0"))
            wait = float(query.get("wait", DEFAULT_WAIT_SECONDS))
        except ValueError:
            return self.json_message("after and wait must be numbers", HTTPStatus.BAD_REQUEST)
        wait = min(max(wait, 0), MAX_WAIT_SECONDS)
        entry = _entry_for(hass, device_id)
        if entry is None:
            return _no_car()
        car = entry.runtime_data
        car.touch(query.get("app_version"))
        commands = await car.wait(after, wait)
        car.touch()
        return self.json({"car": entry.title, "commands": [c.as_json() for c in commands]})
