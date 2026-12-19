"""End the car's guidance from Home Assistant."""

from __future__ import annotations

from homeassistant.components.button import ButtonEntity
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from . import CarMapsConfigEntry
from .const import COMMAND_STOP
from .entity import CarMapsEntity


async def async_setup_entry(
    hass: HomeAssistant, entry: CarMapsConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    """Add the button."""
    async_add_entities([StopNavigation(entry.runtime_data, entry.entry_id, "stop_navigation")])


class StopNavigation(CarMapsEntity, ButtonEntity):
    """Ends guidance and clears the destination."""

    _attr_translation_key = "stop_navigation"

    async def async_press(self) -> None:
        """Send the stop."""
        self.car.queue(COMMAND_STOP)
