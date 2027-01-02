"""One tablet: what Home Assistant knows about it, and the line to the app."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant, callback
from homeassistant.exceptions import HomeAssistantError

from .const import CONF_TABLETS, DOMAIN

if TYPE_CHECKING:
    from .assist_satellite import TabletSatellite
    from .media_player import TabletPlayer

type AssistantConfigEntry = ConfigEntry[Hub]


@dataclass
class Tablet:
    """A tablet that runs the app."""

    tablet_id: str
    name: str
    version: str
    wake_words: list[dict[str, str]]
    active_wake_words: list[str]
    muted: bool = False
    volume: int = 80
    satellite: TabletSatellite | None = None
    player: TabletPlayer | None = None
    announcements: int = 0
    send: Callable[[dict[str, Any]], None] | None = None
    listeners: list[Callable[[], None]] = field(default_factory=list)

    @property
    def connected(self) -> bool:
        """Return true while the app has a connection."""
        return self.send is not None

    @callback
    def message(self, kind: str, **data: Any) -> None:
        """Send something to the app."""
        if self.send is None:
            raise HomeAssistantError(f"{self.name} is not connected")
        self.send({"type": kind, **data})

    @callback
    def next_announcement(self) -> int:
        """Return a number for something to say. The app reports it back when it was said."""
        self.announcements += 1
        return self.announcements

    @callback
    def set_volume(self, volume: int) -> None:
        """Change how loud the tablet speaks."""
        self.message("settings", volume=volume)
        self.volume = volume
        self.changed()

    @callback
    def listen(self, listener: Callable[[], None]) -> Callable[[], None]:
        """Call listener after every change."""
        self.listeners.append(listener)
        return lambda: self.listeners.remove(listener)

    @callback
    def changed(self) -> None:
        """Update all entities."""
        for listener in list(self.listeners):
            listener()

    def as_dict(self) -> dict[str, Any]:
        """Return the part that has to survive a restart."""
        return {
            "name": self.name,
            "version": self.version,
            "wake_words": self.wake_words,
            "active_wake_words": self.active_wake_words,
        }


class Hub:
    """All tablets."""

    def __init__(self, hass: HomeAssistant, entry: AssistantConfigEntry) -> None:
        """Load the tablets that were connected before."""
        self.hass = hass
        self.entry = entry
        self.tablets = {
            tablet_id: Tablet(tablet_id, **data)
            for tablet_id, data in entry.data[CONF_TABLETS].items()
        }
        self._adders: list[Callable[[Tablet], None]] = []

    @callback
    def add_platform(self, adder: Callable[[Tablet], None]) -> None:
        """Create entities for the tablets there are, and for those that follow."""
        self._adders.append(adder)
        for tablet in self.tablets.values():
            adder(tablet)

    @callback
    def connect(self, tablet_id: str, data: dict[str, Any]) -> Tablet:
        """Return the tablet, and create it when it is new."""
        if tablet := self.tablets.get(tablet_id):
            for key, value in data.items():
                setattr(tablet, key, value)
        else:
            tablet = self.tablets[tablet_id] = Tablet(tablet_id, **data)
            for adder in self._adders:
                adder(tablet)
        self.save()
        return tablet

    @callback
    def remove(self, tablet_id: str) -> None:
        """Forget a tablet."""
        self.tablets.pop(tablet_id, None)
        self.save()

    @callback
    def save(self) -> None:
        """Remember the tablets for the next start."""
        self.hass.config_entries.async_update_entry(
            self.entry,
            data={CONF_TABLETS: {k: t.as_dict() for k, t in self.tablets.items()}},
        )


@callback
def get_hub(hass: HomeAssistant) -> Hub | None:
    """Return the hub, or None when the integration is not loaded."""
    entries = hass.config_entries.async_loaded_entries(DOMAIN)
    return entries[0].runtime_data if entries else None
