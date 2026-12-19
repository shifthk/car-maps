"""The car on the map, for zones and the map card."""

from __future__ import annotations

from typing import Any

from homeassistant.components.device_tracker import SourceType, TrackerEntity
from homeassistant.const import ATTR_LATITUDE, ATTR_LONGITUDE
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.helpers.restore_state import RestoreEntity

from . import CarMapsConfigEntry
from .car import Location
from .entity import CarMapsEntity


async def async_setup_entry(
    hass: HomeAssistant, entry: CarMapsConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    """Add the tracker."""
    async_add_entities([CarMapsTracker(entry.runtime_data, entry.entry_id, "location")])


class CarMapsTracker(CarMapsEntity, TrackerEntity, RestoreEntity):
    """Where the car is."""

    _attr_name = None  # the car's own name
    _attr_translation_key = "car"

    async def async_added_to_hass(self) -> None:
        """Show the last known place until the car reports again."""
        await super().async_added_to_hass()
        if self.car.location is not None:
            return
        last = await self.async_get_last_state()
        if last is None:
            return
        lat, lon = last.attributes.get(ATTR_LATITUDE), last.attributes.get(ATTR_LONGITUDE)
        if lat is not None and lon is not None:
            self.car.location = Location(
                latitude=lat, longitude=lon, accuracy=last.attributes.get("gps_accuracy", 0) or 0
            )

    @property
    def source_type(self) -> SourceType:
        """From the car's GPS."""
        return SourceType.GPS

    @property
    def latitude(self) -> float | None:
        """Latitude."""
        return self.car.location.latitude if self.car.location else None

    @property
    def longitude(self) -> float | None:
        """Longitude."""
        return self.car.location.longitude if self.car.location else None

    @property
    def location_accuracy(self) -> float:
        """Accuracy in metres."""
        return round(self.car.location.accuracy) if self.car.location else 0

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        """Speed, heading and altitude as attributes too, for map popups and templates."""
        loc = self.car.location
        if loc is None:
            return {}
        return {
            k: v
            for k, v in (("speed", loc.speed), ("heading", loc.heading), ("altitude", loc.altitude))
            if v is not None
        }
