"""Tests for the integration and the app together."""

from __future__ import annotations

import asyncio

from homeassistant.components.assist_pipeline import async_update_pipeline
from homeassistant.components.assist_pipeline.pipeline import async_get_pipeline
from homeassistant.components.homeassistant.exposed_entities import (
    async_expose_entity,
    async_should_expose,
)
from homeassistant.core import HomeAssistant
from homeassistant.helpers import area_registry as ar, device_registry as dr, entity_registry as er, intent
from homeassistant.setup import async_setup_component
import pytest

from custom_components.voice_satellite_android.const import DOMAIN

SATELLITE = "assist_satellite.hall_tablet"


def tablet_device(hass: HomeAssistant) -> dr.DeviceEntry:
    """Find the tablet in Home Assistant."""
    wanted = (DOMAIN, "test-tablet-1")
    entry = hass.config_entries.async_entries(DOMAIN)[0]
    devices = dr.async_entries_for_config_entry(dr.async_get(hass), entry.entry_id)
    return next(d for d in devices if wanted in d.identifiers)


async def connect(hass: HomeAssistant, app, token: str, satellite: bool = True) -> None:
    """Log in with a token and wait for the connection."""
    app.do(f"token {app.url} {token}")
    await app.until(login=True)
    app.do("start")
    await app.until(satellite=satellite, connected=True)
    await hass.async_block_till_done()


async def talk(hass: HomeAssistant, app, wake: str) -> None:
    """Say something after a wake word."""
    app.do(f"wake {wake}".strip())
    for _ in range(5):
        app.do("audio 1000")
    await app.until(phase="LISTENING")
    app.do("finish")


async def test_password_login(hass: HomeAssistant, app, local_auth, hass_admin_user) -> None:
    """A user can log in with a name and password, and the login survives a restart."""
    await hass.async_add_executor_job(local_auth.data.add_auth, "anna", "secret")
    credentials = await local_auth.async_get_or_create_credentials({"username": "anna"})
    await hass.auth.async_link_user(hass_admin_user, credentials)
    app.do(f"login {app.url} anna wrong")
    await app.until(login="WRONG_PASSWORD")
    app.do(f"login {app.url} anna secret")
    await app.until(login="DONE")
    app.do("start")
    await app.until(connected=True)
    app.do("logout")
    await app.until(logout=True)


async def test_wrong_token(hass: HomeAssistant, app) -> None:
    """A wrong token is refused."""
    app.do(f"token {app.url} nonsense")
    await app.until(login=False)


async def test_voice_with_integration(
    hass: HomeAssistant, app, integration, voice, use_agent, hass_access_token
) -> None:
    """A whole conversation, with a question back."""
    await connect(hass, app, hass_access_token)
    assert hass.states.get(SATELLITE).state == "idle"
    device = tablet_device(hass)
    assert device.name == "Hall tablet"

    await talk(hass, app, "Hey Jarvis")
    await app.until(heard="Turn on the kitchen light")
    speaking = await app.until(phase="SPEAKING")
    assert speaking["answer"].strip() == "Which room?"
    assert len(voice["stt"].received) == 5 * 3200

    # It listens again by itself, in the same conversation.
    await app.until(phase="LISTENING")
    voice["stt"].text = "The kitchen"
    app.do("audio 1000")
    app.do("finish")
    await app.until(phase="SPEAKING", answer="Done.")
    await app.until(phase="SHOWING")
    await asyncio.sleep(0.3)
    assert hass.states.get(SATELLITE).state == "idle"
    assert [text for text, _ in use_agent.heard] == ["Turn on the kitchen light", "The kitchen"]
    assert use_agent.heard[0][1] == use_agent.heard[1][1]
    await app.until(phase="HIDDEN")


async def test_voice_without_integration(
    hass: HomeAssistant, app, voice, use_agent, hass_access_token
) -> None:
    """The app also works alone."""
    await connect(hass, app, hass_access_token, satellite=False)
    await talk(hass, app, "Hey Home")
    await app.until(heard="Turn on the kitchen light")
    await app.until(phase="SPEAKING")
    assert len(voice["stt"].received) == 5 * 3200
    await app.until(phase="LISTENING")
    voice["stt"].text = "The kitchen"
    app.do("audio 1000")
    app.do("finish")
    await app.until(phase="SPEAKING", answer="Done.")
    assert use_agent.heard[0][1] == use_agent.heard[1][1]


