"""Constants for the Car Maps integration."""

from __future__ import annotations

from datetime import timedelta

DOMAIN = "car_maps"

CONF_DEVICE_ID = "device_id"

# The app keeps a request open this long waiting for a destination; capped so proxies don't cut it.
MAX_WAIT_SECONDS = 55
DEFAULT_WAIT_SECONDS = 25

# The car counts as connected while it has been heard from this recently.
CONNECTED_WINDOW = timedelta(seconds=90)

# A destination that hasn't reached the car by then is dropped: the trip has likely changed.
COMMAND_TTL = timedelta(minutes=30)

COMMAND_NAVIGATE = "navigate"
COMMAND_STOP = "stop"

SERVICE_NAVIGATE = "navigate"
SERVICE_STOP_NAVIGATION = "stop_navigation"

ATTR_DEVICE_ID = "device_id"
ATTR_DESTINATION = "destination"
ATTR_LATITUDE = "latitude"
ATTR_LONGITUDE = "longitude"
ATTR_ENTITY_ID = "entity_id"
ATTR_NAME = "name"
ATTR_START = "start"
