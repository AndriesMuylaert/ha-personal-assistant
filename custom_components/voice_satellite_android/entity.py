"""Shared parts of the entities."""

from __future__ import annotations

from homeassistant.core import callback
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity import Entity

from .const import DOMAIN
from .tablet import Tablet


class TabletEntity(Entity):
    """Base for everything that belongs to a tablet."""

    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(self, tablet: Tablet, key: str) -> None:
        """Link the entity to its tablet."""
        self.tablet = tablet
        self._attr_translation_key = key
        self._attr_unique_id = f"{tablet.tablet_id}-{key}"
        self._attr_device_info = device_info(tablet)

    @property
    def available(self) -> bool:
        """Return true while the app is connected."""
        return self.tablet.connected

    async def async_added_to_hass(self) -> None:
        """Follow the tablet."""
        await super().async_added_to_hass()
        self.async_on_remove(self.tablet.listen(self._tablet_changed))

    @callback
    def _tablet_changed(self) -> None:
        self.async_write_ha_state()


def device_info(tablet: Tablet) -> DeviceInfo:
    """Describe the tablet."""
    return DeviceInfo(
        identifiers={(DOMAIN, tablet.tablet_id)},
        name=tablet.name,
        manufacturer="Portworld (Sunworld)",
        model="YC-SM08P",
        sw_version=tablet.version,
    )