@pytest.mark.parametrize("satellite", [True, False])
async def test_home_control_and_tiles(
    hass: HomeAssistant, app, voice, satellite, hass_access_token
) -> None:
    """The built-in assistant switches a device, which appears on the screen."""
    async_expose_entity(hass, "conversation", "input_boolean.kitchen_light", True)
    if satellite:
        await hass.config_entries.flow.async_init(
            DOMAIN, context={"source": "user"}, data={}
        )
        await hass.async_block_till_done()
    await connect(hass, app, hass_access_token, satellite=satellite)
    app.do("ask turn on Kitchen light")
    shown = await app.until(tiles=["Kitchen light=on"])
    assert shown["problem"] == "NONE"
    assert hass.states.get("input_boolean.kitchen_light").state == "on"
    app.do("toggle 0")
    await app.until(tiles=["Kitchen light=off"])
    assert hass.states.get("input_boolean.kitchen_light").state == "off"


async def test_tiles_from_ai(hass: HomeAssistant, app, integration, use_agent, hass_access_token) -> None:
    """An AI assistant only answers with text. What its tools switched still appears."""
    for name in ("kitchen_light", "hall_light"):
        async_expose_entity(hass, "conversation", f"input_boolean.{name}", True)
    await connect(hass, app, hass_access_token)
    use_agent.tools = [{"name": "Kitchen light"}, {"name": "Hall light"}]
    app.do("ask turn on everything")
    await app.until(tiles=["Kitchen light=on", "Hall light=on"], answer="The light is on.")
    app.do("toggle 1")
    await app.until(tiles=["Kitchen light=on", "Hall light=off"])
    await asyncio.sleep(2)
    assert app.seen[-1]["tiles"] == ["Kitchen light=on", "Hall light=off"]


async def test_tiles_stay_for_a_question_back(
    hass: HomeAssistant, app, integration, use_agent, hass_access_token
) -> None:
    """The assistant asks something and listens: the device is still there to tap."""
    async_expose_entity(hass, "conversation", "input_boolean.kitchen_light", True)
    await connect(hass, app, hass_access_token)
    use_agent.tools = [{"name": "Kitchen light"}]
    use_agent.answer = "The light is on. Anything else?"
    await talk(hass, app, "Hey Jarvis")
    await app.until(tiles=["Kitchen light=on"], phase="SPEAKING")
    await app.until(tiles=["Kitchen light=on"], phase="LISTENING")


async def test_slow_device(hass: HomeAssistant, app, voice, hass_access_token) -> None:
    """A lamp that reports late is not shown as off forever."""
    async_expose_entity(hass, "conversation", "input_boolean.kitchen_light", True)
    await connect(hass, app, hass_access_token, satellite=False)
    app.do("ask turn on Kitchen light")
    await app.until(tiles=["Kitchen light=on"])
    hass.states.async_set("input_boolean.kitchen_light", "off")
    await app.until(tiles=["Kitchen light=off"])


async def test_tiles_by_name_or_room(
    hass: HomeAssistant, app, integration, use_agent, hass_access_token
) -> None:
    """Nothing says what was switched: then the named device, or the named room."""
    room = ar.async_get(hass).async_create("Kitchen")
    er.async_get(hass).async_update_entity("input_boolean.kitchen_light", area_id=room.id)
    for name in ("kitchen_light", "hall_light"):
        async_expose_entity(hass, "conversation", f"input_boolean.{name}", True)
    result = await hass.config_entries.flow.async_init("mcp_server", context={"source": "user"})
    fields = {"llm_hass_api": ["assist"]} if result["data_schema"] else {}
    await hass.config_entries.flow.async_configure(result["flow_id"], fields)
    await hass.async_block_till_done()
    await connect(hass, app, hass_access_token)
    use_agent.tools = []
    use_agent.answer = "Done."
    app.do("ask turn on the light in the kitchen!")
    await app.until(tiles=["Kitchen light=off"])
    app.do("ask is the HALL light on")
    await app.until(tiles=["Hall light=off"])
    app.do("ask what is the time")
    await app.until(answer="Done.")
    await asyncio.sleep(1)
    assert app.seen[-1]["tiles"] == []


