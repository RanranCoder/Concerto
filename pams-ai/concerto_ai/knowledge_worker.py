import asyncio
import logging
import os
import ssl
from urllib.parse import urlsplit
from uuid import UUID

import aio_pika
import httpx
from pydantic import BaseModel, ConfigDict, Field, ValidationError

from .knowledge import chunk
from .worker import Fenced, WorkerClient

LOG = logging.getLogger(__name__)
QUEUE = "concerto.knowledge.python.v1.work"


class Delivery(BaseModel):
    model_config = ConfigDict(extra="forbid")
    job_id: UUID
    event_id: UUID
    org_id: int = Field(gt=0)
    dispatch_version: int = Field(ge=1)
    schema_version: int = Field(ge=1, le=1)


class Page(BaseModel):
    position: int = Field(ge=0)
    sections: list[str]


async def execute(client: WorkerClient, delivery: Delivery) -> None:
    job = delivery.job_id
    lease = await client.post(job, "claim", delivery.model_dump(mode="json"))
    proof = {"lease_token": str(UUID(lease.json()["lease_token"]))}
    while True:
        response = await client.post(job, "next", proof)
        if response.status_code == 204:
            await client.post(job, "complete", proof)
            return
        page = Page.model_validate_json(response.content)
        windows = await asyncio.to_thread(chunk, page.sections)
        await client.post(job, "stage", proof | {"position": page.position, "windows": windows})


async def process(message, client: WorkerClient) -> None:
    try:
        delivery = Delivery.model_validate_json(message.body)
    except ValidationError:
        await message.reject(requeue=False)
        return
    try:
        await execute(client, delivery)
    except Fenced:
        pass
    except (httpx.HTTPError, ValidationError, KeyError, ValueError) as exc:
        # Once claimed, the lease timer drives a new delivery. A pre-claim failure redelivers this one.
        LOG.warning("Knowledge rebuild callback failed type=%s", type(exc).__name__)
        await asyncio.sleep(2)
        await message.nack(requeue=True)
        return
    await message.ack()


async def worker() -> None:
    base = os.environ["PAMS_AI_JAVA_URL"].rstrip("/") + "/"
    target = urlsplit(base)
    token = os.environ["PAMS_AGENT_PYTHON_TOKEN"]
    if (target.scheme != "https" or not target.hostname or target.username or target.query or target.fragment
            or target.path != "/internal/agent-python/" or len(token) < 32):
        raise ValueError("Knowledge worker callbacks require the dedicated HTTPS service endpoint")
    broker = os.environ["PAMS_AI_AMQP_URL"]
    if urlsplit(broker).scheme != "amqps":
        raise ValueError("Knowledge worker messaging requires AMQPS")
    concurrency = int(os.environ.get("PAMS_AI_INDEX_WORKER_CONCURRENCY", "1"))
    if not 1 <= concurrency <= 8:
        raise ValueError("Invalid index worker concurrency")
    tls = ssl.create_default_context(cafile=os.environ["PAMS_AI_CA_FILE"])
    logging.getLogger("aio_pika").setLevel(logging.CRITICAL)
    logging.getLogger("aiormq").setLevel(logging.CRITICAL)
    async with httpx.AsyncClient(
        base_url=base + "knowledge/v1/", verify=tls, trust_env=False,
        timeout=httpx.Timeout(180, connect=5), headers={"Authorization": "Bearer " + token},
    ) as http:
        client = WorkerClient(http)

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
                    await asyncio.shield(connection.closed())
            except (aio_pika.exceptions.AMQPException, OSError, TimeoutError):
                LOG.warning("Knowledge index worker broker connection unavailable")
            await asyncio.sleep(2)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    asyncio.run(worker())
