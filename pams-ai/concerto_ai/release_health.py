"""Health checks used by the release Compose services."""

import asyncio
import os
import ssl
import sys
import time
from pathlib import Path

import grpc
import httpx
from grpc_health.v1 import health_pb2, health_pb2_grpc

from concerto.contracts.agent.v1 import agent_pb2
from concerto.contracts.indexing.v1 import indexing_pb2

from .collaboration_grpc import SERVICE as COLLABORATION_SERVICE
from .compute_grpc import check_health
from .worker_transport import callback_transport


async def worker_available(index):
    heartbeat = Path(os.environ["PAMS_AI_CONSUMER_HEARTBEAT"])
    if not 0 <= time.time() - heartbeat.stat().st_mtime < 8:
        return False
    tls = ssl.create_default_context(cafile=os.environ["PAMS_AI_CA_FILE"])
    async with callback_transport(tls, index=index) as (transport, connection):
        if transport == "grpc":
            descriptor = indexing_pb2.DESCRIPTOR if index else agent_pb2.DESCRIPTOR
            service = descriptor.services_by_name["IndexWorkerService" if index else "AgentWorkerService"]
            result = await health_pb2_grpc.HealthStub(connection).Check(
                health_pb2.HealthCheckRequest(service=service.full_name), timeout=2,
            )
            return result.status == health_pb2.HealthCheckResponse.SERVING
        response = await connection.get("health", timeout=2)
        return response.status_code == 200 and response.json().get("schema_version") == 1


def compute_available():
    ca = "/run/knowledge-ca/ca.crt"
    if os.environ.get("PAMS_AI_COLLAB_GRPC_ENABLED", "false").lower() == "true":
        if not check_health("ai-api:8447", ca, os.environ["PAMS_AI_COLLAB_GRPC_TOKEN"], COLLABORATION_SERVICE):
            return False
    if not any(os.environ.get(key, "false").lower() == "true" for key in (
        "PAMS_SCHEDULING_PYTHON_ENABLED", "PAMS_AGENT_KB_PYTHON_ENABLED",
    )):
        return True
    token = os.environ["PAMS_AI_API_TOKEN"]
    if os.environ.get("PAMS_AI_COMPUTE_GRPC_ENABLED", "false").lower() == "true":
        return check_health("ai-api:8445", ca, token)
    tls = ssl.create_default_context(cafile=ca)
    response = httpx.get("https://ai-api:8443/internal/health", verify=tls, trust_env=False,
                         headers={"Authorization": "Bearer " + token}, timeout=2)
    return response.status_code == 200 and response.json().get("schema_version") == 1


if __name__ == "__main__":
    try:
        role = sys.argv[1]
        if role == "compute":
            healthy = compute_available()
        elif role in ("agent", "index"):
            healthy = asyncio.run(worker_available(index=role == "index"))
        else:
            raise ValueError("Invalid release health target")
    except (grpc.RpcError, httpx.HTTPError, KeyError, OSError, ValueError) as error:
        raise SystemExit(f"Concerto health check failed ({type(error).__name__})") from None
    raise SystemExit(0 if healthy else 1)
