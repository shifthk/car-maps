"""End-to-end: the app's HTTP calls, the entities and the actions."""

import asyncio

import pytest
from pytest_homeassistant_custom_component.common import MockConfigEntry

from homeassistant.core import HomeAssistant
from homeassistant.exceptions import ServiceValidationError
from homeassistant.helpers import device_registry as dr
from homeassistant.setup import async_setup_component

DOMAIN = "car_maps"


async def _add_car(hass: HomeAssistant, title="Zeekr") -> MockConfigEntry:
    entry = MockConfigEntry(domain=DOMAIN, title=title, data={})
    entry.add_to_hass(hass)
    assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    return entry


@pytest.fixture
async def client(hass, hass_client):
    assert await async_setup_component(hass, "http", {})
    return await hass_client()


async def test_config_flow(hass: HomeAssistant) -> None:
    result = await hass.config_entries.flow.async_init(DOMAIN, context={"source": "user"})
    assert result["type"] == "form"
    result = await hass.config_entries.flow.async_configure(result["flow_id"], {"name": "Zeekr 7X"})
    assert result["type"] == "create_entry"
    assert result["title"] == "Zeekr 7X"


async def test_location_and_trip(hass: HomeAssistant, client) -> None:
    entry = await _add_car(hass)
    resp = await client.post(
        "/api/car_maps/update",
        json={
            "device_id": "abc",
            "app_version": "3.1",
            "location": {"latitude": 22.28, "longitude": 114.16, "accuracy": 8, "speed": 10, "heading": 90},
            "navigation": {
                "active": True,
                "destination": "Airport",
                "latitude": 22.31,
                "longitude": 113.92,
                "arrival": 1900000000,
                "distance": 32500,
                "duration": 1800,
                "next": "Turn left onto Queen's Road",
            },
        },
    )
    assert resp.status == 200
    assert (await resp.json())["car"] == "Zeekr"
    await hass.async_block_till_done()
    assert entry.data["device_id"] == "abc"

    tracker = hass.states.get("device_tracker.zeekr")
    assert tracker.attributes["latitude"] == 22.28
    assert tracker.attributes["gps_accuracy"] == 8
    assert tracker.attributes["speed"] == 36.0
    assert hass.states.get("sensor.zeekr_speed").state == "36.0"
    assert hass.states.get("sensor.zeekr_destination").state == "Airport"
    assert hass.states.get("sensor.zeekr_distance_remaining").state == "32.5"
    assert hass.states.get("sensor.zeekr_time_remaining").state == "30"
    assert hass.states.get("sensor.zeekr_arrival_time").state.startswith("2030-03-17")
    assert hass.states.get("sensor.zeekr_next_instruction").state == "Turn left onto Queen's Road"
    assert hass.states.get("binary_sensor.zeekr_navigating").state == "on"
    assert hass.states.get("binary_sensor.zeekr_connected").state == "on"

    # Trip over: the trip sensors go blank.
    await client.post("/api/car_maps/update", json={"device_id": "abc", "navigation": {"active": False}})
    await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.zeekr_navigating").state == "off"
    assert hass.states.get("sensor.zeekr_destination").state == "unknown"
    assert hass.states.get("device_tracker.zeekr").attributes["latitude"] == 22.28


async def test_navigate_reaches_waiting_poll(hass: HomeAssistant, client) -> None:
    await _add_car(hass)
    poll = asyncio.ensure_future(client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 10}))
    await asyncio.sleep(0.2)
    assert not poll.done()
    await hass.services.async_call(DOMAIN, "navigate", {"destination": "IKEA Kowloon Bay"}, blocking=True)
    resp = await asyncio.wait_for(poll, 5)
    body = await resp.json()
    [cmd] = body["commands"]
    assert cmd["type"] == "navigate" and cmd["query"] == "IKEA Kowloon Bay" and cmd["start"] is True
    assert hass.states.get("text.zeekr_send_destination").state == "IKEA Kowloon Bay"

    # Not confirmed yet: sent again. Confirmed with after=id: gone.
    again = await (await client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 0})).json()
    assert [c["id"] for c in again["commands"]] == [cmd["id"]]
    done = await (
        await client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 0, "after": cmd["id"]})
    ).json()
    assert done["commands"] == []


