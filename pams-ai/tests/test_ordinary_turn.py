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
    connection = SimpleNamespace(credential=SimpleNamespace(protocol="openai_responses"))
    turn = SimpleNamespace(connection=connection, context_bytes=64512, allow_answer_progress=False,
                           history=[], summary="摘要", tools=[READ])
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


def test_budget_preserves_live_turn_and_removes_old_answers_with_questions():
    system = {"role": "system", "content": "系统"}
    current = {"role": "user", "content": "当前问题"}
    history = [{"role": "user", "content": "旧" * 150}, {"role": "assistant", "content": "旧答案"}]
    messages, _ = orchestration.fit_context([system, *history, current], [], 250, history=True)
    assert messages == [system, current]


def test_budget_preserves_tool_schema_and_never_mutates_the_directory():
    tool = READ.model_copy(update={"description": "名" * 1000, "parameters": {"required": ["id"]}})
    _, fitted = orchestration.fit_context([], [tool], 600)
    assert len(fitted[0].description) < 130 and len(tool.description) == 1000
    assert fitted[0].parameters == {"required": ["id"]}
    with pytest.raises(model.ModelFailure):
        orchestration.fit_context([], [tool], 10)
