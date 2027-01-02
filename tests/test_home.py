"""Tests for what the app shows in the background: history, energy and the calendar."""

from __future__ import annotations

from datetime import timedelta
import json

from homeassistant.components.homeassistant.exposed_entities import async_expose_entity
from homeassistant.core import HomeAssistant
from homeassistant.setup import async_setup_component
from homeassistant.util import dt as dt_util
import pytest
from pytest_homeassistant_custom_component.components.recorder.common import (
    async_wait_recording_done,
)

from test_assistant import connect


@pytest.fixture(autouse=True)
def _allow_integration(recorder_mock, enable_custom_integrations, socket_enabled) -> None:
    """Also keep the history, like a real Home Assistant. It has to start before the rest."""


async def add_house(hass: HomeAssistant) -> None:
    """Some devices with a past."""
    for name in ("history", "calendar"):
        assert await async_setup_component(hass, name, {})
    power = {"unit_of_measurement": "W", "device_class": "power", "state_class": "measurement"}
    kitchen = {"friendly_name": "Kitchen"}
    hall = {"friendly_name": "Hall", "device_class": "motion"}
    for light in ("on", "off", "on", "off"):
        hass.states.async_set("light.kitchen", light, kitchen)
    hass.states.async_set("binary_sensor.hall", "off", hall)
    hass.states.async_set("binary_sensor.hall", "on", hall)
    hass.states.async_set("climate.home", "heat", {"friendly_name": "Heating", "hvac_action": "idle"})
    hass.states.async_set("climate.home", "heat", {"friendly_name": "Heating", "hvac_action": "heating"})
    hass.states.async_set("sensor.solar_inverter_power", "2400", power | {"friendly_name": "Inverter"})
    hass.states.async_set("sensor.home_power", "512", power | {"friendly_name": "Home power"})
    hass.states.async_set(
        "sensor.wallbox_power", "3.7", power | {"unit_of_measurement": "kW", "friendly_name": "Wallbox"}
    )
    hass.states.async_set(
        "sensor.my_car_battery", "61",
        {"unit_of_measurement": "%", "device_class": "battery", "friendly_name": "My car battery"},
    )
    hass.states.async_set(
        "sensor.phone_battery", "20",
        {"unit_of_measurement": "%", "device_class": "battery", "friendly_name": "Phone battery"},
    )
    await async_wait_recording_done(hass)


def home(app, **options) -> None:
    """Choose what to show."""
    app.do("home " + json.dumps({"on": True, **options}))


async def snapshot(app, check) -> dict:
    """Wait for a picture of the house that is complete."""
    while True:
        seen = await app.until_key("home")
        if check(seen):
            return seen


