"""Whether the car is guiding a trip, and whether the app is in touch."""

from __future__ import annotations

from homeassistant.components.binary_sensor import BinarySensorDeviceClass, BinarySensorEntity
from homeassistant.const import EntityCategory
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from . import CarMapsConfigEntry
from .entity import CarMapsEntity


async def async_setup_entry(
    hass: HomeAssistant, entry: CarMapsConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    """Add both."""
    car = entry.runtime_data
    async_add_entities(
        [Navigating(car, entry.entry_id, "navigating"), Connected(car, entry.entry_id, "connected")]
    )


class Navigating(CarMapsEntity, BinarySensorEntity):
    """On while the map is guiding."""

    _attr_translation_key = "navigating"

    @property
    def is_on(self) -> bool:
        """Guiding or not."""
        return self.car.navigation.active


class Connected(CarMapsEntity, BinarySensorEntity):
    """On while the app has been heard from in the last minute and a half."""

    _attr_translation_key = "connected"
    _attr_device_class = BinarySensorDeviceClass.CONNECTIVITY
    _attr_entity_category = EntityCategory.DIAGNOSTIC

    @property
    def is_on(self) -> bool:
        """In touch or not."""
        return self.car.connected
