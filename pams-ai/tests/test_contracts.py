import asyncio
import json
from pathlib import Path
from uuid import uuid4

import httpx
import pytest
from jsonschema import Draft202012Validator, FormatChecker
from pydantic import ValidationError

from concerto_ai.api import create_app
from concerto_ai.contracts import Delivery, Lease, LeaseProof
from concerto_ai.worker import WorkerClient, execute

CONTRACTS = Path(__file__).resolve().parents[1] / "contracts"


def delivery():
    job = str(uuid4())
    return {
        "event_id": str(uuid4()), "job_id": job, "dispatch_version": 1,
        "org_id": 2, "type": "agent.chat.stub", "schema_version": 1, "trace_id": job,
    }


def test_queue_schema_and_openapi_share_the_worker_types():
    schema = json.loads((CONTRACTS / "agent-dispatch-v1.schema.json").read_bytes())
    openapi = json.loads((CONTRACTS / "internal-v1.openapi.json").read_bytes())
    assert {k: v for k, v in schema.items() if not k.startswith("$")} == Delivery.model_json_schema()
    for model in (Delivery, Lease, LeaseProof):
        assert openapi["components"]["schemas"][model.__name__] == model.model_json_schema()
    validator = Draft202012Validator(schema, format_checker=FormatChecker())
    sample = delivery()
    validator.validate(sample)
    assert Delivery.model_validate_json(json.dumps(sample)).model_dump(mode="json") == sample
    for invalid in ({"schema_version": 2}, {"schema_version": True}, {"prompt": "private"}, {"api_key": "private"}):
        payload = {**sample, **invalid}
        assert not validator.is_valid(payload)
        with pytest.raises(ValidationError):
            Delivery.model_validate_json(json.dumps(payload))


def test_api_requires_separate_service_identity(monkeypatch):
    key = "a" * 32
    monkeypatch.setenv("PAMS_AI_API_TOKEN", key)

    async def run():
        async with httpx.AsyncClient(base_url="https://test", transport=httpx.ASGITransport(app=create_app())) as client:
            assert (await client.get("/internal/health")).status_code == 401
            authorized = await client.get("/internal/health", headers={"Authorization": "Bearer " + key})
            assert authorized.json() == {"status": "ok", "schema_version": 1}

    asyncio.run(run())


def test_worker_sends_versioned_proof_and_submits_once():
    d = Delivery.model_validate(delivery())
    calls = []
    proof_token = str(uuid4())

    async def call(request):
        operation = request.url.path.rsplit("/", 1)[-1]
        body = json.loads(request.content)
        calls.append(operation)
        if operation == "claim":
            assert body == d.model_dump(mode="json")
            return httpx.Response(200, json={
                "lease_token": proof_token, "attempt": 2, "prompt": "masked",
                "input_version": 1, "renew_after_seconds": 2,
            })
        proof = body["lease"] if operation == "complete" else body
        assert proof["lease_token"] == proof_token
        assert proof["dispatch_version"] == d.dispatch_version
        assert proof["org_id"] == d.org_id and proof["attempt"] == 2
        if operation == "complete":
            assert body["status"] == "SUCCESS" and "masked" not in body["reply"]
        return httpx.Response(204)

    async def run():
        async with httpx.AsyncClient(base_url="https://test/", transport=httpx.MockTransport(call)) as http:
            await execute(WorkerClient(http), d, 0)

    asyncio.run(run())
    assert calls == ["claim", "progress", "complete"]
