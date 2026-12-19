"""Adding a car: just its name. The app pairs itself the first time it connects."""

from __future__ import annotations

from typing import Any

import voluptuous as vol

from homeassistant.config_entries import ConfigFlow, ConfigFlowResult
from homeassistant.const import CONF_NAME

from .const import DOMAIN


class CarMapsConfigFlow(ConfigFlow, domain=DOMAIN):
    """Ask for the car's name."""

    VERSION = 1

    async def async_step_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """The only step."""
        if user_input is not None:
            name = user_input[CONF_NAME].strip() or "Car"
            return self.async_create_entry(title=name, data={})
        return self.async_show_form(
            step_id="user",
            data_schema=vol.Schema({vol.Required(CONF_NAME, default="Car"): str}),
        )
