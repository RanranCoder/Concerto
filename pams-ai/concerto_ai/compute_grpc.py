"""TLS transport for the scheduling and knowledge computation services."""

import os
import secrets
import sys
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import date
from pathlib import Path

import grpc
from grpc_health.v1 import health, health_pb2, health_pb2_grpc

from concerto.contracts.knowledge.v1 import knowledge_pb2 as kb
from concerto.contracts.knowledge.v1 import knowledge_pb2_grpc as kb_grpc
from concerto.contracts.scheduling.v1 import scheduling_pb2 as sched
from concerto.contracts.scheduling.v1 import scheduling_pb2_grpc as sched_grpc

from . import knowledge, scheduling

MAX_REQUEST_BYTES = 8 * 1024 * 1024


class ServiceIdentity(grpc.ServerInterceptor):
    def __init__(self, token):
        self.expected = ("Bearer " + token).encode("ascii")

    def intercept_service(self, continuation, details):
        credentials = [value.encode("utf-8") for key, value in details.invocation_metadata
                       if key == "authorization"]
        handler = continuation(details)
        if handler is None or (len(credentials) == 1 and secrets.compare_digest(self.expected, credentials[0])):
            return handler

        def reject(request, context):
            context.abort(grpc.StatusCode.UNAUTHENTICATED, "Service identity required")

        if handler.response_streaming:
            return grpc.unary_stream_rpc_method_handler(reject, request_deserializer=handler.request_deserializer)
        return grpc.unary_unary_rpc_method_handler(reject, request_deserializer=handler.request_deserializer)


def local_date(value):
    return date(value.year, value.month, value.day)


class Scheduling(sched_grpc.SchedulingServiceServicer):
    def ComputeAvailability(self, request, context):
        try:
            result = scheduling.availability(scheduling.Availability(
                schema_version=1, input_version=request.input_version, max_week=request.max_week,
                busy=[list(row.masks) for row in request.busy],
            ))
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid availability input")
        return sched.ComputeAvailabilityResponse(
            input_version=result.input_version, free=[sched.WeekMasks(masks=row) for row in result.free],
        )

    def PlanActivity(self, request, context):
        try:
            slots = []
            for slot in request.slots:
                if slot.window.start_nanos >= slot.window.end_nanos:
                    context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid slot time window")
                slots.append(dict(
                    day=local_date(slot.window.day), start=slot.window.start_nanos, end=slot.window.end_nanos,
                    candidates=[dict(
                        person=person.person, bound=person.bound,
                        free_week_mask=person.free_week_mask if person.HasField("free_week_mask") else None,
                    ) for person in slot.candidates],
                ))
            result = scheduling.plan(scheduling.MaskedPlanning(
                schema_version=1, input_version=request.input_version, people_limit=request.people_limit,
                semester_start=local_date(request.semester_start) if request.HasField("semester_start") else None,
                slots=slots, shifts=[dict(
                    day=local_date(shift.day), blocks_slot=shift.blocks_slot, busy=list(shift.busy_people),
                    start=shift.start_nanos if shift.HasField("start_nanos") else None,
                    end=shift.end_nanos if shift.HasField("end_nanos") else None,
                ) for shift in request.shifts],
            ))
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid activity planning input")
        return sched.PlanActivityResponse(input_version=result.input_version, slots=[
            sched.Selection(picked=slot.picked, unbound=slot.unbound, conflicting=slot.conflicting,
                            blocked=slot.blocked, missing=slot.missing,
                            reasons=["UNASSIGNED_REASON_" + reason for reason in slot.reasons])
            for slot in result.slots
        ])


class Knowledge(kb_grpc.KnowledgeComputeServiceServicer):
    def ExtractTerms(self, request, context):
        try:
            query = knowledge.TextQuery(query=request.query)
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid query")
        return kb.ExtractTermsResponse(**knowledge.terms(query.query))

    def RankCandidates(self, request, context):
        try:
            ranking = knowledge.Ranking(candidates=[dict(
                group=item.group, score=item.score, weight=item.weight, title_only=item.title_only,
            ) for item in request.candidates], limit=request.limit)
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid ranking input")
        return kb.RankCandidatesResponse(positions=knowledge.rank(ranking))

    def SelectCitations(self, request, context):
        try:
            markers = knowledge.Markers(markers=list(request.markers), count=request.count)
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid citation input")
        return kb.SelectCitationsResponse(markers=knowledge.citations(markers))

    def ChunkSections(self, request, context):
        try:
            sections = knowledge.Sections(sections=list(request.sections))
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid sections")
        return kb.ChunkSectionsResponse(windows=[
            kb.ChunkWindow(section=section, start=start, end=end)
            for section, start, end in knowledge.chunk(sections.sections)
        ])


@contextmanager
def serve(address, cert, key, token, workers=4, *, interceptors=()):
    credentials = grpc.ssl_server_credentials(((Path(key).read_bytes(), Path(cert).read_bytes()),))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        server = grpc.server(
            pool, interceptors=(ServiceIdentity(token), *interceptors), maximum_concurrent_rpcs=workers,
            options=(("grpc.max_receive_message_length", MAX_REQUEST_BYTES),),
        )
        sched_grpc.add_SchedulingServiceServicer_to_server(Scheduling(), server)
        kb_grpc.add_KnowledgeComputeServiceServicer_to_server(Knowledge(), server)
        status = health.HealthServicer()
        health_pb2_grpc.add_HealthServicer_to_server(status, server)
        for service in (sched.DESCRIPTOR.services_by_name["SchedulingService"],
                        kb.DESCRIPTOR.services_by_name["KnowledgeComputeService"]):
            status.set(service.full_name, health_pb2.HealthCheckResponse.SERVING)
        port = server.add_secure_port(address, credentials)
        server.start()
        try:
            yield port
        finally:
            status.enter_graceful_shutdown()
            server.stop(grace=2).wait()


def check_health(target, ca_file, token, service=""):
    credentials = grpc.ssl_channel_credentials(Path(ca_file).read_bytes())
    with grpc.secure_channel(target, credentials) as channel:
        status = health_pb2_grpc.HealthStub(channel).Check(
            health_pb2.HealthCheckRequest(service=service), timeout=2, metadata=(("authorization", "Bearer " + token),),
        )
        return status.status == health_pb2.HealthCheckResponse.SERVING


if __name__ == "__main__":
    try:
        healthy = check_health(sys.argv[1], sys.argv[2], os.environ["PAMS_AI_API_TOKEN"])
    except grpc.RpcError as exc:
        raise SystemExit(f"Compute health check failed ({exc.code().name})") from None
    raise SystemExit(0 if healthy else 1)
