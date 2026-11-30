"""Versioned availability and activity scheduling over Java-supplied snapshots."""
import re
from collections import Counter, defaultdict
from datetime import date
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

Version = Annotated[str, Field(pattern=r"^[a-f0-9]{64}$")]
Weeks = Annotated[int, Field(ge=0, lt=1 << 30)]
WEEK_SEGMENT = re.compile(r"([0-9]+)(?:\s*-\s*([0-9]+))?\s*周?\s*([单双]周?)?")
SEPARATORS = str.maketrans(",、–—~至", ";;----")


class Availability(BaseModel):
    schema_version: Literal[1]
    input_version: Version
    max_week: int = Field(ge=1, le=30)
    busy: list[Annotated[list[Weeks], Field(min_length=30, max_length=30)]] = Field(max_length=10_000)


class AvailabilityResult(BaseModel):
    schema_version: Literal[1] = 1
    input_version: Version
    free: list[list[Weeks]]


class Candidate(BaseModel):
    person: int = Field(ge=0)
    bound: bool


class TextCandidate(Candidate):
    weeks: str | None = Field(max_length=512)

    def available(self, week: int | None) -> bool:
        return teaching_week_allowed(self.weeks, week)


class MaskedCandidate(Candidate):
    free_week_mask: Weeks | None

    def available(self, week: int | None) -> bool:
        if self.free_week_mask is None:
            return True
        if week is None:
            raise ValueError("Semester Monday required for week-scoped availability")
        return 1 <= week <= 30 and bool(self.free_week_mask & (1 << (week - 1)))


class Slot[C: Candidate](BaseModel):
    day: date
    start: int = Field(ge=0, lt=86_400_000_000_000)
    end: int = Field(gt=0, le=86_400_000_000_000)
    candidates: list[C] = Field(max_length=20_000)


class Shift(BaseModel):
    day: date
    start: int | None
    end: int | None
    blocks_slot: bool
    busy: list[int]


class PlanningRequest[C: Candidate](BaseModel):
    schema_version: Literal[1]
    input_version: Version
    semester_start: date | None
    people_limit: int = Field(ge=0)
    slots: list[Slot[C]] = Field(max_length=4096)
    shifts: list[Shift] = Field(max_length=20_000)


Planning = PlanningRequest[TextCandidate]
MaskedPlanning = PlanningRequest[MaskedCandidate]


Reason = Literal["UNBOUND", "BUSY", "EXISTING_SHIFT", "INSUFFICIENT_CANDIDATES", "NO_TIMETABLE"]


class Selection(BaseModel):
    picked: list[int]
    unbound: list[int]
    conflicting: list[int]
    blocked: bool
    missing: int
    reasons: list[Reason]


class PlanningResult(BaseModel):
    schema_version: Literal[1] = 1
    input_version: Version
    slots: list[Selection]


def availability(request: Availability) -> AvailabilityResult:
    all_weeks = (1 << request.max_week) - 1
    return AvailabilityResult(input_version=request.input_version,
                              free=[[all_weeks & ~mask for mask in row] for row in request.busy])


def teaching_week_allowed(text: str | None, week: int | None) -> bool:
    if not text or not text.strip():
        return True
    if week is None:
        raise ValueError("Semester Monday required for week-scoped availability")
    for part in text.translate(SEPARATORS).split(";"):
        if match := WEEK_SEGMENT.fullmatch(part.strip()):
            lo = int(match[1])
            hi = int(match[2]) if match[2] is not None else lo
            parity = match[3]
            if min(lo, hi) <= week <= min(30, max(lo, hi)) and (
                not parity or (week % 2 == 1) == parity.startswith("单")
            ):
                return True
    return False


def overlaps(start: int, end: int, other_start: int | None, other_end: int | None) -> bool:
    return other_start is None or other_end is None or start < other_end and end > other_start


def plan(request: Planning | MaskedPlanning) -> PlanningResult:
    usage: Counter[int] = Counter()
    shifts = defaultdict(list)
    assignments = defaultdict(list)
    for shift in request.shifts:
        shifts[shift.day].append(shift)
    if request.semester_start and request.semester_start.weekday() != 0:
        raise ValueError("Semester start must be a Monday")

    selected = []
    for slot in request.slots:
        week = (slot.day - request.semester_start).days // 7 + 1 if request.semester_start else None
        free = {} if slot.day.weekday() >= 5 or week is not None and week < 1 else {
            c.person: c for c in slot.candidates if c.available(week)
        }
        colliding = [s for s in shifts[slot.day] if overlaps(slot.start, slot.end, s.start, s.end)]
        blocked = any(s.blocks_slot for s in colliding)
        busy = {person for s in colliding for person in s.busy}
        earlier = [picked for start, end, picked in assignments[slot.day]
                   if picked and overlaps(slot.start, slot.end, start, end)]
        blocked = blocked or bool(earlier)
        busy.update(person for picked in earlier for person in picked)
        unbound = [person for person, candidate in free.items() if not candidate.bound]
        conflicting = [person for person, candidate in free.items() if candidate.bound and person in busy]
        ranked = sorted((person for person, candidate in free.items() if candidate.bound and person not in busy),
                        key=lambda person: (usage[person], person))
        picked = [] if blocked else ranked[:request.people_limit or None]
        assignments[slot.day].append((slot.start, slot.end, picked))
        usage.update(picked)
        missing = max(0, request.people_limit - len(picked))
        reasons: list[Reason] = []
        if not free:
            reasons.append("NO_TIMETABLE")
        if unbound:
            reasons.append("UNBOUND")
        if conflicting:
            reasons.append("BUSY")
        if blocked:
            reasons.append("EXISTING_SHIFT")
        if missing:
            reasons.append("INSUFFICIENT_CANDIDATES")
        selected.append(Selection(picked=picked, unbound=unbound, conflicting=conflicting,
                                  blocked=blocked, missing=missing, reasons=reasons))
    return PlanningResult(input_version=request.input_version, slots=selected)


def router(auth) -> APIRouter:
    api = APIRouter(prefix="/internal/scheduling/v1", dependencies=[Depends(auth)])

    @api.post("/availability")
    def compute_availability(request: Availability) -> AvailabilityResult:
        return availability(request)

    @api.post("/activity")
    def compute_activity(request: Planning) -> PlanningResult:
        try:
            return plan(request)
        except ValueError as exc:
            raise HTTPException(422, str(exc)) from exc

    return api
