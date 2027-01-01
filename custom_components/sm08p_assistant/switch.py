"""Microphone switch."""

from __future__ import annotations

from typing import Any

from homeassistant.components.switch import SwitchEntity
from homeassistant.const import EntityCategory
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .entity import TabletEntity
from .tablet import AssistantConfigEntry


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add a switch for each tablet."""
    entry.runtime_data.add_platform(lambda t: async_add_entities([MuteSwitch(t, "mute")]))


class MuteSwitch(TabletEntity, SwitchEntity):
    """Stops listening for the wake words."""

    _attr_entity_category = EntityCategory.CONFIG

    @property
    def is_on(self) -> bool:
        """Return true while the microphone is off."""
        return self.tablet.muted

    async def async_turn_on(self, **kwargs: Any) -> None:
        """Switch the microphone off."""
        self._set(True)

    async def async_turn_off(self, **kwargs: Any) -> None:
        """Switch the microphone on."""
        self._set(False)

    def _set(self, muted: bool) -> None:
        self.tablet.message("settings", muted=muted)
        self.tablet.muted = muted
        self.tablet.changed()
