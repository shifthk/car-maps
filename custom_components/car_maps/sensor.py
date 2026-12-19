"""Speed, heading and the trip: destination, arrival, distance and time left, next turn."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from homeassistant.components.sensor import (
    SensorDeviceClass,
    SensorEntity,
    SensorEntityDescription,
    SensorStateClass,
)
from homeassistant.const import DEGREE, UnitOfLength, UnitOfSpeed, UnitOfTime
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from . import CarMapsConfigEntry
from .car import Car
from .entity import CarMapsEntity


@dataclass(frozen=True, kw_only=True)
class CarMapsSensorDescription(SensorEntityDescription):
    """A sensor and where its value comes from."""

    value: Callable[[Car], Any]
    attributes: Callable[[Car], dict[str, Any]] | None = None


def _trip(get: Callable[[Car], Any]) -> Callable[[Car], Any]:
    """Only while guiding; nothing otherwise."""
    return lambda car: get(car) if car.navigation.active else None


SENSORS = (
    CarMapsSensorDescription(
        key="speed",
        translation_key="speed",
        device_class=SensorDeviceClass.SPEED,
        state_class=SensorStateClass.MEASUREMENT,
        native_unit_of_measurement=UnitOfSpeed.KILOMETERS_PER_HOUR,
        suggested_display_precision=0,
        value=lambda car: car.location.speed if car.location else None,
    ),
    CarMapsSensorDescription(
        key="heading",
        translation_key="heading",
        native_unit_of_measurement=DEGREE,
        suggested_display_precision=0,
        entity_registry_enabled_default=False,
        value=lambda car: car.location.heading if car.location else None,
    ),
    CarMapsSensorDescription(
        key="destination",
        translation_key="destination",
        value=_trip(lambda car: car.navigation.destination),
        attributes=lambda car: (
            {"latitude": car.navigation.latitude, "longitude": car.navigation.longitude}
            if car.navigation.active and car.navigation.latitude is not None
            else {}
        ),
    ),
    CarMapsSensorDescription(
        key="arrival",
        translation_key="arrival",
        device_class=SensorDeviceClass.TIMESTAMP,
        value=_trip(lambda car: car.navigation.arrival),
    ),
    CarMapsSensorDescription(
        key="distance_remaining",
        translation_key="distance_remaining",
        device_class=SensorDeviceClass.DISTANCE,
        native_unit_of_measurement=UnitOfLength.KILOMETERS,
        suggested_display_precision=1,
        value=_trip(lambda car: car.navigation.distance),
    ),
    CarMapsSensorDescription(
        key="time_remaining",
        translation_key="time_remaining",
        device_class=SensorDeviceClass.DURATION,
        native_unit_of_measurement=UnitOfTime.MINUTES,
        suggested_display_precision=0,
        value=_trip(lambda car: car.navigation.duration),
    ),
    CarMapsSensorDescription(
        key="next_instruction",
        translation_key="next_instruction",
        value=_trip(lambda car: car.navigation.next_instruction),
    ),
)


async def async_setup_entry(
    hass: HomeAssistant, entry: CarMapsConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback
) -> None:
    """Add the sensors."""
    async_add_entities(
        CarMapsSensor(entry.runtime_data, entry.entry_id, description) for description in SENSORS
    )


class CarMapsSensor(CarMapsEntity, SensorEntity):
    """One reading from the car."""

    entity_description: CarMapsSensorDescription

    def __init__(self, car: Car, entry_id: str, description: CarMapsSensorDescription) -> None:
        """Set up from its description."""
        super().__init__(car, entry_id, description.key)
        self.entity_description = description

    @property
    def native_value(self) -> str | float | datetime | None:
        """The value now."""
        value = self.entity_description.value(self.car)
        if isinstance(value, str):
            return value[:255]
        return value

    @property
    def extra_state_attributes(self) -> dict[str, Any] | None:
        """Extra details, for the destination."""
        if self.entity_description.attributes is None:
            return None
        return self.entity_description.attributes(self.car)
