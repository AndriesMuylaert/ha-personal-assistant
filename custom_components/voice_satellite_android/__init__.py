"""Use an Android tablet as a voice assistant."""

from __future__ import annotations

from homeassistant.const import Platform
from homeassistant.core import HomeAssistant
import homeassistant.helpers.config_validation as cv
from homeassistant.helpers.device_registry import DeviceEntry
from homeassistant.helpers.typing import ConfigType

from . import websocket
from .const import DOMAIN
from .tablet import AssistantConfigEntry, Hub

CONFIG_SCHEMA = cv.config_entry_only_config_schema(DOMAIN)
PLATFORMS = [
    Platform.ASSIST_SATELLITE,
    Platform.BUTTON,
    Platform.MEDIA_PLAYER,
    Platform.NUMBER,
    Platform.SELECT,
    Platform.SWITCH,
]


async def async_setup(hass: HomeAssistant, config: ConfigType) -> bool:
    """Register the commands that the app uses."""
    websocket.async_register(hass)
    return True


async def async_setup_entry(hass: HomeAssistant, entry: AssistantConfigEntry) -> bool:
    """Set up all tablets."""
    entry.runtime_data = Hub(hass, entry)
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass: HomeAssistant, entry: AssistantConfigEntry) -> bool:
    """Remove all tablets."""
    unloaded = await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
    if unloaded:
        for tablet in entry.runtime_data.tablets.values():
            if tablet.connected:
                tablet.message("bye")
    return unloaded


async def async_remove_config_entry_device(
    hass: HomeAssistant, entry: AssistantConfigEntry, device: DeviceEntry
) -> bool:
    """Allow deleting tablets that are not connected."""
    hub = entry.runtime_data
    for domain, tablet_id in device.identifiers:
        if domain == DOMAIN and (tablet := hub.tablets.get(tablet_id)):
            if tablet.connected:
                return False
            hub.remove(tablet_id)
    return True
