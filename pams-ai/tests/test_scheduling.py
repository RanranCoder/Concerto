import asyncio

import httpx
import pytest
from fastapi import HTTPException

from concerto_ai.api import create_app
from concerto_ai.scheduling import (
    Availability,
    Planning,
    availability,
    plan,
    teaching_week_allowed,
)

VERSION = "d" * 64
MONDAY = "2026-09-14"


def request(slots, shifts=(), start="2026-09-07"):
    return Planning.model_validate({
        "schema_version": 1, "input_version": VERSION, "semester_start": start, "people_limit": 1,
        "slots": slots, "shifts": list(shifts),
    })


def slot(start, end, people, day=MONDAY):
    return dict(day=day, start=start, end=end, candidates=[
        dict(person=person, weeks=weeks, bound=bound) for person, weeks, bound in people
    ])


def test_availability_preserves_empty_slots_odd_even_and_max_week():
    occupied = [(1 << 0) | (1 << 2), (1 << 30) - 1, *([0] * 28)]
    result = availability(Availability(schema_version=1, input_version=VERSION, max_week=30, busy=[occupied]))
    assert result.input_version == VERSION
    assert result.free[0][:3] == [(1 << 30) - 1 - 5, 0, (1 << 30) - 1]


@pytest.mark.parametrize(("text", "week", "expected"), [
    ("0", 1, False), ("2–12双；1", 4, False), ("2–12双;1", 4, True),
    ("13-1 单", 3, True), ("13-1 单", 4, False), ("9,11、14", 11, True), ("", 31, True),
])
def test_teaching_week_ranges(text, week, expected):
    assert teaching_week_allowed(text, week) == expected


def test_solver_blocks_overlap_and_ambiguous_people_and_keeps_adjacency():
    people = [(0, "2-4 双", True), (1, "1-4", True), (2, "1-4", False)]
    slots = [slot(100, 200, people), slot(150, 210, people), slot(200, 300, people),
             slot(100, 200, people, "2026-09-12"), slot(100, 200, people, "2026-08-31")]
    shift = dict(day=MONDAY, start=100, end=150, blocks_slot=False, busy=[0])
    result = plan(request(slots, [shift]))
    assert result.input_version == VERSION
    assert [s.picked for s in result.slots] == [[1], [], [0], [], []]
    assert result.slots[0].unbound == [2]
    assert result.slots[0].conflicting == [0]
    assert result.slots[1].blocked and "EXISTING_SHIFT" in result.slots[1].reasons
    assert result.slots[3].reasons == ["NO_TIMETABLE", "INSUFFICIENT_CANDIDATES"]


def test_semester_date_is_required_only_for_week_scoped_calendars():
    with pytest.raises(HTTPException):
        plan(request([slot(100, 200, [(0, "1-4", True)])], start=None))
    with pytest.raises(HTTPException):
        plan(request([], start="2026-09-08"))
    assert plan(request([slot(100, 200, [(0, None, True)])], start=None)).slots[0].picked == [0]


def test_scheduling_endpoints_enforce_identity_and_version(monkeypatch):
    secret = "isolated-test-token-" * 3
    monkeypatch.setenv("PAMS_AI_API_TOKEN", secret)

    async def check():
        transport = httpx.ASGITransport(app=create_app())
        async with httpx.AsyncClient(transport=transport, base_url="http://internal") as client:
            route = "/internal/scheduling/v1/activity"
            payload = request([]).model_dump(mode="json")
            assert (await client.post(route, json=payload)).status_code == 401
            headers = {"Authorization": "Bearer " + secret}
            assert (await client.post(route, json=payload | {"schema_version": 2}, headers=headers)).status_code == 422
            assert (await client.post(route, json=payload, headers=headers)).json()["input_version"] == VERSION

    asyncio.run(check())
