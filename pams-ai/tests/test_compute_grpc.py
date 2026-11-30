import asyncio
import subprocess

import grpc
import httpx
import pytest

from concerto.contracts.knowledge.v1 import knowledge_pb2 as kb
from concerto.contracts.knowledge.v1 import knowledge_pb2_grpc as kb_grpc
from concerto.contracts.scheduling.v1 import scheduling_pb2 as sched
from concerto.contracts.scheduling.v1 import scheduling_pb2_grpc as sched_grpc
from concerto_ai.api import create_app
from concerto_ai.compute_grpc import check_health, serve

TOKEN = "compute-fixture-" * 3
VERSION = "a" * 64
METADATA = (("authorization", "Bearer " + TOKEN),)
OPTIONS = dict(timeout=2, metadata=METADATA)


@pytest.fixture(scope="module")
def endpoint(tmp_path_factory):
    path = tmp_path_factory.mktemp("compute-tls")
    cert, key = path / "tls.crt", path / "tls.key"
    subprocess.run([
        "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1", "-subj", "/CN=compute-fixture",
        "-addext", "subjectAltName=IP:127.0.0.1", "-out", str(cert), "-keyout", str(key),
    ], check=True, capture_output=True)
    with serve("127.0.0.1:0", cert, key, TOKEN) as port:
        yield f"127.0.0.1:{port}", cert


@pytest.fixture
def clients(endpoint, monkeypatch):
    target, cert = endpoint
    monkeypatch.setenv("PAMS_AI_API_TOKEN", TOKEN)
    with grpc.secure_channel(target, grpc.ssl_channel_credentials(cert.read_bytes())) as channel:
        yield channel, create_app()


def post(app, path, payload):
    async def send():
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="https://internal",
                                     headers=dict(METADATA)) as http:
            return (await http.post("/internal/" + path, json=payload)).raise_for_status().json()

    return asyncio.run(send())


def test_scheduling_wire_parity(clients):
    channel, http = clients
    scheduling = sched_grpc.SchedulingServiceStub(channel)
    version = dict(schema_version=1, input_version=VERSION)
    busy = [[5, (1 << 30) - 1, *([0] * 28)]]
    available = scheduling.ComputeAvailability(sched.ComputeAvailabilityRequest(
        input_version=VERSION, max_week=30, busy=[sched.WeekMasks(masks=row) for row in busy],
    ), **OPTIONS)
    assert dict(schema_version=1, input_version=available.input_version,
                free=[list(row.masks) for row in available.free]) == post(
        http, "scheduling/v1/availability", version | dict(max_week=30, busy=busy),
    )

    day = sched.Date(year=2026, month=9, day=14)
    candidates = [sched.Candidate(person=0, bound=True), sched.Candidate(person=1, bound=True, free_week_mask=0),
                  sched.Candidate(person=2, bound=False, free_week_mask=10)]
    result = scheduling.PlanActivity(sched.PlanActivityRequest(
        input_version=VERSION, people_limit=1, semester_start=sched.Date(year=2026, month=9, day=7),
        slots=[sched.Slot(window=sched.TimeWindow(day=day, end_nanos=500), candidates=candidates)],
        shifts=[sched.ExistingShift(day=day, start_nanos=0, end_nanos=100, busy_people=[0])],
    ), **OPTIONS)
    legacy = post(http, "scheduling/v1/activity", version | dict(
        people_limit=1, semester_start="2026-09-07",
        slots=[dict(day="2026-09-14", start=0, end=500, candidates=[
            dict(person=person, bound=bound, weeks=weeks)
            for person, bound, weeks in [(0, True, None), (1, True, "0"), (2, False, "2–4 双")]
        ])],
        shifts=[dict(day="2026-09-14", start=0, end=100, busy=[0], blocks_slot=False)],
    ))
    assert result.input_version == legacy["input_version"]
    assert [dict(picked=list(slot.picked), unbound=list(slot.unbound), conflicting=list(slot.conflicting),
                 blocked=slot.blocked, missing=slot.missing,
                 reasons=[sched.UnassignedReason.Name(reason).removeprefix("UNASSIGNED_REASON_")
                          for reason in slot.reasons]) for slot in result.slots] == legacy["slots"]
    assert legacy["slots"][0]["conflicting"] == [0] and legacy["slots"][0]["unbound"] == [2]


def test_knowledge_wire_parity(clients):
    channel, http = clients
    knowledge = kb_grpc.KnowledgeComputeServiceStub(channel)
    query = dict(query="𠮷禾工作室的审批依据 Revision2026")
    result = knowledge.ExtractTerms(kb.ExtractTermsRequest(**query), **OPTIONS)
    assert dict(tokens=list(result.tokens), phrases=list(result.phrases)) == post(http, "knowledge/v1/terms", query)
    ranking = dict(limit=3, candidates=[
        dict(group=1, score=1.0, weight=0.7, title_only=False),
        dict(group=0, score=9.0, weight=1.0, title_only=True),
        dict(group=1, score=1.0, weight=1.0, title_only=False),
        dict(group=2, score=0.4, weight=1.0, title_only=False),
    ])
    assert list(knowledge.RankCandidates(kb.RankCandidatesRequest(**ranking), **OPTIONS).positions) == post(
        http, "knowledge/v1/rank", ranking,
    )
    markers = dict(markers=[3, -1, 1, 1, 900, 2, 0], count=3)
    assert list(knowledge.SelectCitations(kb.SelectCitationsRequest(**markers), **OPTIONS).markers) == post(
        http, "knowledge/v1/citations", markers,
    )
    sections = dict(sections=["", "𠮷" * 501, "末尾。"])
    windows = knowledge.ChunkSections(kb.ChunkSectionsRequest(**sections), **OPTIONS).windows
    assert [[window.section, window.start, window.end] for window in windows] == post(
        http, "knowledge/v1/chunks", sections,
    ) == [[1, 0, 500], [1, 430, 501], [2, 0, 3]]


def test_health_identity_and_invalid_input(endpoint, clients):
    target, cert = endpoint
    channel, _ = clients
    scheduling = sched_grpc.SchedulingServiceStub(channel)
    assert check_health(target, cert, TOKEN)
    for metadata, status in (
        ((), grpc.StatusCode.UNAUTHENTICATED),
        (METADATA + METADATA, grpc.StatusCode.UNAUTHENTICATED),
        (METADATA, grpc.StatusCode.INVALID_ARGUMENT),
    ):
        with pytest.raises(grpc.RpcError) as error:
            scheduling.ComputeAvailability(sched.ComputeAvailabilityRequest(), timeout=2, metadata=metadata)
        assert error.value.code() == status
    with grpc.secure_channel(target, grpc.ssl_channel_credentials(cert.read_bytes()),
                             options=(("grpc.ssl_target_name_override", "wrong.compute.invalid"),)) as wrong_name:
        with pytest.raises(grpc.RpcError):
            sched_grpc.SchedulingServiceStub(wrong_name).ComputeAvailability(
                sched.ComputeAvailabilityRequest(input_version=VERSION, max_week=1), **OPTIONS,
            )