async def test_mcp(hass: HomeAssistant, app, integration, voice, hass_access_token) -> None:
    """Opening by touch shows devices from the MCP server, and switches them through it."""
    async_expose_entity(hass, "conversation", "input_boolean.kitchen_light", True)
    await connect(hass, app, hass_access_token)
    app.do("open")
    await app.until(phase="LISTENING")
    await asyncio.sleep(1)
    app.do("close")
    hidden = await app.until(phase="HIDDEN")
    assert hidden["mcp"] is False  # Not installed yet.

    result = await hass.config_entries.flow.async_init("mcp_server", context={"source": "user"})
    fields = {"llm_hass_api": ["assist"]} if result["data_schema"] else {}
    result = await hass.config_entries.flow.async_configure(result["flow_id"], fields)
    assert result["type"] == "create_entry", result
    await hass.async_block_till_done()
    app.do("open")
    await app.until(tiles=["Kitchen light=off"])
    app.do("toggle 0")
    await app.until(tiles=["Kitchen light=on"], phase="SHOWING")
    assert hass.states.get("input_boolean.kitchen_light").state == "on"


async def test_announce_and_ask(
    hass: HomeAssistant, app, integration, voice, hass_access_token
) -> None:
    """Announcements are spoken, and questions return the answer."""
    await connect(hass, app, hass_access_token)
    await hass.services.async_call(
        "assist_satellite", "announce",
        {"entity_id": SATELLITE, "message": "Dinner is ready"}, blocking=True,
    )
    played = await app.until(phase="SHOWING", answer="Dinner is ready")
    assert played
    urls = next(e["play"] for e in app.seen if "play" in e)
    assert len(urls) == 2 and all(u.startswith(app.url) for u in urls)

    voice["stt"].text = "yes please"
    question = hass.async_create_task(
        hass.services.async_call(
            "assist_satellite", "ask_question",
            {
                "entity_id": SATELLITE,
                "question": "Close the blinds?",
                "answers": [{"id": "yes", "sentences": ["yes [please]"]}],
            },
            blocking=True, return_response=True,
        )
    )
    await app.until(phase="LISTENING")
    app.do("audio 1000")
    app.do("finish")
    assert (await question)["id"] == "yes"
    assert hass.states.get(SATELLITE).state == "idle"


async def test_media_player(
    hass: HomeAssistant, app, integration, hass_access_token, tmp_path
) -> None:
    """The assistant says what is played on the tablet."""
    player = "media_player.hall_tablet_media_player"

    async def call(service: str, **data) -> None:
        await hass.services.async_call(
            "media_player", service, {"entity_id": player, **data}, blocking=True
        )

    async def play(media: str) -> str:
        app.seen.clear()
        await call("play_media", media_content_id=media, media_content_type="music", announce=True)
        assert hass.states.get(player).state == "playing"
        return (await app.until_key("play"))[0]

    async def idle() -> None:
        async with asyncio.timeout(5):
            while hass.states.get(player).state != "idle":
                await asyncio.sleep(0.02)

    await connect(hass, app, hass_access_token)
    assert hass.states.get(player).attributes["supported_features"] & 0x100000  # Announce

    # The text is known for the speech of Home Assistant.
    url = await play("media-source://tts/tts.fake_tts?message=Dinner+is+ready%21")
    assert url.startswith(f"{app.url}/api/tts_proxy/")
    assert hass.states.get(player).attributes["media_title"] == "Dinner is ready!"
    await app.until(phase="SHOWING", answer="Dinner is ready!")
    await idle()
    assert "media_title" not in hass.states.get(player).attributes

    # Chime TTS: the volume, a file, and the old volume. Its text comes from its own action.
    async def say(_call) -> None:
        """Do nothing, the test plays the file."""

    hass.services.async_register("chime_tts", "say", say)
    (tmp_path / "chime tts.mp3").write_bytes(b"x")
    hass.config.media_dirs = {"local": str(tmp_path)}
    await hass.services.async_call(
        "chime_tts", "say",
        {"entity_id": [player], "message": "The <break time='1s'/> washing is done."}, blocking=True,
    )
    await call("volume_set", volume_level=0.42)
    await app.until(settings="null,42,null")
    assert hass.states.get(player).attributes["volume_level"] == 0.42
    url = await play("media-source://media_source/local/chime tts.mp3")
    assert url.startswith(f"{app.url}/media/local/chime%20tts.mp3?authSig=")
    await app.until(answer="The washing is done.")
    await idle()

    # Without a text, and from somewhere else. Stop, and something new in between.
    app.do("length 5000")
    assert await play("http://10.0.0.9/media/bell.mp3") == "http://10.0.0.9/media/bell.mp3"
    await play("http://10.0.0.9/other.mp3")
    await asyncio.sleep(0.3)
    assert hass.states.get(player).state == "playing"
    await call("media_stop")
    await app.until(phase="HIDDEN")
    await idle()

    # An announcement of the satellite takes over, and both end.
    await play("http://10.0.0.9/other.mp3")
    app.do("length 200")
    await hass.services.async_call(
        "assist_satellite", "announce", {"entity_id": SATELLITE, "message": "Hi"}, blocking=True
    )
    await idle()

    # The tablet does not offer itself as a device, until the user wants that.
    assert not async_should_expose(hass, "conversation", player)

    # Nobody says that it ended when the tablet is gone.
    app.do("length 5000")
    await play("http://10.0.0.9/other.mp3")
    app.process.kill()
    async with asyncio.timeout(5):
        while hass.states.get(player).state != "unavailable":
            await asyncio.sleep(0.05)


