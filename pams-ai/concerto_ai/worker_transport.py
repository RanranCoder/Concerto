import asyncio
import os
import re
import ssl
from contextlib import asynccontextmanager
from pathlib import Path
from urllib.parse import urlsplit

import grpc
import httpx


class Fenced(Exception):
    """The Java service no longer recognizes this attempt."""


class InvalidCallback(Exception):
    """The Java service rejected the callback contract."""


class CallbackUnavailable(Exception):
    """The callback could not be completed."""


async def wait_for_broker_close(connection, channels):
    path = os.environ.get("PAMS_AI_CONSUMER_HEARTBEAT")
    heartbeat = Path(path) if path else None
    closed = [connection.closed(), *(channel.closed() for channel in channels)]
    try:
        while not any(signal.done() for signal in closed):
            if heartbeat:
                heartbeat.touch()
            await asyncio.wait(closed, timeout=2 if heartbeat else None, return_when=asyncio.FIRST_COMPLETED)
    finally:
        if heartbeat:
            heartbeat.unlink(missing_ok=True)


async def post(http, job_id, operation, body):
    response = await http.post(f"jobs/{job_id}/{operation}", json=body)
    if response.status_code in (404, 409):
        raise Fenced() from None
    response.raise_for_status()
    return response


async def rpc(method, request, timeout=5, *, retry=False):
    for attempt in range(2 if retry else 1):
        try:
            return await method(request, timeout=timeout, wait_for_ready=False)
        except grpc.aio.AioRpcError as error:
            code = error.code()
            if code in (grpc.StatusCode.FAILED_PRECONDITION, grpc.StatusCode.PERMISSION_DENIED):
                raise Fenced() from None
            if code == grpc.StatusCode.INVALID_ARGUMENT:
                raise InvalidCallback() from None
            if retry and attempt == 0 and code == grpc.StatusCode.UNAVAILABLE:
                await asyncio.sleep(0.05)
                continue
            raise CallbackUnavailable() from None


@asynccontextmanager
async def callback_transport(tls: ssl.SSLContext, *, index: bool = False):
    transport = os.environ.get("PAMS_AI_JAVA_TRANSPORT", "https")
    if transport == "grpc":
        endpoint = urlsplit(os.environ["PAMS_AI_JAVA_GRPC_URL"])
        token = os.environ["PAMS_AI_INDEX_GRPC_TOKEN" if index else "PAMS_AI_AGENT_GRPC_TOKEN"]
        if (endpoint.scheme != "https" or not endpoint.hostname or not endpoint.port or endpoint.path
                or endpoint.username is not None or endpoint.query or endpoint.fragment
                or not re.fullmatch(r"[A-Za-z0-9_=-]{32,}", token)):
            raise ValueError("Worker callbacks require a dedicated TLS gRPC endpoint and service token")
        ca = Path(os.environ["PAMS_AI_CA_FILE"]).read_bytes()
        credentials = grpc.composite_channel_credentials(
            grpc.ssl_channel_credentials(root_certificates=ca), grpc.access_token_call_credentials(token),
        )
        async with grpc.aio.secure_channel(
            endpoint.netloc, credentials,
            options=(("grpc.enable_retries", 0), ("grpc.max_receive_message_length", 8 * 1024 * 1024)),
        ) as channel:
            yield transport, channel
        return
    if transport != "https":
        raise ValueError("Invalid Worker callback transport")
    base = os.environ["PAMS_AI_JAVA_URL"].rstrip("/") + "/"
    target = urlsplit(base)
    token = os.environ["PAMS_AGENT_PYTHON_TOKEN"]
    if (target.scheme != "https" or not target.hostname or target.username is not None
            or target.query or target.fragment or target.path != "/internal/agent-python/" or len(token) < 32):
        raise ValueError("Worker callbacks require the dedicated HTTPS endpoint and service token")
    async with httpx.AsyncClient(
        base_url=base + ("knowledge/v1/" if index else ""), verify=tls, trust_env=False,
        timeout=httpx.Timeout(180 if index else 5, connect=5), headers={"Authorization": "Bearer " + token},
    ) as http:
        yield transport, http
