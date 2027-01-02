"""WebSocket commands for the app."""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

import voluptuous as vol

from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .assist_satellite import TabletSatellite
from .const import MAX_WAKE_WORDS
from .tablet import Tablet, get_hub

WAKE_WORD = vol.Schema({vol.Required("id"): str, vol.Required("phrase"): str})


@callback
def async_register(hass: HomeAssistant) -> None:
    """Register all commands."""
    websocket_api.async_register_command(hass, ws_connect)
    websocket_api.async_register_command(hass, ws_run)
    websocket_api.async_register_command(hass, ws_pipeline)
    websocket_api.async_register_command(hass, ws_report)


@websocket_api.websocket_command(
    {
        vol.Required("type"): "voice_satellite_android/connect",
        vol.Required("tablet"): vol.All(str, vol.Length(min=8, max=64)),
        vol.Required("name"): vol.All(str, vol.Length(min=1, max=100)),
        vol.Required("version"): str,
        vol.Required("wake_words"): vol.All(
            [WAKE_WORD], vol.Length(min=1, max=MAX_WAKE_WORDS)
        ),
        vol.Required("active_wake_words"): [str],
        vol.Required("muted"): bool,
        vol.Required("volume"): vol.All(int, vol.Range(0, 100)),
    }
)
@callback
def ws_connect(
    hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]
) -> None:
    """Connect a tablet. Messages for the app arrive as events of this command."""
    if (hub := get_hub(hass)) is None:
        connection.send_error(msg["id"], "not_loaded", "The integration is not loaded")
        return
    data = {k: v for k, v in msg.items() if k not in ("id", "type", "tablet")}
    tablet = hub.connect(msg["tablet"], data)

    def send(message: dict[str, Any]) -> None:
        connection.send_message(websocket_api.event_message(msg["id"], message))

    @callback
    def disconnect() -> None:
        # The app may already have a newer connection.
        if tablet.send is send:
            tablet.send = None
            if tablet.satellite:
                tablet.satellite.disconnected()
            if tablet.player:
                tablet.player.ended()
            tablet.changed()

    tablet.send = send
    connection.subscriptions[msg["id"]] = disconnect
    connection.send_result(msg["id"])
    tablet.changed()


def _with_satellite(
    handler: Callable[
        [websocket_api.ActiveConnection, dict[str, Any], Tablet, TabletSatellite], None
    ],
) -> Callable[[HomeAssistant, websocket_api.ActiveConnection, dict[str, Any]], None]:
    """Find the tablet that a command is about."""

    @callback
    def wrapper(
        hass: HomeAssistant,
        connection: websocket_api.ActiveConnection,
        msg: dict[str, Any],
    ) -> None:
        hub = get_hub(hass)
        tablet = hub.tablets.get(msg["tablet"]) if hub else None
        if tablet is None or tablet.satellite is None:
            connection.send_error(msg["id"], "not_ready", "The tablet is not ready yet")
            return
        handler(connection, msg, tablet, tablet.satellite)

    return wrapper


def _run(
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
    tablet: Tablet,
    satellite: TabletSatellite,
) -> None:
    """Start the assistant. The result has the number that goes before the audio."""

    @callback
    def audio(_hass: Any, _connection: Any, chunk: bytes) -> None:
        satellite.add_audio(msg["run"], chunk)

    handler, unregister = connection.async_register_binary_handler(audio)
    connection.send_result(msg["id"], {"handler": handler})
    satellite.start_run(msg["run"], msg.get("wake_word"), unregister)


ws_run = websocket_api.websocket_command(
    {
        vol.Required("type"): "voice_satellite_android/run",
        vol.Required("tablet"): str,
        vol.Required("run"): vol.All(int, vol.Range(min=1)),
        vol.Optional("wake_word"): vol.Any(str, None),
    }
)(_with_satellite(_run))


def _pipeline(
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
    tablet: Tablet,
    satellite: TabletSatellite,
) -> None:
    """Return the assistant to use for typed text."""
    connection.send_result(
        msg["id"],
        {"pipeline": satellite.pipeline_for(None), "device": satellite.device_id},
    )


ws_pipeline = websocket_api.websocket_command(
    {
        vol.Required("type"): "voice_satellite_android/pipeline",
        vol.Required("tablet"): str,
    }
)(_with_satellite(_pipeline))


def _report(
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
    tablet: Tablet,
    satellite: TabletSatellite,
) -> None:
    """Receive what happened on the tablet."""
    if msg.get("played"):
        satellite.tts_response_finished()
    if msg.get("cancelled"):
        satellite.hass.async_create_task(satellite.cancel_run())
    if "announced" in msg:
        satellite.announced(msg["announced"])
        if tablet.player:
            tablet.player.ended(msg["announced"])
    for key in ("muted", "volume"):
        if key in msg:
            setattr(tablet, key, msg[key])
    if "active_wake_words" in msg:
        tablet.active_wake_words = msg["active_wake_words"]
    connection.send_result(msg["id"])
    tablet.changed()


ws_report = websocket_api.websocket_command(
    {
        vol.Required("type"): "voice_satellite_android/report",
        vol.Required("tablet"): str,
        vol.Optional("played"): bool,
        vol.Optional("cancelled"): bool,
        vol.Optional("announced"): int,
        vol.Optional("muted"): bool,
        vol.Optional("volume"): vol.All(int, vol.Range(0, 100)),
        vol.Optional("active_wake_words"): [str],
    }
)(_with_satellite(_report))
