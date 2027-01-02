"""The voice satellite: runs the assistant for a tablet."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncGenerator, Callable
import logging

from homeassistant.components.assist_pipeline import PipelineEvent, PipelineEventType
from homeassistant.components.assist_pipeline.error import PipelineError
from homeassistant.components.assist_satellite import (
    AssistSatelliteAnnouncement,
    AssistSatelliteConfiguration,
    AssistSatelliteEntity,
    AssistSatelliteEntityFeature,
    AssistSatelliteWakeWord,
)
from homeassistant.components.intent import (
    TimerEventType,
    TimerInfo,
    async_register_timer_handler,
)
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant, callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .const import DOMAIN, MAX_WAKE_WORDS
from .entity import TabletEntity
from .tablet import AssistantConfigEntry, Tablet

_LOGGER = logging.getLogger(__name__)

# Longer than any normal announcement. Only reached when the app stops answering.
ANNOUNCE_TIMEOUT = 300


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add a satellite for each tablet."""
    entry.runtime_data.add_platform(
        lambda t: async_add_entities([TabletSatellite(t, "satellite")])
    )


class TabletSatellite(TabletEntity, AssistSatelliteEntity):
    """A tablet that listens and speaks."""

    _attr_name = None
    _attr_supported_features = (
        AssistSatelliteEntityFeature.ANNOUNCE
        | AssistSatelliteEntityFeature.START_CONVERSATION
    )

    def __init__(self, tablet: Tablet, key: str) -> None:
        """Link the satellite to its tablet."""
        super().__init__(tablet, key)
        self._wake_word_index = 0
        # The run that events belong to, and the run that audio is for. They differ for a
        # moment when a new run replaces the old one.
        self._run = 0
        self._audio_run = 0
        self._audio: asyncio.Queue[bytes] | None = None
        self._replacing = asyncio.Lock()
        self._announcement = 0
        self._announced: asyncio.Future[None] | None = None

    async def async_added_to_hass(self) -> None:
        """Start receiving timers."""
        await super().async_added_to_hass()
        self.tablet.satellite = self
        if self.registry_entry and self.registry_entry.device_id:
            self.async_on_remove(
                async_register_timer_handler(
                    self.hass, self.registry_entry.device_id, self._timer
                )
            )

    async def async_will_remove_from_hass(self) -> None:
        """Stop using this satellite."""
        self.tablet.satellite = None
        await super().async_will_remove_from_hass()

    @property
    def device_id(self) -> str | None:
        """Return the id of the tablet in Home Assistant."""
        return self.registry_entry.device_id if self.registry_entry else None

    @property
    def pipeline_entity_id(self) -> str | None:
        """Return the list with the assistant for the wake word that was used."""
        key = (
            "pipeline"
            if self._wake_word_index == 0
            else f"pipeline_{self._wake_word_index + 1}"
        )
        return self._select(key)

    @property
    def vad_sensitivity_entity_id(self) -> str | None:
        """Return the list with the pause."""
        return self._select("vad_sensitivity")

    def _select(self, key: str) -> str | None:
        entity_id = er.async_get(self.hass).async_get_entity_id(
            Platform.SELECT, DOMAIN, f"{self.tablet.tablet_id}-{key}"
        )
        # A disabled list has no state. Use the preferred assistant then.
        return entity_id if entity_id and self.hass.states.get(entity_id) else None

    def pipeline_for(self, wake_word: str | None) -> str | None:
        """Return the assistant id for a wake word. None means the preferred one."""
        self._use_wake_word(wake_word)
        return self._resolve_pipeline()

    def _use_wake_word(self, wake_word: str | None) -> None:
        phrases = [word["phrase"] for word in self.tablet.wake_words]
        # No wake word: the button, or the next part of a conversation.
        if wake_word in phrases:
            self._wake_word_index = phrases.index(wake_word)

    @callback
    def async_get_configuration(self) -> AssistSatelliteConfiguration:
        """Return the wake words."""
        return AssistSatelliteConfiguration(
            available_wake_words=[
                AssistSatelliteWakeWord(word["id"], word["phrase"], ["en"])
                for word in self.tablet.wake_words
            ],
            active_wake_words=self.tablet.active_wake_words,
            max_active_wake_words=MAX_WAKE_WORDS,
        )

    async def async_set_configuration(
        self, config: AssistSatelliteConfiguration
    ) -> None:
        """Change the wake words."""
        self.tablet.message("settings", active_wake_words=config.active_wake_words)
        self.tablet.active_wake_words = config.active_wake_words

    # ---- From the app ----

    @callback
    def start_run(
        self, run: int, wake_word: str | None, done: Callable[[], None]
    ) -> None:
        """Run the assistant with the audio that follows, then call done."""
        self._use_wake_word(wake_word)
        self.end_audio()
        self._audio_run = run
        queue = self._audio = asyncio.Queue()
        self.platform.config_entry.async_create_background_task(
            self.hass,
            self._run_pipeline(run, queue, wake_word, done),
            f"{self.entity_id}_run",
        )

    async def _run_pipeline(
        self,
        run: int,
        queue: asyncio.Queue[bytes],
        wake_word: str | None,
        done: Callable[[], None],
    ) -> None:
        async def audio() -> AsyncGenerator[bytes]:
            while chunk := await queue.get():
                yield chunk

        try:
            async with self._replacing:
                if run != self._audio_run:
                    return  # Already replaced by a newer one.
                self._run = 0
                await self._cancel_running_pipeline()
                self._run = run
            await self.async_accept_pipeline_from_satellite(
                audio(), wake_word_phrase=wake_word
            )
        except PipelineError as err:
            # For example: this assistant has no speech-to-text.
            _LOGGER.warning("The assistant could not start: %s", err.message)
            self._send_error(run, err.code, err.message)
        except Exception as err:  # noqa: BLE001 - the app must always get an answer
            _LOGGER.exception("The assistant stopped unexpectedly")
            self._send_error(run, "failed", str(err))
        finally:
            done()

    @callback
    def _send_error(self, run: int, code: str, message: str) -> None:
        if run == self._run and self.tablet.connected:
            self.tablet.message(
                "pipeline",
                run=run,
                event={"type": "error", "data": {"code": code, "message": message}},
            )

    @callback
    def add_audio(self, run: int, chunk: bytes) -> None:
        """Receive audio. An empty chunk ends the sentence."""
        if run == self._audio_run and self._audio is not None:
            self._audio.put_nowait(chunk)
            if not chunk:
                self._audio = None

    @callback
    def end_audio(self) -> None:
        """End the sentence."""
        if self._audio is not None:
            self._audio.put_nowait(b"")
            self._audio = None

    async def cancel_run(self) -> None:
        """Stop, because somebody closed the assistant."""
        self._run = self._audio_run = 0
        self.end_audio()
        async with self._replacing:
            await self._cancel_running_pipeline()
        if self._audio_run == 0:
            # Back to idle, and no answer for a question that is still open.
            self._internal_on_pipeline_event(PipelineEvent(PipelineEventType.RUN_END))
            self.tts_response_finished()

    @callback
    def announced(self, announcement: int) -> None:
        """Note that an announcement has finished playing."""
        if (
            announcement == self._announcement
            and self._announced
            and not self._announced.done()
        ):
            self._announced.set_result(None)

    @callback
    def disconnected(self) -> None:
        """Clean up after the connection is lost."""
        self._run = self._audio_run = 0
        self.end_audio()
        if self._announced and not self._announced.done():
            self._announced.set_exception(
                HomeAssistantError(f"{self.tablet.name} disconnected")
            )
        self.tts_response_finished()

    # ---- To the app ----

    def on_pipeline_event(self, event: PipelineEvent) -> None:
        """Forward what happens to the app."""
        if event.type is PipelineEventType.RUN_END and self._run == self._audio_run:
            self.end_audio()
        if self._run and self.tablet.connected:
            self.tablet.message(
                "pipeline",
                run=self._run,
                event={"type": event.type.value, "data": event.data},
            )

    async def async_announce(self, announcement: AssistSatelliteAnnouncement) -> None:
        """Speak, and wait until that is done."""
        await self._play(announcement, listen=False)

    async def async_start_conversation(
        self, start_announcement: AssistSatelliteAnnouncement
    ) -> None:
        """Speak, and listen for an answer."""
        await self._play(start_announcement, listen=True)

    async def _play(
        self, announcement: AssistSatelliteAnnouncement, listen: bool
    ) -> None:
        self._announcement = self.tablet.next_announcement()
        self._announced = self.hass.loop.create_future()
        self.tablet.message(
            "announce",
            announcement=self._announcement,
            text=announcement.message,
            url=announcement.media_id,
            before=announcement.preannounce_media_id,
            listen=listen,
        )
        try:
            async with asyncio.timeout(ANNOUNCE_TIMEOUT):
                await self._announced
        except TimeoutError as err:
            raise HomeAssistantError(f"{self.tablet.name} did not answer") from err
        finally:
            self._announced = None

    @callback
    def _timer(self, event: TimerEventType, timer: TimerInfo) -> None:
        if self.tablet.connected:
            self.tablet.message(
                "timer",
                event=event.value,
                timer={
                    "id": timer.id,
                    "name": timer.name,
                    "seconds_left": timer.seconds_left,
                    "total": timer.created_seconds,
                    "active": timer.is_active,
                },
            )
