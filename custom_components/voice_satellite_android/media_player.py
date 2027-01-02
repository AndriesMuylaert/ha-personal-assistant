"""The tablet as a media player: the assistant says whatever is played on it."""

from __future__ import annotations

import re
import time
from typing import Any

from homeassistant.components import media_source
from homeassistant.components.conversation import DOMAIN as CONVERSATION
from homeassistant.components.homeassistant.exposed_entities import async_expose_entity
from homeassistant.components.media_player import (
    BrowseMedia,
    MediaPlayerDeviceClass,
    MediaPlayerEntity,
    MediaPlayerEntityFeature,
    MediaPlayerState,
    MediaType,
    async_process_play_media_url,
)
from homeassistant.const import ATTR_ENTITY_ID, EVENT_CALL_SERVICE
from homeassistant.core import Event, HomeAssistant, callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.helpers.network import is_hass_url
from yarl import URL

from .entity import TabletEntity
from .tablet import AssistantConfigEntry, Tablet

# Chime TTS first makes the sound, and then plays it. That can take a while.
CHIME_TTS_SECONDS = 120


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add a media player for each tablet."""
    entry.runtime_data.add_platform(
        lambda t: async_add_entities([TabletPlayer(t, "player")])
    )


class TabletPlayer(TabletEntity, MediaPlayerEntity):
    """The voice of the assistant, for every sound."""

    _attr_device_class = MediaPlayerDeviceClass.SPEAKER
    _attr_supported_features = (
        MediaPlayerEntityFeature.PLAY_MEDIA
        | MediaPlayerEntityFeature.MEDIA_ANNOUNCE
        | MediaPlayerEntityFeature.BROWSE_MEDIA
        | MediaPlayerEntityFeature.STOP
        | MediaPlayerEntityFeature.VOLUME_SET
        | MediaPlayerEntityFeature.VOLUME_STEP
    )
    _attr_state = MediaPlayerState.IDLE

    def __init__(self, tablet: Tablet, key: str) -> None:
        """Link the player to its tablet."""
        super().__init__(tablet, key)
        self._playing = 0
        self._chime_tts: tuple[float, str] | None = None

    async def async_added_to_hass(self) -> None:
        """Hear when a sound has ended, and what Chime TTS is going to say."""
        await super().async_added_to_hass()
        self.tablet.player = self
        # New media players are shared with the assistants. Then this tablet would offer itself as
        # a device to switch. The user can still share it under Voice assistants > Expose.
        if self.registry_entry and CONVERSATION not in self.registry_entry.options:
            async_expose_entity(self.hass, CONVERSATION, self.entity_id, False)
        self.async_on_remove(
            self.hass.bus.async_listen(EVENT_CALL_SERVICE, self._service_called)
        )

    async def async_will_remove_from_hass(self) -> None:
        """Stop using this player."""
        self.tablet.player = None
        await super().async_will_remove_from_hass()

    @property
    def volume_level(self) -> float:
        """Return the volume, which is also the one of the assistant."""
        return self.tablet.volume / 100

    async def async_set_volume_level(self, volume: float) -> None:
        """Change the volume."""
        self.tablet.set_volume(round(volume * 100))

    async def async_play_media(
        self, media_type: MediaType | str, media_id: str, **kwargs: Any
    ) -> None:
        """Let the assistant say this. Something that is still playing stops."""
        text = self._chime_text()
        if media_source.is_media_source_id(media_id):
            if media_id.startswith("media-source://tts/"):
                text = URL(media_id).query.get("message", "")
            media = await media_source.async_resolve_media(
                self.hass, media_id, self.entity_id
            )
            if not media.mime_type.startswith("audio/"):
                raise HomeAssistantError(
                    f"{self.tablet.name} only plays sound, and not {media.mime_type}"
                )
            media_id = media.url
        url = async_process_play_media_url(self.hass, media_id, allow_relative_url=True)
        # The app knows the best address of Home Assistant itself.
        external = URL(url).is_absolute() and not is_hass_url(self.hass, url)
        number = self.tablet.next_announcement()
        self.tablet.message(
            "announce",
            announcement=number,
            text=text,
            url=url,
            external=external,
            before=None,
            listen=False,
        )
        self._playing = number
        self._attr_state = MediaPlayerState.PLAYING
        self._attr_media_content_type = MediaType.MUSIC
        self._attr_media_title = text[:250] or None
        self.async_write_ha_state()

    async def async_media_stop(self) -> None:
        """Stop speaking."""
        if self._playing:
            self.tablet.message("stop", announcement=self._playing)

    async def async_browse_media(
        self,
        media_content_type: MediaType | str | None = None,
        media_content_id: str | None = None,
    ) -> BrowseMedia:
        """Show the sounds that Home Assistant has."""
        return await media_source.async_browse_media(
            self.hass,
            media_content_id,
            content_filter=lambda item: item.media_content_type.startswith("audio/"),
        )

    @callback
    def ended(self, number: int | None = None) -> None:
        """Note that a sound has ended, or everything when the connection is lost."""
        if self._playing and number in (None, self._playing):
            self._playing = 0
            self._attr_state = MediaPlayerState.IDLE
            self._attr_media_content_type = None
            self._attr_media_title = None
            self.async_write_ha_state()

    @callback
    def _service_called(self, event: Event) -> None:
        """Remember what Chime TTS says: it only plays a sound, without the text."""
        if event.data["domain"] != "chime_tts" or event.data["service"] != "say":
            return
        data = event.data["service_data"]
        players = data.get(ATTR_ENTITY_ID, [])
        message = data.get("message")
        if self.entity_id not in (
            players.replace(" ", "").split(",") if isinstance(players, str) else players
        ) or not isinstance(message, str):
            return
        # A message can also be a list of parts, or have tags for chimes and pauses.
        if not message.lstrip().startswith("- "):
            text = " ".join(re.sub(r"<[^>]*>|\[[^\]]*\]", " ", message).split())
            self._chime_tts = (time.monotonic(), text)

    def _chime_text(self) -> str:
        said, self._chime_tts = self._chime_tts, None
        return said[1] if said and time.monotonic() - said[0] < CHIME_TTS_SECONDS else ""
