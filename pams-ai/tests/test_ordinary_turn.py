import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from concerto_ai import model, orchestration
from concerto_ai.contracts import ToolSpec

READ = ToolSpec(name="queryActivityOverview", description="活动", parameters={})
CALL = model.ModelReply("", (model.FunctionCall(READ.name, {}),))
TEXT = model.ModelReply("结果", ())


def run(monkeypatch, replies, *, result="已查询", rounds=3):
    turn = SimpleNamespace(connection=object(), history=[], summary="摘要", tools=[READ])
    worker = SimpleNamespace(tool_rounds=rounds, turn=AsyncMock(return_value=turn),
                             invoke=AsyncMock(return_value=result))
    generate = AsyncMock(side_effect=replies)
    monkeypatch.setattr(model, "complete", generate)
    return worker, generate, orchestration.run_model(worker, "job", {}, "查询活动", None)


def test_retry_refreshes_authorization_without_replaying_tool(monkeypatch):
    worker, generate, task = run(monkeypatch, [TEXT, CALL, model.ModelFailure(True), TEXT])
    assert asyncio.run(task) == "结果"
    assert generate.await_count == worker.turn.await_count == 4
    assert worker.invoke.await_count == 1
    assert "已查询" in generate.await_args.args[2][-1]["content"]


def test_only_one_local_retry_per_attempt(monkeypatch):
    worker, generate, task = run(monkeypatch, [model.ModelFailure(True)] * 2)
    with pytest.raises(model.ModelFailure) as failure:
        asyncio.run(task)
    assert failure.value.retryable and generate.await_count == 2
    worker.invoke.assert_not_awaited()


def test_waiting_for_confirmation_stops_generation(monkeypatch):
    worker, generate, task = run(monkeypatch, [TEXT, CALL], result=None)
    assert asyncio.run(task) is None
    assert worker.invoke.await_count == 1 and generate.await_count == 2


def test_final_round_cannot_call_a_tool(monkeypatch):
    worker, generate, task = run(monkeypatch, [TEXT, CALL, CALL], rounds=1)
    with pytest.raises(model.ModelFailure):
        asyncio.run(task)
    assert generate.await_args.args[3] == []
    assert worker.invoke.await_count == 1


def test_large_evidence_is_never_silently_truncated(monkeypatch):
    worker, generate, task = run(monkeypatch, [TEXT, CALL], result="文" * 100000)
    with pytest.raises(model.ModelFailure) as failure:
        asyncio.run(task)
    assert not failure.value.retryable and generate.await_count == 2


def test_cancellation_does_not_retry_or_invoke(monkeypatch):
    worker, generate, task = run(monkeypatch, [asyncio.CancelledError()])
    with pytest.raises(asyncio.CancelledError):
        asyncio.run(task)
    assert generate.await_count == 1
    worker.invoke.assert_not_awaited()
