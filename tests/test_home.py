"""Tests for what the app shows in the background: history, energy and the calendar."""

from __future__ import annotations

import asyncio
from datetime import date, timedelta
import json
import time

from homeassistant.components.homeassistant.exposed_entities import async_expose_entity
from homeassistant.core import CoreState, HomeAssistant, SupportsResponse
from homeassistant.helpers import entity_registry as er
from homeassistant.setup import async_setup_component
from homeassistant.util import dt as dt_util
import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry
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


def quarters(name: str, price: str, offset: int = 0) -> list[dict]:
    """Prices for each quarter of today, like the integrations give them."""
    day = dt_util.start_of_local_day()
    return [
        {name: (day + timedelta(minutes=15 * i)).isoformat(), price: round(0.1 + i / 1000 + offset, 3)}
        for i in range(96)
    ]


async def add_prices(hass: HomeAssistant) -> None:
    """A home battery, and sensors with a price that should not be taken."""
    money = {"unit_of_measurement": "EUR/kWh"}
    percent = {"unit_of_measurement": "%", "device_class": "battery"}
    hass.states.async_set(
        "sensor.batteries_state_of_capacity", "78", percent | {"friendly_name": "Batteries State of capacity"}
    )
    hass.states.async_set("sensor.my_injection_price", "0.03", money | {"today": quarters("start", "all_in")})
    hass.states.async_set("sensor.home_battery_power", "900", {"unit_of_measurement": "W", "device_class": "power"})


