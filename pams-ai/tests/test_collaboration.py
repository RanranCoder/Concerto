import pytest

from concerto.contracts.agent.v1.collaboration_pb2 import CollabGoal, CollabSnapshot
from concerto_ai.collaboration import advance, plan


def graph():
    steps = plan(CollabGoal(goal="查活动并策划方案、写推文、排班", enabled=[
        "retrieval", "planning", "writing", "scheduling", "reviewer",
    ])).steps
    assert [s.expert for s in steps] == ["retrieval", "planning", "writing", "scheduling", "reviewer"]
    snapshot = CollabSnapshot(run_id=8, version=2, lease="test", capacity=2)
    for key, step in enumerate(steps, 1):
        snapshot.nodes.add(id=key + 10, key=key, expert=step.expert, revision=1,
                           status="QUEUED", dependencies=step.dependencies)
    return snapshot


def test_parallel_branches_and_failed_expert():
    snapshot = graph()
    assert [d.id for d in advance(snapshot).batch] == [11]
    snapshot.nodes[0].status = "SUCCESS"
    assert [d.id for d in advance(snapshot).batch] == [12, 14]
    snapshot.capacity = 1
    assert [d.id for d in advance(snapshot).batch] == [12]
    snapshot.nodes[1].status = "FAILED"
    assert [d.id for d in advance(snapshot).batch] == [14]
    snapshot.nodes[3].status = "SUCCESS"
    assert not advance(snapshot).batch


@pytest.mark.parametrize("status", ["WAITING_INPUT", "WAITING_CONFIRM", "NEEDS_RECONCILE"])
def test_resume_from_receipt_without_replaying_producers(status):
    snapshot = graph()
    for node in snapshot.nodes[:4]:
        node.status = "SUCCESS"
        node.has_output = True
    snapshot.nodes[2].action_id = 98
    snapshot.nodes[2].status = status
    assert not advance(snapshot).batch
    snapshot.nodes[2].status = "SUCCESS"
    snapshot.version += 1
    decision = advance(CollabSnapshot.FromString(snapshot.SerializeToString()))
    assert decision.version == 3
    assert [d.id for d in decision.batch] == [15]
    assert list(decision.batch[0].inputs) == list(decision.findings) == [11, 12, 13, 14]


def test_invalid_snapshot_and_disabled_expert():
    assert not plan(CollabGoal(goal="写推文", enabled=["reviewer"])).steps
    snapshot = graph()
    snapshot.nodes[0].dependencies.append(5)
    with pytest.raises(ValueError):
        advance(snapshot)
