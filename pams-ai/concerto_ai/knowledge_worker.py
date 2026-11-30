import asyncio
import logging
import os
import ssl
from urllib.parse import urlsplit
from uuid import UUID

import aio_pika
import httpx
from pydantic import BaseModel, ConfigDict, Field, ValidationError

from concerto.contracts.indexing.v1 import indexing_pb2 as index
from concerto.contracts.indexing.v1.indexing_pb2_grpc import IndexWorkerServiceStub
from concerto.contracts.knowledge.v1.knowledge_pb2 import ChunkWindow

from .knowledge import chunk
from .worker_transport import (
    CallbackUnavailable,
    Fenced,
    InvalidCallback,
    callback_transport,
    post,
    rpc,
    wait_for_broker_close,
)

LOG = logging.getLogger(__name__)
QUEUE = "concerto.knowledge.python.v1.work"


class Delivery(BaseModel):
    model_config = ConfigDict(extra="forbid")
    job_id: UUID
    event_id: UUID
    org_id: int = Field(gt=0, le=2**63 - 1, strict=True)
    dispatch_version: int = Field(ge=1, le=2**31 - 1, strict=True)
    schema_version: int = Field(ge=1, le=1, strict=True)


class Page(BaseModel):
    position: int = Field(ge=0)
    sections: list[str]


class IndexHttpClient:
    def __init__(self, http: httpx.AsyncClient):
        self.http = http

    async def claim(self, delivery: Delivery):
        response = await post(self.http, delivery.job_id, "claim", delivery.model_dump(mode="json"))
        return {"lease_token": str(UUID(response.json()["lease_token"]))}

    async def next(self, job, lease):
        response = await post(self.http, job, "next", lease)
        return None if response.status_code == 204 else Page.model_validate_json(response.content)

    async def stage(self, job, lease, page, windows):
        await post(self.http, job, "stage", lease | {"position": page.position, "windows": windows})

    async def complete(self, job, lease):
        await post(self.http, job, "complete", lease)

    async def fail(self, job, lease, *, invalid_input):
        # Older Java releases recover unsuccessful index attempts when the lease expires.
        raise CallbackUnavailable()


class IndexGrpcClient:
    def __init__(self, channel):
        self.stub = IndexWorkerServiceStub(channel)

    async def claim(self, delivery: Delivery):
        response = await rpc(self.stub.ClaimJob, index.ClaimJobRequest(
            job_id=str(delivery.job_id), event_id=str(delivery.event_id), org_id=delivery.org_id,
            dispatch_version=delivery.dispatch_version, dispatch_schema_version=delivery.schema_version,
        ))
        if not response.HasField("lease"):
            return None
        if response.lease.job_id != str(delivery.job_id):
            raise CallbackUnavailable()
        UUID(response.lease.lease_token)
        return response.lease

    async def next(self, job, lease):
        response = await rpc(self.stub.NextDocument, index.NextDocumentRequest(lease=lease), timeout=180)
        if not response.HasField("document"):
            return None
        return Page(position=response.document.position, sections=list(response.document.sections))

    async def stage(self, job, lease, page, windows):
        await rpc(self.stub.StageDocument, index.StageDocumentRequest(
            lease=lease, position=page.position,
            windows=[ChunkWindow(section=section, start=start, end=end) for section, start, end in windows],
        ), retry=True)

    async def complete(self, job, lease):
        await rpc(self.stub.CompleteJob, index.CompleteJobRequest(lease=lease), timeout=180)

    async def fail(self, job, lease, *, invalid_input):
        await rpc(self.stub.FailJob, index.FailJobRequest(
            lease=lease, reason=index.INDEX_FAILURE_REASON_INPUT_REJECTED if invalid_input
            else index.INDEX_FAILURE_REASON_COMPUTATION_FAILED,
        ))


async def execute(client: IndexHttpClient | IndexGrpcClient, delivery: Delivery) -> None:
    job = delivery.job_id
    lease = await client.claim(delivery)
    if lease is None:
        return
    while True:
        page = await client.next(job, lease)
        if page is None:
            await client.complete(job, lease)
            return
        try:
            windows = await asyncio.to_thread(chunk, page.sections)
        except (ValueError, ArithmeticError):
            await client.fail(job, lease, invalid_input=False)
            return
        try:
            await client.stage(job, lease, page, windows)
        except InvalidCallback:
            await client.fail(job, lease, invalid_input=True)
            return


async def process(message, client: IndexHttpClient | IndexGrpcClient) -> None:
    try:
        if len(message.body) > 4096:
            raise ValueError
        delivery = Delivery.model_validate_json(message.body)
        if str(delivery.event_id) != message.message_id:
            raise ValueError
    except (ValidationError, ValueError):
        await message.reject(requeue=False)
        return
    try:
        await execute(client, delivery)
    except Fenced:
        pass
    except InvalidCallback:
        await message.reject(requeue=False)
        return
    except (httpx.HTTPError, KeyError, ValueError, CallbackUnavailable) as exc:
        # Once claimed, the lease timer drives a new delivery. A pre-claim failure redelivers this one.
        LOG.warning("Knowledge rebuild callback failed type=%s", type(exc).__name__)
        await asyncio.sleep(2)
        await message.nack(requeue=True)
        return
    await message.ack()


async def worker() -> None:
    broker = os.environ["PAMS_AI_AMQP_URL"]
    if urlsplit(broker).scheme != "amqps":
        raise ValueError("Knowledge worker messaging requires AMQPS")
    concurrency = int(os.environ.get("PAMS_AI_INDEX_WORKER_CONCURRENCY", "1"))
    if not 1 <= concurrency <= 8:
        raise ValueError("Invalid index worker concurrency")
    tls = ssl.create_default_context(cafile=os.environ["PAMS_AI_CA_FILE"])
    logging.getLogger("aio_pika").setLevel(logging.CRITICAL)
    logging.getLogger("aiormq").setLevel(logging.CRITICAL)
    async with callback_transport(tls, index=True) as (transport, connection):
        client = IndexGrpcClient(connection) if transport == "grpc" else IndexHttpClient(connection)

        async def consume(message):
            await process(message, client)

        while True:
            try:
                connection = await aio_pika.connect(broker, ssl_context=tls, timeout=5)
                async with connection:
                    channel = await connection.channel()
                    await channel.set_qos(prefetch_count=concurrency)
                    queue = await channel.get_queue(QUEUE, ensure=False)
                    await queue.consume(consume)
                    LOG.info("Knowledge index worker consuming deliveries")
                    await wait_for_broker_close(connection, [channel])
            except (aio_pika.exceptions.AMQPException, OSError, TimeoutError):
                LOG.warning("Knowledge index worker broker connection unavailable")
            await asyncio.sleep(2)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    asyncio.run(worker())