async def test_timer(hass: HomeAssistant, app, integration, hass_access_token) -> None:
    """Timers count down on the tablet, ring, and stop with a wake word."""
    await connect(hass, app, hass_access_token)
    device = tablet_device(hass)
    await intent.async_handle(
        hass, "test", intent.INTENT_START_TIMER,
        {"name": {"value": "eggs"}, "seconds": {"value": 2}}, device_id=device.id,
    )
    await app.until(timers=["eggs:2"])
    await app.until(alarm=True)
    app.do("wake Hey Jarvis")
    await app.until(timers=[])
    assert not any(e.get("phase") == "LISTENING" for e in app.seen)


async def test_entities(hass: HomeAssistant, app, integration, hass_access_token) -> None:
    """Settings work in both directions."""
    await connect(hass, app, hass_access_token)
    await hass.services.async_call(
        "switch", "turn_on", {"entity_id": "switch.hall_tablet_microphone_off"}, blocking=True
    )
    await app.until(settings="true,-1,null")
    await hass.services.async_call(
        "number", "set_value",
        {"entity_id": "number.hall_tablet_assistant_volume", "value": 55}, blocking=True,
    )
    await app.until(settings="null,55,null")
    app.do("mute")
    await asyncio.sleep(0.5)
    assert hass.states.get("number.hall_tablet_assistant_volume").state == "40"

    # Home Assistant cannot open the microphone while it is off.
    await hass.services.async_call(
        "button", "press", {"entity_id": "button.hall_tablet_start_listening"}, blocking=True
    )
    await asyncio.sleep(0.5)
    await hass.services.async_call(
        "switch", "turn_off", {"entity_id": "switch.hall_tablet_microphone_off"}, blocking=True
    )
    await app.until(settings="false,-1,null")
    assert not any(e.get("phase") == "LISTENING" for e in app.seen)
    await hass.services.async_call(
        "button", "press", {"entity_id": "button.hall_tablet_start_listening"}, blocking=True
    )
    await app.until(phase="LISTENING")
    app.do("close")
    await app.until(phase="HIDDEN")
    await asyncio.sleep(0.2)
    assert hass.states.get(SATELLITE).state == "idle"
    for word in ("hey_jarvis", "hey_home", "okay_nabu", "hey_mycroft"):
        assert hass.states.get(f"select.hall_tablet_assistant_for_{word}").state == "preferred"


async def test_second_assistant(
    hass: HomeAssistant, app, integration, voice, hass_access_token
) -> None:
    """Hey Home can use another assistant than Hey Jarvis."""
    from homeassistant.components.assist_pipeline.pipeline import (
        async_create_default_pipeline,
        async_get_pipelines,
    )

    await async_create_default_pipeline(
        hass, stt_engine_id="stt.fake_stt", tts_engine_id="tts.fake_tts", pipeline_name="Second"
    )
    await connect(hass, app, hass_access_token)
    await hass.services.async_call(
        "select", "select_option",
        {"entity_id": "select.hall_tablet_assistant_for_hey_home", "option": "Second"},
        blocking=True,
    )
    satellite = integration.runtime_data.tablets["test-tablet-1"].satellite
    second = next(p.id for p in async_get_pipelines(hass) if p.name == "Second")
    assert satellite.pipeline_for("Hey Home") == second
    assert satellite.pipeline_for("Hey Jarvis") is None


