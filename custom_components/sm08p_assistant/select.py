"""Choose the assistant for each wake word, and how long to wait after you stop talking."""

from __future__ import annotations

from homeassistant.components.assist_pipeline import (
    AssistPipelineSelect,
    VadSensitivitySelect,
)
from homeassistant.components.select import SelectEntityDescription
from homeassistant.const import EntityCategory
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .const import DOMAIN
from .entity import device_info
from .tablet import AssistantConfigEntry, Tablet


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AssistantConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add the lists for each tablet."""

    def add(tablet: Tablet) -> None:
        async_add_entities([PauseSelect(hass, tablet)])
        added = 0

        @callback
        def add_wake_words() -> None:
            """Add the wake words that are new, also after an update of the app."""
            nonlocal added
            new = list(enumerate(tablet.wake_words))[added:]
            if new:
                added = len(tablet.wake_words)
                async_add_entities(
                    WakeWordPipelineSelect(hass, tablet, i, word["phrase"])
                    for i, word in new
                )

        add_wake_words()
        entry.async_on_unload(tablet.listen(add_wake_words))

    entry.runtime_data.add_platform(add)


class WakeWordPipelineSelect(AssistPipelineSelect):
    """The assistant that answers after a wake word."""

    _attr_has_entity_name = True

    def __init__(
        self, hass: HomeAssistant, tablet: Tablet, index: int, phrase: str
    ) -> None:
        """Link the list to a wake word."""
        super().__init__(hass, DOMAIN, tablet.tablet_id)
        key = "pipeline" if index == 0 else f"pipeline_{index + 1}"
        self.entity_description = SelectEntityDescription(
            key=key,
            translation_key="assistant",
            translation_placeholders={"wake_word": phrase},
            entity_category=EntityCategory.CONFIG,
        )
        self._attr_unique_id = f"{tablet.tablet_id}-{key}"
        self._attr_device_info = device_info(tablet)


class PauseSelect(VadSensitivitySelect):
    """How long a silence ends the sentence."""

    _attr_has_entity_name = True

    def __init__(self, hass: HomeAssistant, tablet: Tablet) -> None:
        """Link the list to its tablet."""
        super().__init__(hass, tablet.tablet_id)
        self._attr_device_info = device_info(tablet)
