"""Car Maps: the car's position and trip in Home Assistant, and destinations sent to the car."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

import voluptuous as vol

from homeassistant.config_entries import ConfigEntry, ConfigEntryState
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant, ServiceCall, callback
from homeassistant.exceptions import ServiceValidationError
from homeassistant.helpers import config_validation as cv, device_registry as dr
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.helpers.typing import ConfigType

from .api import CommandsView, UpdateView
from .car import Car
from .const import (
    ATTR_DESTINATION,
    ATTR_DEVICE_ID,
    ATTR_ENTITY_ID,
    ATTR_LATITUDE,
    ATTR_LONGITUDE,
    ATTR_NAME,
    ATTR_START,
    COMMAND_NAVIGATE,
    COMMAND_STOP,
    DOMAIN,
    SERVICE_NAVIGATE,
    SERVICE_STOP_NAVIGATION,
)

PLATFORMS = [
    Platform.BINARY_SENSOR,
    Platform.BUTTON,
    Platform.DEVICE_TRACKER,
    Platform.SENSOR,
    Platform.TEXT,
]

CONFIG_SCHEMA = cv.config_entry_only_config_schema(DOMAIN)

type CarMapsConfigEntry = ConfigEntry[Car]

NAVIGATE_SCHEMA = vol.Schema(
    {
        vol.Optional(ATTR_DEVICE_ID): vol.All(cv.ensure_list, [cv.string]),
        vol.Optional(ATTR_DESTINATION): cv.string,
        vol.Optional(ATTR_LATITUDE): cv.latitude,
        vol.Optional(ATTR_LONGITUDE): cv.longitude,
        vol.Optional(ATTR_ENTITY_ID): cv.entity_id,
        vol.Optional(ATTR_NAME): cv.string,
        vol.Optional(ATTR_START, default=True): cv.boolean,
    }
)

STOP_SCHEMA = vol.Schema({vol.Optional(ATTR_DEVICE_ID): vol.All(cv.ensure_list, [cv.string])})


async def async_setup(hass: HomeAssistant, config: ConfigType) -> bool:
    """Register the app's endpoints and the actions, once."""
    hass.http.register_view(UpdateView())
    hass.http.register_view(CommandsView())

    async def navigate(call: ServiceCall) -> None:
        data = _destination(hass, call.data)
        for car in _cars(hass, call.data.get(ATTR_DEVICE_ID)):
            car.queue(COMMAND_NAVIGATE, data)
            car.last_destination = data.get("name") or data.get("query")
            car.notify()

    async def stop(call: ServiceCall) -> None:
        for car in _cars(hass, call.data.get(ATTR_DEVICE_ID)):
            car.queue(COMMAND_STOP)

    hass.services.async_register(DOMAIN, SERVICE_NAVIGATE, navigate, schema=NAVIGATE_SCHEMA)
    hass.services.async_register(DOMAIN, SERVICE_STOP_NAVIGATION, stop, schema=STOP_SCHEMA)
    return True


async def async_setup_entry(hass: HomeAssistant, entry: CarMapsConfigEntry) -> bool:
    """Set up one car."""
    car = Car()
    entry.runtime_data = car
    dr.async_get(hass).async_get_or_create(
        config_entry_id=entry.entry_id,
        identifiers={(DOMAIN, entry.entry_id)},
        name=entry.title,
        manufacturer="Car Maps",
        model="Car Maps app",
    )
    # "Connected" goes off by time passing, with nothing arriving: look again now and then.
    entry.async_on_unload(
        async_track_time_interval(hass, lambda _now: car.notify(), timedelta(seconds=30))
    )
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: CarMapsConfigEntry) -> bool:
    """Unload one car."""
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)


@callback
def loaded_entries(hass: HomeAssistant) -> list[CarMapsConfigEntry]:
    """The cars that are set up."""
    return [
        e for e in hass.config_entries.async_entries(DOMAIN) if e.state is ConfigEntryState.LOADED
    ]


def _cars(hass: HomeAssistant, device_ids: list[str] | None) -> list[Car]:
    """The cars an action is for: the chosen devices, or the only car there is."""
    entries = loaded_entries(hass)
    if not entries:
        raise ServiceValidationError(
            translation_domain=DOMAIN, translation_key="no_cars"
        )
    if not device_ids:
        if len(entries) > 1:
            raise ServiceValidationError(
                translation_domain=DOMAIN, translation_key="choose_car"
            )
        return [entries[0].runtime_data]
    registry = dr.async_get(hass)
    by_id = {e.entry_id: e for e in entries}
    cars: list[Car] = []
    for device_id in device_ids:
        device = registry.async_get(device_id)
        entry = next(
            (by_id[i] for i in (device.config_entries if device else ()) if i in by_id), None
        )
        if entry is None:
            raise ServiceValidationError(
                translation_domain=DOMAIN,
                translation_key="not_a_car",
                translation_placeholders={"device_id": device_id},
            )
        cars.append(entry.runtime_data)
    return cars


def _destination(hass: HomeAssistant, data: dict[str, Any]) -> dict[str, Any]:
    """The navigate command from exactly one of: an address, coordinates or an entity."""
    query = (data.get(ATTR_DESTINATION) or "").strip()
    lat, lon = data.get(ATTR_LATITUDE), data.get(ATTR_LONGITUDE)
    entity_id = data.get(ATTR_ENTITY_ID)
    name = (data.get(ATTR_NAME) or "").strip()
    given = sum((bool(query), lat is not None or lon is not None, bool(entity_id)))
    if given != 1 or (lat is None) != (lon is None):
        raise ServiceValidationError(
            translation_domain=DOMAIN, translation_key="one_destination"
        )
    if entity_id:
        state = hass.states.get(entity_id)
        if state is None:
            raise ServiceValidationError(
                translation_domain=DOMAIN,
                translation_key="unknown_entity",
                translation_placeholders={"entity_id": entity_id},
            )
        lat, lon = state.attributes.get(ATTR_LATITUDE), state.attributes.get(ATTR_LONGITUDE)
        if lat is None or lon is None:
            # A person or tracker at a zone may carry no coordinates of its own: use the zone's.
            zone = next(
                (
                    z
                    for z in hass.states.async_all("zone")
                    if z.state is not None
                    and state.state in (z.name, z.entity_id.removeprefix("zone."))
                ),
                None,
            )
            if zone is not None:
                lat, lon = zone.attributes.get(ATTR_LATITUDE), zone.attributes.get(ATTR_LONGITUDE)
        if lat is None or lon is None:
            raise ServiceValidationError(
                translation_domain=DOMAIN,
                translation_key="no_position",
                translation_placeholders={"entity_id": entity_id},
            )
        name = name or state.name
    command: dict[str, Any] = {"start": data.get(ATTR_START, True)}
    if query:
        command["query"] = query
    else:
        command["latitude"] = float(lat)
        command["longitude"] = float(lon)
    if name:
        command["name"] = name
    return command
