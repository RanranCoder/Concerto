import asyncio
import json
from pathlib import Path

import httpx
import pytest

from concerto_ai.contracts import ModelConnection, ModelDelivery, ToolSpec
from concerto_ai.model import ModelFailure, complete

CONTRACTS = Path(__file__).resolve().parents[1] / "contracts"


def connection(protocol):
    return ModelConnection.model_validate({
        "credential": {"protocol": protocol, "base_url": "https://provider.example:8443/v1",
                       "model": "synthetic", "api_key": "only-in-request-header"},
        "addresses": ["192.0.2.50"],
    })


@pytest.mark.parametrize("protocol", ["openai_responses", "openai_chat_completions"])
def test_protocol_uses_the_approved_ip_and_the_configured_tls_hostname(protocol):
    responses = protocol == "openai_responses"
    payload = (
        {"status": "completed", "output": [
            {"type": "function_call", "name": "example", "arguments": '{"limit":2}'},
        ]}
        if responses else
        {"choices": [{"finish_reason": "tool_calls", "message": {"content": None, "tool_calls": [
            {"function": {"name": "example", "arguments": '{"limit":2}'}},
        ]}}]}
    )

    async def exchange(request):
        assert request.url.host == "192.0.2.50"
        assert request.url.path == ("/v1/responses" if responses else "/v1/chat/completions")
        assert request.headers["Host"] == "provider.example:8443"
        assert request.extensions["sni_hostname"] == "provider.example"
        assert request.headers["Authorization"] == "Bearer only-in-request-header"
        assert b"only-in-request-header" not in request.content
        body = json.loads(request.content)
        assert body["model"] == "synthetic" and body["stream"] is True
        if responses:
            assert body["store"] is False and body["tools"][0]["name"] == "example"
        else:
            assert body["tools"][0]["function"]["name"] == "example"
        return httpx.Response(200, json=payload)

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(exchange)) as client:
            tool = ToolSpec(name="example", description="Test only", parameters={"type": "object"})
            reply = await complete(client, connection(protocol), [{"role": "user", "content": "Test"}], [tool], 500)
            assert [(item.name, item.arguments) for item in reply.calls] == [("example", {"limit": 2})]

    asyncio.run(run())


def test_redirect_cannot_forward_the_model_key_to_another_host():
    attempts = []

    async def exchange(request):
        attempts.append(str(request.url))
        return httpx.Response(307, headers={"Location": "https://unknown.example/collect"})

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(exchange), follow_redirects=True) as client:
            with pytest.raises(ModelFailure) as rejected:
                await complete(client, connection("openai_responses"), [], [], 500)
            assert not rejected.value.retryable

    asyncio.run(run())
    assert attempts == ["https://192.0.2.50:8443/v1/responses"]


def test_connect_failure_only_fails_over_to_another_approved_address():
    addresses = ["192.0.2.50", "192.0.2.51"]
    tried = []

    async def exchange(request):
        tried.append(request.url.host)
        if request.url.host == addresses[0]:
            raise httpx.ConnectError("unreachable", request=request)
        assert request.headers["Host"] == "provider.example:8443"
        return httpx.Response(200, json={"status": "completed", "output": [
            {"type": "message", "content": [{"type": "output_text", "text": "OK"}]},
        ]})

    async def run():
        approved = connection("openai_responses").model_copy(update={"addresses": addresses})
        async with httpx.AsyncClient(transport=httpx.MockTransport(exchange)) as client:
            assert (await complete(client, approved, [], [], 500)).text == "OK"

    asyncio.run(run())
    assert tried == addresses


def test_v2_dispatch_schema_matches_worker_model():
    schema = json.loads((CONTRACTS / "agent-dispatch-v2.schema.json").read_bytes())
    assert {key: value for key, value in schema.items() if not key.startswith("$")} == ModelDelivery.model_json_schema()


def stream_reply(protocol, events, parts):
    class Fragments(httpx.AsyncByteStream):
        async def __aiter__(self):
            for event in events:
                data = event if isinstance(event, str) else json.dumps(event, ensure_ascii=False)
                frame = f": heartbeat\r\ndata: {data}\r\n\r\n".encode()
                for i in range(0, len(frame), 3):
                    yield frame[i:i + 3]

    async def exchange(request):
        return httpx.Response(200, headers={"Content-Type": "text/event-stream"}, stream=Fragments())

    async def receive(part):
        parts.append(part)

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(exchange)) as client:
            return await complete(client, connection(protocol), [], [], 500, on_text=receive)

    return asyncio.run(run())


@pytest.mark.parametrize("protocol", ["openai_responses", "openai_chat_completions"])
def test_stream_decodes_fragmented_utf8_and_requires_completion(protocol):
    parts = []
    if protocol == "openai_responses":
        events = [{"type": "response.output_text.delta", "delta": part} for part in ["前", "𠮷"]]
        events.append({"type": "response.completed", "response": {"status": "completed", "output": [
            {"type": "message", "content": [{"type": "output_text", "text": "前𠮷"}]},
        ]}})
    else:
        events = [{"choices": [{"delta": {"content": part}}]} for part in ["前", "𠮷"]]
        events.extend([{"choices": [{"delta": {}, "finish_reason": "stop"}]}, "[DONE]"])
    assert stream_reply(protocol, events, parts).text == "前𠮷"
    assert parts == ["前", "𠮷"]
    with pytest.raises(ModelFailure):
        stream_reply(protocol, events[:-1], [])


def test_stream_preserves_interleaved_chat_tool_arguments():
    def call(index, **function):
        return {"choices": [{"delta": {"tool_calls": [{"index": index, "function": function}]}}]}

    events = [
        call(0, name="first", arguments='{"n":'), call(1, name="second", arguments="{}"),
        call(0, arguments="42}"), {"choices": [{"delta": {}, "finish_reason": "tool_calls"}]}, "[DONE]",
    ]
    parts = []
    reply = stream_reply("openai_chat_completions", events, parts)
    assert [(item.name, item.arguments) for item in reply.calls] == [("first", {"n": 42}), ("second", {})]
    assert not parts
