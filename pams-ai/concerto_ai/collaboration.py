"""Stateless planning over the durable run snapshot supplied by Java."""

from concerto.contracts.agent.v1.collaboration_pb2 import CollabDecision, CollabPlan

from .local_runtime import advance as dispatch
from .local_runtime import plan as plan_steps


def plan(request):
    return CollabPlan(steps=plan_steps(request.goal, request.enabled))


def advance(snapshot):
    return CollabDecision(run_id=snapshot.run_id, version=snapshot.version, lease=snapshot.lease,
                          **dispatch(snapshot))
