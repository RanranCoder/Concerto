"""Collaboration planning, scheduling and bounded unary inference."""

import asyncio
import json
import ssl
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from pathlib import Path
from threading import BoundedSemaphore

import grpc
import httpx
from grpc_health.v1 import health, health_pb2, health_pb2_grpc

from concerto.contracts.agent.v1 import agent_pb2 as agent
from concerto.contracts.agent.v1 import collaboration_pb2 as collaboration
from concerto.contracts.agent.v1 import collaboration_pb2_grpc as rpc

from . import model
from .collaboration import advance, plan
from .compute_grpc import ServiceIdentity
from .contracts import ModelConnection

MAX_BODY_BYTES = 2 * 1024 * 1024
SERVICE = collaboration.DESCRIPTOR.services_by_name["CollaborationInferenceService"].full_name
PROTOCOLS = {
    agent.MODEL_PROTOCOL_RESPONSES: ("openai_responses", "input", "max_output_tokens"),
    agent.MODEL_PROTOCOL_CHAT_COMPLETIONS: ("openai_chat_completions", "messages", "max_completion_tokens"),
}


class Inference(rpc.CollaborationInferenceServiceServicer):
    def __init__(self, model_tls, workers):
        self.model_tls = model_tls
        self.slots = BoundedSemaphore(workers)

    def Plan(self, request, context):
        if not request.goal.strip() or request.ByteSize() > MAX_BODY_BYTES:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid collaboration goal")
        return plan(request)

    def Advance(self, request, context):
        try:
            return advance(request)
        except ValueError:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid collaboration snapshot")

    def Infer(self, request, context):
        try:
            protocol, messages, limit = PROTOCOLS[request.connection.protocol]
            if len(request.request_json) > MAX_BODY_BYTES:
                raise ValueError()
            body = json.loads(request.request_json)
            if (not isinstance(body, dict) or body.get("model") != request.connection.model
                    or body.get("stream") is not False or not isinstance(body.get(messages), list)
                    or type(body.get(limit)) is not int or not 1 <= body[limit] <= 128_000
                    or (protocol == "openai_responses" and body.get("store") is not False)):
                raise ValueError()
            connection = ModelConnection(credential={
                "protocol": protocol, "base_url": request.connection.base_url,
                "model": request.connection.model, "api_key": request.connection.api_key,
            }, addresses=list(request.connection.addresses))
        except (KeyError, ValueError, RecursionError):
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid collaboration inference input")
        if not self.slots.acquire(blocking=False):
            context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, "Collaboration inference capacity reached")
        try:
            return asyncio.run(self.infer(connection, body, context))
        finally:
            self.slots.release()

    async def infer(self, connection, body, context):
        loop = asyncio.get_running_loop()
        task = asyncio.current_task()

        def cancel():
            try:
                loop.call_soon_threadsafe(task.cancel)
            except RuntimeError:
                pass  # RPC ended after the asyncio loop was closed.

        if not context.add_callback(cancel):
            context.abort(grpc.StatusCode.CANCELLED, "Collaboration inference cancelled")
        remaining = context.time_remaining()
        timeout = min(55, remaining) if remaining is not None else 55
        try:
            async with asyncio.timeout(timeout), httpx.AsyncClient(
                verify=self.model_tls, trust_env=False, follow_redirects=False, timeout=httpx.Timeout(55, connect=5),
            ) as client:
                reply = await model.request_model(client, connection, body, MAX_BODY_BYTES)
                data = json.dumps(reply, ensure_ascii=False, allow_nan=False).encode()
                if not isinstance(reply, dict) or len(data) > MAX_BODY_BYTES:
                    raise model.ModelFailure()
                return collaboration.InferResponse(response_json=data)
        except asyncio.CancelledError:
            context.abort(grpc.StatusCode.CANCELLED, "Collaboration inference cancelled")
        except TimeoutError:
            context.abort(grpc.StatusCode.DEADLINE_EXCEEDED, "Collaboration inference timed out")
        except model.ModelFailure as exc:
            status = grpc.StatusCode.UNAVAILABLE if exc.retryable else grpc.StatusCode.FAILED_PRECONDITION
            context.abort(status, "Collaboration model request failed")
        except (ValueError, RecursionError):
            context.abort(grpc.StatusCode.FAILED_PRECONDITION, "Collaboration model response invalid")


@contextmanager
def serve(address, cert, key, token, workers, model_ca):
    if workers < 1 or len(token) < 32 or not token.isascii():
        raise ValueError("Configure collaboration inference capacity and service identity")
    tls = ssl.create_default_context(cafile=model_ca)
    credentials = grpc.ssl_server_credentials(((Path(key).read_bytes(), Path(cert).read_bytes()),))
    with ThreadPoolExecutor(max_workers=workers + 1) as pool:
        server = grpc.server(pool, interceptors=(ServiceIdentity(token),), maximum_concurrent_rpcs=workers + 1,
                             options=(("grpc.max_receive_message_length", MAX_BODY_BYTES + 16_384),))
        rpc.add_CollaborationInferenceServiceServicer_to_server(Inference(tls, workers), server)
        status = health.HealthServicer()
        health_pb2_grpc.add_HealthServicer_to_server(status, server)
        status.set(SERVICE, health_pb2.HealthCheckResponse.SERVING)
        port = server.add_secure_port(address, credentials)
        server.start()
        try:
            yield port
        finally:
            status.enter_graceful_shutdown()
            server.stop(grace=2).wait()
