"""Type an address or place on a dashboard and the car starts guiding there."""

from __future__ import annotations

from homeassistant.components.text import TextEntity
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from . import CarMapsConfigEntry
from .const import COMMAND_NAVIGATE
from .entity import CarMapsEntity


async def async_setup_entry(
    hass: HomeAssistant, entry: CarMapsConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    """Add the box."""
    async_add_entities([SendDestination(entry.runtime_data, entry.entry_id, "send_destination")])


class SendDestination(CarMapsEntity, TextEntity):
    """Shows the last destination sent; setting it sends a new one."""

    _attr_translation_key = "send_destination"
    _attr_native_max = 255

    @property
    def native_value(self) -> str | None:
        """The last destination sent to the car."""
        return self.car.last_destination

    async def async_set_value(self, value: str) -> None:
        """Send it."""
        value = value.strip()
        if not value:
            return
        self.car.queue(COMMAND_NAVIGATE, {"query": value, "start": True})
        self.car.last_destination = value
        self.car.notify()
