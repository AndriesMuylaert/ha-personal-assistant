"""Runs the app's real code against Home Assistant, so both sides are tested together."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncGenerator, AsyncIterable
import io
import json
from pathlib import Path
import subprocess
from typing import Any
import wave

from aiohttp.test_utils import TestServer
from homeassistant.components import conversation, stt, tts
from homeassistant.components.assist_pipeline import async_update_pipeline
from homeassistant.components.assist_pipeline.pipeline import (
    async_get_pipeline,
)
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import intent, llm
from homeassistant.setup import async_setup_component
import pytest
from pytest_homeassistant_custom_component.common import (
    MockConfigEntry,
    MockModule,
    mock_config_flow,
    mock_integration,
    mock_platform,
)
from homeassistant.config_entries import ConfigFlow

from custom_components.voice_satellite_android.const import DOMAIN

ROOT = Path(__file__).parents[1]
JAVA = ROOT / "android-app/app/src/main/java/be/sm08p/assistant"
JSON_JAR = Path("/usr/share/java/com.android.json.jar")


class FakeStt(stt.SpeechToTextEntity):
    """Understands whatever the test wants."""

    _attr_name = "Fake STT"
    _attr_unique_id = "fake_stt"
    text: str | None = "Turn on the kitchen light"
    received = b""
    supported_languages = ["en"]
    supported_formats = [stt.AudioFormats.WAV]
    supported_codecs = [stt.AudioCodecs.PCM]
    supported_bit_rates = [stt.AudioBitRates.BITRATE_16]
    supported_sample_rates = [stt.AudioSampleRates.SAMPLERATE_16000]
    supported_channels = [stt.AudioChannels.CHANNEL_MONO]

    async def async_process_audio_stream(
        self, metadata: stt.SpeechMetadata, stream: AsyncIterable[bytes]
    ) -> stt.SpeechResult:
        """Collect the audio."""
        self.received = b""
        async for chunk in stream:
            self.received += chunk
        return stt.SpeechResult(self.text, stt.SpeechResultState.SUCCESS)


class FakeTts(tts.TextToSpeechEntity):
    """Speaks silence."""

    _attr_name = "Fake TTS"
    _attr_unique_id = "fake_tts"
    _attr_default_language = "en"
    _attr_supported_languages = ["en"]

    def get_tts_audio(self, message: str, language: str, options: dict[str, Any]):
        """Return a short file."""
        file = io.BytesIO()
        with wave.open(file, "wb") as out:
            out.setnchannels(1)
            out.setsampwidth(2)
            out.setframerate(16000)
            out.writeframes(bytes(3200))
        return "wav", file.getvalue()


class FakeAgent(conversation.ConversationEntity):
    """An assistant that asks a question back."""

    _attr_name = "Fake agent"
    _attr_unique_id = "fake_agent"
    supported_languages = "*"

    def __init__(self) -> None:
        self.heard: list[tuple[str, str | None]] = []
        self.tools: list[dict[str, Any]] | None = None
        self.answer = "The light is on."

    async def _async_handle_message(self, user_input, chat_log):
        """Answer, and keep the conversation open when the answer is a question."""
        self.heard.append((user_input.text, chat_log.conversation_id))
        if self.tools is not None:
            return await self._use_tools(user_input, chat_log)
        answer = "Which room?" if "light" in user_input.text else "Done."

        async def stream():
            yield {"role": "assistant"}
            for word in answer.split(" "):
                yield {"content": word + " "}

        async for _ in chat_log.async_add_delta_content_stream(self.entity_id, stream()):
            pass
        response = intent.IntentResponse(language="en")
        response.async_set_speech(answer)
        return conversation.ConversationResult(
            response, chat_log.conversation_id, continue_conversation=answer[-1] == "?"
        )


    async def _use_tools(self, user_input, chat_log):
        """Switch devices like an AI assistant, and only return a text."""
        await chat_log.async_provide_llm_data(
            user_input.as_llm_context("fake"), "assist", None, None
        )
        tool = next(t.name for t in chat_log.llm_api.tools if t.name.endswith("HassTurnOn"))

        async def stream(*items):
            for item in items:
                yield item

        for number, args in enumerate(self.tools):
            call = llm.ToolInput(tool_name=tool, tool_args=args, id=str(number))
            deltas = stream({"role": "assistant"}, {"tool_calls": [call]})
            async for _ in chat_log.async_add_delta_content_stream(self.entity_id, deltas):
                pass
        deltas = stream({"role": "assistant"}, {"content": self.answer})
        async for _ in chat_log.async_add_delta_content_stream(self.entity_id, deltas):
            pass
        response = intent.IntentResponse(language="en")
        response.async_set_speech(self.answer)
        return conversation.ConversationResult(
            response, chat_log.conversation_id, continue_conversation=self.answer[-1] == "?"
        )


class Tablet:
    """The app, running in Java."""

    def __init__(self, process: asyncio.subprocess.Process, url: str) -> None:
        self.process = process
        self.url = url
        self.seen: list[dict[str, Any]] = []

    def do(self, command: str) -> None:
        """Do something on the tablet."""
        self.process.stdin.write(f"{command}\n".encode())

    async def until(self, **wanted: Any) -> dict[str, Any]:
        """Wait until the tablet reports these values."""
        try:
            async with asyncio.timeout(15):
                while line := await self.process.stdout.readline():
                    if not line.startswith(b"{"):
                        continue
                    event = json.loads(line)
                    self.seen.append(event)
                    assert "crash" not in event, event
                    if all(k in event and event[k] == v for k, v in wanted.items()):
                        return event
        except TimeoutError:
            pass
        raise AssertionError(f"Never saw {wanted}. Saw: {self.seen[-12:]}")


    async def until_key(self, key: str) -> Any:
        """Wait for the next report with this name."""
        async with asyncio.timeout(15):
            while line := await self.process.stdout.readline():
                if line.startswith(b"{") and key in (event := json.loads(line)):
                    return event[key]
        raise AssertionError(f"Never saw {key}")


@pytest.fixture(scope="session")
def java_classes(tmp_path_factory: pytest.TempPathFactory) -> str:
    """Compile the parts of the app that do not need Android."""
    # Android has org.json built in, plain Java needs it as a file.
    assert JSON_JAR.exists(), "Run: apt install libandroid-json-java"
    out = tmp_path_factory.mktemp("classes")
    sources = [*JAVA.glob("core/*.java"), *JAVA.glob("wake/*.java")]
    sources += (ROOT / "tests/java").glob("*.java")
    subprocess.run(["javac", "-nowarn", "-cp", JSON_JAR, "-d", out, *sources], check=True)
    return f"{out}:{JSON_JAR}"


@pytest.fixture(autouse=True)
def _allow_integration(enable_custom_integrations, socket_enabled) -> None:
    """Load this integration and allow connections to this computer."""


@pytest.fixture
async def voice(hass: HomeAssistant, tmp_path: Path, mock_tts_cache: None):
    """Set up Home Assistant with a voice assistant."""
    entities = {"stt": FakeStt(), "tts": FakeTts(), "conversation": FakeAgent()}

    async def setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
        await hass.config_entries.async_forward_entry_setups(entry, list(entities))
        return True

    mock_integration(hass, MockModule("fake", async_setup_entry=setup_entry))
    mock_platform(hass, "fake.config_flow")
    for domain, entity in entities.items():

        def platform(entity):
            async def setup(hass, entry, add):
                add([entity])

            return type("Platform", (), {"async_setup_entry": staticmethod(setup)})

        mock_platform(hass, f"fake.{domain}", platform(entity))
    assert await async_setup_component(hass, "homeassistant", {})
    for name in ("http", "api", "auth", "websocket_api", "conversation", "intent", "assist_pipeline", "input_boolean"):
        config = {"kitchen_light": {"name": "Kitchen light"}, "hall_light": {"name": "Hall light"}} if name == "input_boolean" else {}
        assert await async_setup_component(hass, name, {name: config})

    class Flow(ConfigFlow, domain="fake"):
        """Needed to add the fake services."""

    with mock_config_flow("fake", Flow):
        entry = MockConfigEntry(domain="fake")
        entry.add_to_hass(hass)
        assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    await async_update_pipeline(
        hass, async_get_pipeline(hass), stt_engine="stt.fake_stt", stt_language="en",
        tts_engine="tts.fake_tts", tts_language="en", tts_voice=None,
    )
    return entities


@pytest.fixture
def mock_tts_cache(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    """Do not write speech into the test configuration."""
    monkeypatch.setattr(
        "homeassistant.components.tts._init_tts_cache_dir", lambda hass, d: str(tmp_path)
    )


@pytest.fixture
async def use_agent(hass: HomeAssistant, voice):
    """Use the fake agent instead of the built-in one."""
    pipeline = async_get_pipeline(hass)
    await async_update_pipeline(
        hass, pipeline, conversation_engine="conversation.fake_agent"
    )
    return voice["conversation"]


@pytest.fixture
async def server(hass: HomeAssistant, voice) -> AsyncGenerator[str]:
    """Home Assistant on a real port."""
    # Like the real server: integrations can add pages while it runs.
    hass.http.app._router.freeze = lambda: None
    server = TestServer(hass.http.app)
    await server.start_server()
    await hass.async_start()
    yield f"http://127.0.0.1:{server.port}"
    await server.close()


@pytest.fixture
async def app(java_classes: str, server: str) -> AsyncGenerator[Tablet]:
    """The app, not logged in yet."""
    process = await asyncio.create_subprocess_exec(
        "java", "-Xshare:auto", "-cp", java_classes, "TestTablet",
        stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE,
    )
    yield Tablet(process, server)
    if process.returncode is None:
        process.kill()
        await process.wait()
    await asyncio.sleep(0.1)


@pytest.fixture
async def integration(hass: HomeAssistant, voice) -> MockConfigEntry:
    """Add the integration."""
    result = await hass.config_entries.flow.async_init(DOMAIN, context={"source": "user"})
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {})
    await hass.async_block_till_done()
    return result["result"]