async def test_disconnect_and_reload(
    hass: HomeAssistant, app, integration, hass_access_token
) -> None:
    """Entities become unavailable, and come back after a reload."""
    await connect(hass, app, hass_access_token)
    app.process.kill()
    await app.process.wait()
    await asyncio.sleep(0.3)
    assert hass.states.get(SATELLITE).state == "unavailable"
    assert await hass.config_entries.async_reload(integration.entry_id)
    await hass.async_block_till_done()
    assert hass.states.get(SATELLITE).state == "unavailable"


async def test_no_speech_and_no_server(hass: HomeAssistant, app, voice, hass_access_token) -> None:
    """Silence closes the screen quietly, and a missing connection is explained."""
    voice["stt"].text = None
    app.do(f"token {app.url} {hass_access_token}")
    await app.until(login=True)
    app.do("wake Hey Jarvis")
    await app.until(phase="SHOWING", problem="NOT_CONNECTED")
    app.do("start")
    await app.until(connected=True)
    await talk(hass, app, "Hey Jarvis")
    await app.until(phase="HIDDEN", problem="NONE")


async def test_typed_question_without_voice(
    hass: HomeAssistant, app, voice, use_agent, hass_access_token
) -> None:
    """An assistant without text-to-speech still shows its answer."""
    await async_update_pipeline(
        hass, async_get_pipeline(hass), tts_engine=None, tts_language=None
    )
    await connect(hass, app, hass_access_token, satellite=False)
    app.do("ask Lock the door")
    await app.until(phase="SHOWING", answer="Done.", problem="NONE")


async def test_assistant_without_ears(
    hass: HomeAssistant, app, integration, voice, hass_access_token
) -> None:
    """A missing speech-to-text engine is explained, and nothing is left behind."""
    await connect(hass, app, hass_access_token)
    await async_update_pipeline(
        hass, async_get_pipeline(hass), stt_engine=None, stt_language=None
    )
    app.do("wake Hey Jarvis")
    await app.until(phase="SHOWING", problem="NO_SPEECH_TO_TEXT")
    assert hass.states.get(SATELLITE).state == "idle"


async def test_many_conversations(
    hass: HomeAssistant, app, integration, voice, hass_access_token
) -> None:
    """Interrupting again and again keeps working."""
    await connect(hass, app, hass_access_token)
    for _ in range(300):
        app.do("wake Hey Home")
        app.do("audio 1000")
        await asyncio.sleep(0.01)
    voice["stt"].text = "turn on Kitchen light"
    app.do("wake Hey Home")
    app.do("audio 1000")
    await asyncio.sleep(0.5)
    app.do("finish")
    await app.until(phase="SPEAKING")
    assert len(voice["stt"].received) == 3200
    await app.until(phase="SHOWING")
    await asyncio.sleep(0.2)


async def test_revoked_login(hass: HomeAssistant, app, hass_access_token) -> None:
    """The app asks to log in again when its access was removed."""
    await connect(hass, app, hass_access_token, satellite=False)
    token = hass.auth.async_validate_access_token(hass_access_token)
    hass.auth.async_remove_refresh_token(token)
    await app.until(connected=False)
    await asyncio.sleep(2)
    app.do("wake Hey Jarvis")
    await app.until(phase="SHOWING", problem="NOT_LOGGED_IN")


async def test_new_wake_words_after_update(
    hass: HomeAssistant, integration, app, hass_access_token
) -> None:
    """A tablet that was added with two wake words gets the others after an update."""
    words = [{"id": "hey_jarvis", "phrase": "Hey Jarvis"}, {"id": "hey_home", "phrase": "Hey Home"}]
    integration.runtime_data.connect(
        "test-tablet-1",
        {
            "name": "Hall tablet", "version": "1.0.0", "wake_words": words,
            "active_wake_words": ["hey_jarvis"], "muted": False, "volume": 80,
        },
    )
    await hass.async_block_till_done()
    assert await hass.config_entries.async_reload(integration.entry_id)
    await hass.async_block_till_done()
    assert hass.states.get("select.hall_tablet_assistant_for_hey_home")
    assert hass.states.get("select.hall_tablet_assistant_for_okay_nabu") is None
    await connect(hass, app, hass_access_token)
    assert hass.states.get("select.hall_tablet_assistant_for_hey_home").state == "preferred"
    assert hass.states.get("select.hall_tablet_assistant_for_okay_nabu").state == "preferred"
    assert hass.states.get("select.hall_tablet_assistant_for_hey_mycroft").state == "preferred"