async def test_history_and_live(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """The rings show the past, and change along."""
    await add_house(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, rings=["light", "motion", "heat"])
    seen = await snapshot(app, lambda h: h["ready"] and len(h["energy"]) == 4)
    rings = {r["id"]: r for r in seen["rings"]}
    assert set(rings) == {"light.kitchen", "binary_sensor.hall", "climate.home"}
    assert len(rings["light.kitchen"]["p"]) == 2
    assert all(0 < start <= end for start, end in rings["light.kitchen"]["p"])
    assert rings["binary_sensor.hall"]["on"] and rings["binary_sensor.hall"]["p"][0][1] == 0
    assert len(rings["climate.home"]["p"]) == 1
    told = [(e["n"], e["s"]) for e in seen["log"]]
    assert ("Hall", "detected") in told and ("Kitchen", "off") in told
    # Found by their names. The phone is not a car.
    assert seen["energy"] == {"solar": 2.4, "use": 0.512, "ev": 3.7, "car": 61}

    hass.states.async_set("light.kitchen", "on", {"friendly_name": "Kitchen"})
    seen = await snapshot(app, lambda h: h["log"][0]["n"] == "Kitchen" and h["log"][0]["s"] == "on")
    light = next(r for r in seen["rings"] if r["id"] == "light.kitchen")
    assert light["on"] and len(light["p"]) == 3 and light["p"][-1][1] == 0

    hass.states.async_set("climate.home", "heat", {"friendly_name": "Heating", "hvac_action": "heating", "x": 1})
    hass.states.async_set("climate.home", "heat", {"friendly_name": "Heating", "hvac_action": "idle", "x": 1})
    await snapshot(app, lambda h: not next(r for r in h["rings"] if r["k"] == "heat")["on"])


async def test_own_choices(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Sensors can be chosen, left out, or switched off together."""
    await add_house(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, rings=[], energy={"use": "sensor.wallbox_power", "ev": ""})
    seen = await snapshot(app, lambda h: "use" in h["energy"])
    assert seen["energy"]["use"] == 3.7 and "ev" not in seen["energy"] and seen["rings"] == []
    home(app, rings=["light"], no_energy=True)
    seen = await snapshot(app, lambda h: h["rings"])
    assert seen["energy"] == {}
    app.do("choices")
    lists = await app.until_key("choices")
    assert {"id": "sensor.home_power", "n": "Home power", "k": "power"} in lists["sensors"]


async def test_energy_dashboard(hass: HomeAssistant, app, hass_access_token: str, monkeypatch) -> None:
    """The Energy dashboard goes before names, and gives the forecast."""
    await add_house(hass)
    assert await async_setup_component(hass, "energy", {})
    from homeassistant.components.energy import websocket_api  # noqa: PLC0415
    from homeassistant.components.energy.data import async_get_manager  # noqa: PLC0415
    from pytest_homeassistant_custom_component.common import MockConfigEntry  # noqa: PLC0415

    hours = {"2027-01-02T11:00:00+01:00": 900, "2027-01-02T12:00:00+01:00": 1500}
    entry = MockConfigEntry(domain="fake_forecast")
    entry.add_to_hass(hass)

    async def platforms(hass):
        async def forecast(hass, entry_id):
            return {"wh_hours": hours}

        return {"fake_forecast": forecast}

    monkeypatch.setattr(websocket_api, "async_get_energy_platforms", platforms)
    manager = await async_get_manager(hass)
    await manager.async_update({"energy_sources": [{
        "type": "solar", "stat_energy_from": "sensor.solar_energy",
        "config_entry_solar_forecast": [entry.entry_id],
    }]})
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, rings=["light"])
    seen = await snapshot(app, lambda h: h["forecast"])
    assert dict(seen["forecast"]) == hours


async def test_calendar(hass: HomeAssistant, app, hass_access_token: str, tmp_path, monkeypatch) -> None:
    """Appointments of the chosen calendars."""
    from pytest_homeassistant_custom_component.common import MockConfigEntry  # noqa: PLC0415

    await add_house(hass)
    monkeypatch.setattr("homeassistant.components.local_calendar.STORAGE_PATH", f"{tmp_path}/{{key}}.ics")
    entry = MockConfigEntry(domain="local_calendar", data={"calendar_name": "Family", "storage_key": "family"})
    entry.add_to_hass(hass)
    assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    start = dt_util.now().replace(microsecond=0) + timedelta(hours=1)
    await hass.services.async_call("calendar", "create_event", {
        "entity_id": "calendar.family", "summary": "Dentist",
        "start_date_time": start.isoformat(), "end_date_time": (start + timedelta(hours=1)).isoformat(),
    }, blocking=True)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, rings=["light"], calendars=["calendar.family", "calendar.gone"])
    seen = await snapshot(app, lambda h: h["events"])
    assert seen["events"][0]["title"] == "Dentist" and seen["events"][0]["c"] == 0
    assert dt_util.parse_datetime(seen["events"][0]["start"]) == start


async def test_kinds_of_devices(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Only the chosen kinds become buttons."""
    from pytest_homeassistant_custom_component.common import MockConfigEntry  # noqa: PLC0415

    await add_house(hass)
    hass.states.async_set("media_player.tv", "playing", {"friendly_name": "TV"})
    hass.states.async_set("camera.door", "idle", {"friendly_name": "Front door"})
    for entity in ("light.kitchen", "media_player.tv", "camera.door"):
        async_expose_entity(hass, "conversation", entity, True)
    entry = MockConfigEntry(domain="mcp_server", data={"llm_hass_api": ["assist"]})
    entry.add_to_hass(hass)
    assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    await connect(hass, app, hass_access_token, satellite=False)
    app.do("count")
    counted = await app.until_key("counted")
    assert counted["problem"] == ""
    assert {"light": 1, "media_player": 1, "camera": 1}.items() <= counted["counts"].items()
    app.do("domains media_player,camera")
    app.do("open")
    while True:
        seen = await app.until(phase="LISTENING")
        if seen["tiles"]:
            break
    assert seen["tiles"] == ["TV=playing", "Front door=idle"]
