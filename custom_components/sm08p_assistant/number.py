"""Volume of the assistant."""

from __future__ import annotations

from homeassistant.components.number import NumberEntity
from homeassistant.const import PERCENTAGE, EntityCategory
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .entity import TabletEntity
from .tablet import AssistantConfigEntry


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add a volume for each tablet."""
    entry.runtime_data.add_platform(lambda t: async_add_entities([Volume(t, "volume")]))


class Volume(TabletEntity, NumberEntity):
    """How loud the assistant speaks."""

    _attr_entity_category = EntityCategory.CONFIG
    _attr_native_min_value = 0
    _attr_native_max_value = 100
    _attr_native_step = 5
    _attr_native_unit_of_measurement = PERCENTAGE

    @property
    def native_value(self) -> int:
        """Return the volume."""
        return self.tablet.volume

    async def async_set_native_value(self, value: float) -> None:
        """Change the volume."""
        self.tablet.message("settings", volume=int(value))
        self.tablet.volume = int(value)
        self.tablet.changed()
