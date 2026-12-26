from unittest.mock import Mock, call

import pytest

from concerto_ai import local_runtime as runtime


def test_withdraw_stale_preview_before_retrying():
    bridge = Mock(side_effect=[2, True, False, True, 0, True])
    assert runtime.turn(2, bridge) == "answer"
    assert bridge.call_args_list == [
        call("model", 0), call("tool", 0), call("seal"), call("withdraw"),
        call("model", 1), call("seal"),
    ]


def test_budget_forbids_dispatching_extra_tools():
    bridge = Mock(side_effect=[2, False, False, 1, True])
    assert runtime.turn(1, bridge) == "limit"
    assert bridge.call_args_list == [
        call("model", 0), call("tool", 0), call("tool", 1), call("model", 1), call("seal"),
    ]


def test_pending_action_ends_the_turn():
    bridge = Mock(side_effect=[2, True, True])
    assert runtime.turn(2, bridge) == "pending"
    assert bridge.call_args_list == [call("model", 0), call("tool", 0), call("seal")]


@pytest.mark.parametrize("degraded", [False, True])
def test_expert_cannot_claim_a_missing_preview(monkeypatch, degraded):
    empty = {"calls": False, "degraded": degraded}
    bridge = Mock(side_effect=[empty, True, empty])
    monkeypatch.setattr(runtime, "exchange", bridge)
    assert runtime.specialist({"preview": True, "limit": 1}) == "missing"
    assert bridge.call_args_list == ([call("model", 0)] if degraded else [
        call("model", 0), call("clarify"), call("model", 1),
    ])
