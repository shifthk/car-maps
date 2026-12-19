"""What every Car Maps entity shares."""

from __future__ import annotations

from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity import Entity

from .car import Car
from .const import DOMAIN


class CarMapsEntity(Entity):
    """An entity of one car, updated when the app reports."""

    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(self, car: Car, entry_id: str, key: str) -> None:
        """Belong to the car's device."""
        self.car = car
        self._attr_unique_id = f"{entry_id}_{key}"
        self._attr_device_info = DeviceInfo(identifiers={(DOMAIN, entry_id)})

    async def async_added_to_hass(self) -> None:
        """Follow the car's updates."""
        await super().async_added_to_hass()
        self.async_on_remove(self.car.add_listener(self.async_write_ha_state))
