import json

import pytest

from concerto_ai.inference_policy import decide, fit, planner_input, provider_request


def test_remote_never_falls_back_to_another_provider():
    assert decide({"operation": "attempts", "remote": True, "stub": False}) == ["model", "model", "fail"]
    assert decide({"operation": "attempts", "remote": False, "stub": False}) == ["model", "model", "stub"]
    assert decide({"operation": "attempts", "remote": False, "stub": True}) == ["stub"]


def test_planner_repairs_once_and_keeps_property_names():
    assert [decide({"operation": "planning", "attempts": i})["action"] for i in range(3)] == [
        "model", "repair", "stop"]
    request = {"tools": [{"name": "lookup", "agent": "reader", "description": "find", "operationKind": "READ",
                          "parameters": {"properties": {"title": {"type": "string", "description": "omit"}}}}],
               "goal": "lookup", "mode": "standard", "baseline": []}
    result = planner_input(request)
    assert json.loads(result["manifest"])["parameterSchemas"]["lookup"]["properties"] == {"title": {"type": "string"}}
    assert "goal" not in json.loads(result["manifest"])


def test_no_history_boundary_preserves_all_live_instructions():
    rows = [{"role": role, "cost": 200, "boundary": False, "memory": False} for role in ("user", "user")]
    assert fit({"rows": rows, "limit": 100}) == [{"index": 0}, {"index": 1}]


def test_native_items_required_for_responses_tools():
    call = {"id": "id", "name": "read", "arguments": {}}
    message = {"role": "assistant", "content": "", "toolCallId": None, "toolCalls": [call], "nativeItems": []}
    request = {"protocol": "openai_responses", "model": "fixture", "stream": True, "summary": False,
               "request": {"maxTokens": 512, "messages": [message], "tools": []}}
    with pytest.raises(ValueError, match="native tool state"):
        provider_request(request)
    message["nativeItems"] = [{"type": "reasoning", "encrypted_content": "opaque"}]
    assert provider_request(request)["input"] == message["nativeItems"]


def test_preferences_do_not_mix_requests():
    rows = [{"key": "活动", "content": "样例", "generic": True}]
    request = {"operation": "preferences", "task": "活动", "rows": rows}
    assert decide(request)["count"] == 1
    assert decide(dict(request, task="排班")) == {"count": 0, "text": ""}
