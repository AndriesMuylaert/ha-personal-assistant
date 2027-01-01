"""Setup screen. There is nothing to fill in: tablets add themselves after login."""

from __future__ import annotations

from typing import Any

from homeassistant.config_entries import ConfigFlow, ConfigFlowResult

from .const import CONF_TABLETS, DOMAIN


class AssistantConfigFlow(ConfigFlow, domain=DOMAIN):
    """Handle adding the integration."""

    VERSION = 1

    async def async_step_user(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        """Ask for confirmation."""
        if user_input is None:
            return self.async_show_form(step_id="user")
        return self.async_create_entry(title="Voice satellites", data={CONF_TABLETS: {}})
