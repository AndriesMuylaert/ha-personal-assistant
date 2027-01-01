"""Button that makes the tablet listen, as if somebody said the wake word."""

from __future__ import annotations

from homeassistant.components.button import ButtonEntity
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .entity import TabletEntity
from .tablet import AssistantConfigEntry


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add a button for each tablet."""
    entry.runtime_data.add_platform(
        lambda t: async_add_entities([ListenButton(t, "listen")])
    )


class ListenButton(TabletEntity, ButtonEntity):
    """Starts listening."""

    async def async_press(self) -> None:
        """Start listening."""
        self.tablet.message("listen")