async def test_navigate_to_zone_and_newest_wins(hass: HomeAssistant, client) -> None:
    await _add_car(hass)
    hass.states.async_set("zone.work", "0", {"latitude": 22.3, "longitude": 114.2, "friendly_name": "Work"})
    hass.states.async_set("person.sam", "Work", {"friendly_name": "Sam"})
    await hass.services.async_call(DOMAIN, "navigate", {"latitude": 1, "longitude": 2}, blocking=True)
    await hass.services.async_call(
        DOMAIN, "navigate", {"entity_id": "person.sam", "start": False}, blocking=True
    )
    body = await (await client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 0})).json()
    [cmd] = body["commands"]
    assert (cmd["latitude"], cmd["longitude"], cmd["name"], cmd["start"]) == (22.3, 114.2, "Sam", False)

    await hass.services.async_call("button", "press", {"entity_id": "button.zeekr_stop_navigation"}, blocking=True)
    body = await (await client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 0})).json()
    assert [c["type"] for c in body["commands"]] == ["stop"]


async def test_text_entity_sends(hass: HomeAssistant, client) -> None:
    await _add_car(hass)
    await hass.services.async_call(
        "text", "set_value", {"entity_id": "text.zeekr_send_destination", "value": "Home"}, blocking=True
    )
    body = await (await client.get("/api/car_maps/commands", params={"device_id": "abc", "wait": 0})).json()
    assert body["commands"][0]["query"] == "Home"


async def test_bad_navigate_calls(hass: HomeAssistant) -> None:
    await _add_car(hass)
    with pytest.raises(ServiceValidationError):
        await hass.services.async_call(DOMAIN, "navigate", {}, blocking=True)
    with pytest.raises(ServiceValidationError):
        await hass.services.async_call(
            DOMAIN, "navigate", {"destination": "x", "latitude": 1, "longitude": 2}, blocking=True
        )
    with pytest.raises(ServiceValidationError):
        await hass.services.async_call(DOMAIN, "navigate", {"latitude": 1}, blocking=True)


async def test_two_cars(hass: HomeAssistant, client) -> None:
    a = await _add_car(hass, "Car A")
    b = await _add_car(hass, "Car B")
    for device in ("one", "two"):
        resp = await client.post("/api/car_maps/update", json={"device_id": device})
        assert resp.status == 200
    assert a.data["device_id"] == "one" and b.data["device_id"] == "two"
    # A third app has no free entry.
    resp = await client.post("/api/car_maps/update", json={"device_id": "three"})
    assert resp.status == 404
    assert "Add one" in (await resp.json())["error"]

    with pytest.raises(ServiceValidationError):
        await hass.services.async_call(DOMAIN, "navigate", {"destination": "x"}, blocking=True)
    device = dr.async_get(hass).async_get_device(identifiers={(DOMAIN, b.entry_id)})
    await hass.services.async_call(
        DOMAIN, "navigate", {"destination": "x", "device_id": device.id}, blocking=True
    )
    got_a = await (await client.get("/api/car_maps/commands", params={"device_id": "one", "wait": 0})).json()
    got_b = await (await client.get("/api/car_maps/commands", params={"device_id": "two", "wait": 0})).json()
    assert got_a["commands"] == [] and len(got_b["commands"]) == 1


async def test_reinstalled_app_takes_over_single_car(hass: HomeAssistant, client) -> None:
    entry = await _add_car(hass)
    await client.post("/api/car_maps/update", json={"device_id": "old"})
    resp = await client.post("/api/car_maps/update", json={"device_id": "new"})
    assert resp.status == 200
    assert entry.data["device_id"] == "new"


async def test_needs_token(hass: HomeAssistant, aiohttp_client) -> None:
    await _add_car(hass)
    assert await async_setup_component(hass, "http", {})
    raw = await aiohttp_client(hass.http.app)
    resp = await raw.post("/api/car_maps/update", json={"device_id": "abc"})
    assert resp.status == 401