async def test_battery_and_price(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """The home battery is not the car, and a sensor can have the prices of today."""
    await add_house(hass)
    await add_prices(hass)
    rows = quarters("start", "all_in")
    hass.states.async_set("sensor.mega_current_price", "0.15", {"unit_of_measurement": "EUR/kWh", "today": rows})
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    seen = await snapshot(app, lambda h: len(h["energy"]) == 6)
    assert seen["energy"] == {
        "solar": 2.4, "use": 0.512, "ev": 3.7, "car": 61, "battery": 78, "price": 0.15
    }
    assert seen["price_unit"] == "€" and len(seen["prices"]) == 96
    start = dt_util.start_of_local_day().timestamp() * 1000
    assert seen["prices"][0] == [start, 0.1] and seen["prices"][95] == [start + 95 * 900000, 0.195]

    app.do("choices")
    lists = await app.until_key("choices")
    assert {"id": "sensor.mega_current_price", "n": "sensor.mega_current_price", "k": "price"} in lists["sensors"]


async def test_sleeping_tesla(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """A car with a name of its own, which is asleep. And a Powerwall is not a car."""
    assert await async_setup_component(hass, "config", {})
    assert await async_setup_component(hass, "history", {})
    registry = er.async_get(hass)
    percent = {"unit_of_measurement": "%", "device_class": "battery"}
    for name, before in (
        ("bliksem_usable_battery_level", "62"), ("bliksem_battery_level", "64"), ("my_home_percentage_charged", "80")
    ):
        sensor = registry.async_get_or_create("sensor", "tesla_fleet", name, suggested_object_id=name)
        hass.states.async_set(sensor.entity_id, before, percent | {"friendly_name": name.replace("_", " ")})
    await async_wait_recording_done(hass)
    hass.states.async_set("sensor.bliksem_battery_level", "unavailable", percent)
    await async_wait_recording_done(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    seen = await snapshot(app, lambda h: "car" in h["energy"])
    assert seen["energy"]["car"] == 64
    assert seen["energy"].get("battery") in (None, 80)

    hass.states.async_set("sensor.bliksem_battery_level", "70", percent)
    await snapshot(app, lambda h: h["energy"]["car"] == 70)
    hass.states.async_set("sensor.bliksem_battery_level", "unavailable", percent)
    hass.states.async_set("sensor.my_home_percentage_charged", "81", percent)
    await asyncio.sleep(1)
    home(app, rings=["light"])
    seen = await snapshot(app, lambda h: h["ready"] and "car" in h["energy"])
    assert seen["energy"]["car"] == 70


async def test_only_the_configuration(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Sensors are looked up once and kept. After that, only what is chosen is shown."""
    await add_house(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, energy={"ev": ""})
    stored = await app.until_key("stored")
    assert stored == {
        "ev": "", "use": "sensor.home_power", "solar": "sensor.solar_inverter_power", "car": "sensor.my_car_battery"
    }
    app.do("choices")
    lists = await app.until_key("choices")
    assert lists["energy"] == stored and lists["found"] and not lists["starting"]

    home(app, found=True, looked=3, energy={"use": "sensor.home_power"})
    seen = await snapshot(app, lambda h: h["ready"] and h["energy"] == {"use": 0.512})
    app.do("choices")
    assert (await app.until_key("choices"))["energy"] == {"use": "sensor.home_power"}
    assert seen["forecast"] == []

    app.do("find")
    assert (await app.until_key("stored"))["ev"] == "sensor.wallbox_power"
    await snapshot(app, lambda h: len(h["energy"]) == 4)


async def test_grid(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """The meter of the grid, also for somebody whose other sensors were already chosen."""
    await add_house(hass)
    power = {"unit_of_measurement": "W", "device_class": "power"}
    for name, value in (
        ("p1_meter_vermogen", "-1250"), ("p1_meter_vermogen_fase_1", "9"), ("p1_meter_piekverbruik", "6566"),
        ("emma_grid_export_power", "7"), ("energy_socket_active_power", "3"),
    ):
        hass.states.async_set(f"sensor.{name}", value, power)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app, found=True, energy={"use": "sensor.home_power"})
    assert await app.until_key("stored") == {"use": "sensor.home_power", "grid": "sensor.p1_meter_vermogen"}
    seen = await snapshot(app, lambda h: "grid" in h["energy"])
    assert seen["energy"] == {"use": 0.512, "grid": -1.25}


async def test_slow_history(hass: HomeAssistant, app, hass_access_token: str, monkeypatch) -> None:
    """A large home: energy and changes do not wait for the history of a whole day."""
    from homeassistant.components.history import websocket_api  # noqa: PLC0415

    real, asked = websocket_api._ws_get_significant_states, []

    def slow(*args):
        asked.append(1)
        time.sleep(4)
        return real(*args)

    monkeypatch.setattr(websocket_api, "_ws_get_significant_states", slow)
    await add_house(hass)
    for i in range(20):  # The kitchen is not one of the eight lights that changed last.
        hass.states.async_set(f"light.other_{i}", "on", {"friendly_name": f"Other {i}"})
    await async_wait_recording_done(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    sensors = {"use": "sensor.home_power", "grid": "tibber:wrong"}
    home(app, rings=["light"], found=True, looked=3, energy=sensors)
    async with asyncio.timeout(2):
        await snapshot(app, lambda h: h["energy"] == {"use": 0.512} and len(h["rings"]) == 8)
        hass.states.async_set("light.kitchen", "on", {"friendly_name": "Kitchen"})
        seen = await snapshot(app, lambda h: h["log"] and h["log"][0]["n"] == "Kitchen")
    assert seen["rings"][0]["id"] == "light.kitchen" and len(seen["rings"]) == 8

    # Another setting for energy does not start everything again.
    home(app, rings=["light"], found=True, looked=3, energy=sensors | {"solar": "sensor.solar_inverter_power"})
    async with asyncio.timeout(2):
        seen = await snapshot(app, lambda h: h["energy"].get("solar") == 2.4)
    assert seen["energy"]["use"] == 0.512 and seen["log"][0]["n"] == "Kitchen"
    await asyncio.sleep(4)
    hass.states.async_set("light.kitchen", "off", {"friendly_name": "Kitchen"})
    seen = await snapshot(app, lambda h: h["log"][0]["s"] == "off")
    assert len(asked) == 1
    kitchen = next(r for r in seen["rings"] if r["id"] == "light.kitchen")
    assert not kitchen["on"] and kitchen["p"][-1][1] > kitchen["p"][-1][0]
    others = [r for r in seen["rings"] if r["id"] != "light.kitchen"]
    assert all(r["on"] and r["p"][0][1] == 0 for r in others)


async def test_while_starting(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Home Assistant restarts: nothing is decided until all devices are there."""
    hass.set_state(CoreState.starting)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    app.do("choices")
    lists = await app.until_key("choices")
    assert lists["starting"] and not lists["found"] and lists["energy"] == {}
    await add_house(hass)
    hass.set_state(CoreState.running)
    await snapshot(app, lambda h: len(h["energy"]) == 4)
    assert not any("stored" in e and not e["stored"] for e in app.seen)


async def test_price_forms(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Other integrations: another form, a price for a MWh, and only numbers."""
    await add_house(hass)
    hass.states.async_set(
        "sensor.nordpool_kwh_be", "20",
        {"unit_of_measurement": "EUR/MWh", "raw_today": quarters("start", "value", 50)},
    )
    hass.states.async_set(
        "sensor.other", "1", {"unit_of_measurement": "ct/kWh", "prices_today": [i for i in range(24)]}
    )
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    seen = await snapshot(app, lambda h: h["prices"])
    assert seen["energy"]["price"] == 0.02 and abs(seen["prices"][0][1] - 0.0501) < 1e-9
    home(app, energy={"price": "sensor.other"})
    seen = await snapshot(app, lambda h: len(h["prices"]) == 24)
    assert seen["price_unit"] == "ct" and seen["prices"][23][1] == 23


async def test_nord_pool(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Nord Pool of Home Assistant itself has no list in the sensor, but answers a question."""
    await add_house(hass)
    assert await async_setup_component(hass, "config", {})
    entry = MockConfigEntry(domain="nordpool")
    entry.add_to_hass(hass)
    sensor = er.async_get(hass).async_get_or_create(
        "sensor", "nordpool", "be", suggested_object_id="nord_pool_be_current_price", config_entry=entry
    )
    hass.states.async_set(sensor.entity_id, "0.08", {"unit_of_measurement": "EUR/kWh"})
    asked = []

    async def prices(call):
        asked.append(dict(call.data))
        rows = quarters("start", "price")
        return {"NL": [], "BE": [r | {"price": r["price"] * 1000} for r in rows]}

    hass.services.async_register(
        "nordpool", "get_prices_for_date", prices, supports_response=SupportsResponse.ONLY
    )
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    seen = await snapshot(app, lambda h: len(h["prices"]) == 96)
    assert seen["energy"]["price"] == 0.08 and abs(seen["prices"][1][1] - 0.101) < 1e-9
    assert asked == [{"config_entry": entry.entry_id, "date": date.today().isoformat()}]


async def test_price_from_history(hass: HomeAssistant, app, hass_access_token: str) -> None:
    """Only a price for now: then what it was today."""
    await add_house(hass)
    for price in ("0.31", "0.28"):
        hass.states.async_set("sensor.electricity_price", price, {"unit_of_measurement": "EUR/kWh"})
    await async_wait_recording_done(hass)
    await connect(hass, app, hass_access_token, satellite=False)
    home(app)
    seen = await snapshot(app, lambda h: h["prices"])
    assert [p[1] for p in seen["prices"]] == [0.31, 0.28]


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
