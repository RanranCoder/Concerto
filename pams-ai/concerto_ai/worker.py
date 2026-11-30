import asyncio
import logging
import os
import ssl
from functools import partial
from urllib.parse import urlsplit
from uuid import UUID

import aio_pika
import httpx
from pydantic import ValidationError

from .contracts import Delivery, Lease, LeaseProof, ModelDelivery, ModelLease
from .model import ModelFailure
from .orchestration import run_model

LOG = logging.getLogger("concerto.worker")
QUEUE = "concerto.agent.python.v1.work"
MODEL_QUEUE = "concerto.agent.python.v2.work"
STUB_REPLY = "Python 规则模式已处理本轮请求。"


class Fenced(Exception):
    """The Java service no longer recognizes this attempt."""


class WorkerClient:
    def __init__(self, http: httpx.AsyncClient):
        self.http = http

    async def post(self, job_id: UUID, operation: str, body: dict) -> httpx.Response:
        response = await self.http.post(f"jobs/{job_id}/{operation}", json=body)
        if response.status_code in (404, 409):
            raise Fenced() from None
        response.raise_for_status()
        return response

    async def claim(self, delivery: Delivery | ModelDelivery) -> Lease | None:
        response = await self.post(delivery.job_id, "claim", delivery.model_dump(mode="json"))
        lease_type = ModelLease if isinstance(delivery, ModelDelivery) else Lease
        return None if response.status_code == 204 else lease_type.model_validate_json(response.content)

    async def renew(self, job: UUID, proof: dict, interval: int) -> None:
        while True:
            await asyncio.sleep(interval)
            await self.post(job, "renew", proof)


async def execute(
    client: WorkerClient, delivery: Delivery | ModelDelivery, delay: float, model_tls: ssl.SSLContext | None = None,
) -> None:
    lease = await client.claim(delivery)
    if lease is None:
        return
    proof = LeaseProof.from_lease(delivery, lease).model_dump(mode="json")
    job = delivery.job_id
    await client.post(job, "progress", proof)
    async def compute():
        if isinstance(delivery, ModelDelivery):
            return await run_model(client.post, job, proof, lease.prompt, model_tls)
        await asyncio.sleep(delay)
        return STUB_REPLY

    execution = asyncio.create_task(compute())
    heartbeat = asyncio.create_task(client.renew(job, proof, lease.renew_after_seconds))
    try:
        completed, _ = await asyncio.wait((execution, heartbeat), return_when=asyncio.FIRST_COMPLETED)
        if heartbeat in completed:
            await heartbeat
        reply = await execution
        if reply is None:
            return
        result = {"status": "SUCCESS", "reply": reply}
    except ModelFailure as failure:
        result = {"status": "RETRY" if failure.retryable else "FAILED"}
    except TimeoutError:
        result = {"status": "RETRY"}
    except ValidationError:
        result = {"status": "FAILED"}
    finally:
        execution.cancel()
        heartbeat.cancel()
        await asyncio.gather(execution, heartbeat, return_exceptions=True)
    await client.post(job, "complete", {"lease": proof, **result})


async def process(
    message: aio_pika.abc.AbstractIncomingMessage, client: WorkerClient, delay: float,
    *, model_tls: ssl.SSLContext | None = None, model_queue: bool = False,
) -> None:
    async with message.process(requeue=True, ignore_processed=True):
        try:
            if len(message.body) > 4096:
                raise ValueError
            delivery_type = ModelDelivery if model_queue else Delivery
            delivery = delivery_type.model_validate_json(message.body)
            if str(delivery.event_id) != message.message_id or delivery.trace_id != delivery.job_id:
                raise ValueError
        except (ValidationError, ValueError):
            LOG.warning("Rejected unsupported worker delivery")
            await message.reject(requeue=False)
            return
        try:
            await execute(client, delivery, delay, model_tls)
        except Fenced:
            pass
        except httpx.HTTPStatusError as failure:
            if failure.response.status_code not in (400, 422):
                LOG.warning("Worker callback rejected job=%s", delivery.job_id)
                await asyncio.sleep(1)
                await message.nack(requeue=True)
            else:
                LOG.warning("Worker callback contract invalid job=%s", delivery.job_id)
                await message.reject(requeue=False)
        except (httpx.TransportError, ValidationError):
            LOG.warning("Worker callback unavailable job=%s", delivery.job_id)
            await asyncio.sleep(1)
            await message.nack(requeue=True)


async def worker() -> None:
    base = os.environ["PAMS_AI_JAVA_URL"].rstrip("/") + "/"
    token = os.environ["PAMS_AGENT_PYTHON_TOKEN"]
    broker = os.environ["PAMS_AI_AMQP_URL"]
    ca = os.environ["PAMS_AI_CA_FILE"]
    concurrency = int(os.environ.get("PAMS_AI_WORKER_CONCURRENCY", "2"))
    delay = float(os.environ.get("PAMS_AI_STUB_DELAY_SECONDS", "0"))
    target = urlsplit(base)
    if target.scheme != "https" or not target.hostname or target.username or target.query or target.fragment or len(token) < 32:
        raise ValueError("Worker callbacks require HTTPS and a service token")
    tls = ssl.create_default_context(cafile=ca)
    model_enabled = os.environ.get("PAMS_AI_MODEL_WORKER_ENABLED", "false").lower() == "true"
    model_tls = ssl.create_default_context(cafile=os.environ.get("PAMS_AI_MODEL_CA_FILE") or None) if model_enabled else None
    if urlsplit(broker).scheme != "amqps":
        raise ValueError("Worker messaging requires AMQPS")
    if not 1 <= concurrency <= 32 or not 0 <= delay <= 60:
        raise ValueError("Invalid worker concurrency or stub delay")
    logging.getLogger("aio_pika").setLevel(logging.CRITICAL)
    logging.getLogger("aiormq").setLevel(logging.CRITICAL)
    async with httpx.AsyncClient(
        base_url=base, verify=tls, trust_env=False, timeout=5,
        headers={"Authorization": "Bearer " + token},
    ) as http:
        client = WorkerClient(http)
        slots = asyncio.Semaphore(concurrency)

        async def consume(message, model_queue=False):
            async with slots:
                await process(message, client, delay, model_tls=model_tls, model_queue=model_queue)

        while True:
            try:
                connection = await aio_pika.connect(broker, ssl_context=tls, timeout=5)
                async with connection:
                    channel = await connection.channel()
                    await channel.set_qos(prefetch_count=concurrency)
                    queue = await channel.get_queue(QUEUE, ensure=False)
                    await queue.consume(consume)
                    if model_enabled:
                        model_channel = await connection.channel()
                        await model_channel.set_qos(prefetch_count=concurrency)
                        model_queue = await model_channel.get_queue(MODEL_QUEUE, ensure=False)
                        await model_queue.consume(partial(consume, model_queue=True))
                    LOG.info("Agent worker consuming deliveries model_queue=%s", model_enabled)
                    await asyncio.shield(connection.closed())
            except (aio_pika.exceptions.AMQPException, OSError, TimeoutError):
                LOG.warning("Worker broker connection unavailable")
            await asyncio.sleep(2)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    try:
        asyncio.run(worker())
    except (KeyError, ValueError, OSError):
        LOG.error("Worker configuration rejected")
        raise SystemExit(1) from None
