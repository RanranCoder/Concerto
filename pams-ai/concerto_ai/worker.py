import asyncio
import json
import logging
import math
import os
import ssl
from functools import partial
from urllib.parse import urlsplit
from uuid import UUID, uuid4

import aio_pika
import httpx
from pydantic import ValidationError

from concerto.contracts.agent.v1 import agent_pb2 as agent
from concerto.contracts.agent.v1.agent_pb2_grpc import AgentWorkerServiceStub

from .contracts import (
    ContextMessage,
    Delivery,
    Lease,
    LeaseProof,
    ModelConnection,
    ModelDelivery,
    ModelLease,
    ModelTurn,
    ToolSpec,
)
from .model import ModelFailure
from .orchestration import run_knowledge, run_model
from .worker_transport import (
    CallbackUnavailable,
    Fenced,
    InvalidCallback,
    callback_transport,
    post,
    rpc,
    wait_for_broker_close,
)

LOG = logging.getLogger("concerto.worker")
QUEUE = "concerto.agent.python.v1.work"
MODEL_QUEUE = "concerto.agent.python.v2.work"
KNOWLEDGE_QUEUE = "concerto.agent.python.knowledge.v1.work"
STUB_REPLY = "Python 规则模式已处理本轮请求。"


class WorkerClient:
    tool_rounds = 1
    def __init__(self, http: httpx.AsyncClient):
        self.http = http

    async def post(self, job_id: UUID, operation: str, body: dict) -> httpx.Response:
        return await post(self.http, job_id, operation, body)

    async def claim(self, delivery: Delivery | ModelDelivery) -> Lease | None:
        response = await self.post(delivery.job_id, "claim", delivery.model_dump(mode="json"))
        lease_type = ModelLease if isinstance(delivery, ModelDelivery) else Lease
        return None if response.status_code == 204 else lease_type.model_validate_json(response.content)

    async def progress(self, job: UUID, proof: dict):
        await self.post(job, "progress", proof)

    async def renew(self, job: UUID, proof: dict):
        await self.post(job, "renew", proof)

    async def turn(self, job, proof, summary, turn_id):
        response = await self.post(job, "model-turn", {"lease": proof, "summary": summary})
        return ModelTurn.model_validate_json(response.content)

    async def invoke(self, job, proof, tool, arguments, call_id):
        if not _legacy_arguments(arguments):
            return "工具参数不符合当前协议。"
        response = await self.post(job, "model-tool", {"lease": proof, "name": tool.name, "arguments": arguments})
        output = response.json()
        return None if output.get("waiting") is True else output["content"]

    async def complete(self, job, proof, result):
        await self.post(job, "complete", {"lease": proof, **result})


class GrpcWorkerClient:
    tool_rounds = 3
    def __init__(self, channel):
        self.stub = AgentWorkerServiceStub(channel)

    async def claim(self, delivery: Delivery | ModelDelivery, *, knowledge_answer: bool = False) -> Lease | None:
        model = isinstance(delivery, ModelDelivery)
        response = await rpc(self.stub.ClaimJob, agent.ClaimJobRequest(
            job_id=str(delivery.job_id), event_id=str(delivery.event_id), org_id=delivery.org_id,
            dispatch_version=delivery.dispatch_version, dispatch_schema_version=delivery.schema_version,
            trace_id=str(delivery.trace_id), kind=agent.JOB_KIND_MODEL if model else agent.JOB_KIND_RULE,
            knowledge_answer=knowledge_answer,
        ))
        if not response.HasField("lease"):
            return None
        lease = response.lease
        if (lease.job_id != str(delivery.job_id) or lease.event_id != str(delivery.event_id)
                or lease.dispatch_version != delivery.dispatch_version):
            raise CallbackUnavailable()
        lease_type = ModelLease if model else Lease
        return lease_type(attempt=lease.attempt, lease_token=lease.lease_token, input_version=response.input_version,
                          prompt=response.prompt, renew_after_seconds=response.renew_after_seconds)

    @staticmethod
    def _lease(job, proof):
        return agent.AgentLease(job_id=str(job), event_id=proof["event_id"], dispatch_version=proof["dispatch_version"],
                                attempt=proof["attempt"], lease_token=proof["lease_token"])

    async def progress(self, job, proof):
        await rpc(self.stub.ReportProgress, agent.ReportProgressRequest(lease=self._lease(job, proof)), retry=True)

    async def renew(self, job, proof):
        await rpc(self.stub.RenewLease, agent.RenewLeaseRequest(lease=self._lease(job, proof)), retry=True)

    async def answer_progress(self, job, proof, turn_id, prefix):
        await rpc(self.stub.ReportProgress, agent.ReportProgressRequest(
            lease=self._lease(job, proof), turn_id=str(turn_id), answer_prefix=prefix,
        ), retry=True)

    async def turn(self, job, proof, summary, turn_id):
        lease = self._lease(job, proof)
        turn = await rpc(self.stub.PrepareModelTurn, agent.PrepareModelTurnRequest(
            lease=lease, summary=summary, turn_id=str(turn_id),
        ), retry=True)
        directory = await rpc(self.stub.ListTools, agent.ListToolsRequest(lease=lease), retry=True)
        response = await rpc(self.stub.GetModelConnection, agent.GetModelConnectionRequest(lease=lease), retry=True)
        roles = {agent.CONTEXT_ROLE_USER: "USER", agent.CONTEXT_ROLE_ASSISTANT: "ASSISTANT"}
        try:
            return ModelTurn(
                connection=self._model_connection(response.connection),
                history=[ContextMessage(role=roles[item.role], content=item.content) for item in turn.history],
                summary=turn.summary if turn.HasField("summary") else None,
                context_bytes=turn.context_bytes if turn.HasField("context_bytes") else 64512,
                allow_answer_progress=turn.allow_answer_progress,
                tools=[ToolSpec(name=spec.tool.tool_id, schema_version=spec.tool.schema_version,
                                description=spec.description, parameters=json.loads(spec.parameters_schema_json))
                       for spec in directory.tools],
            )
        except (ValueError, KeyError):
            raise CallbackUnavailable() from None

    @staticmethod
    def _model_connection(connection):
        protocols = {
            agent.MODEL_PROTOCOL_RESPONSES: "openai_responses",
            agent.MODEL_PROTOCOL_CHAT_COMPLETIONS: "openai_chat_completions",
        }
        try:
            return ModelConnection(credential={
                "protocol": protocols[connection.protocol], "base_url": connection.base_url,
                "model": connection.model, "api_key": connection.api_key,
            }, addresses=list(connection.addresses))
        except (KeyError, ValueError):
            raise CallbackUnavailable() from None

    async def knowledge_turn(self, job, proof):
        turn_id = str(uuid4())
        response = await rpc(self.stub.PrepareKnowledgeAnswer, agent.PrepareKnowledgeAnswerRequest(
            lease=self._lease(job, proof), turn_id=turn_id,
        ), timeout=12, retry=True)
        if not response.HasField("model_input"):
            return turn_id, None
        turn = response.model_input
        return turn_id, (self._model_connection(turn.connection), [
            {"role": "system", "content": turn.system_prompt},
            *({"role": "user", "content": prompt} for prompt in turn.user_messages),
        ])

    async def invoke(self, job, proof, tool, arguments, call_id):
        try:
            encoded = json.dumps(arguments, sort_keys=True, allow_nan=False, ensure_ascii=False).encode()
        except (ValueError, RecursionError):
            return "工具参数无效。"
        if len(encoded) > 65536:
            return "工具参数超过长度限制。"
        response = await rpc(self.stub.InvokeTool, agent.InvokeToolRequest(
            lease=self._lease(job, proof), tool=agent.ToolRef(tool_id=tool.name, schema_version=tool.schema_version),
            call_id=str(call_id), arguments_json=encoded,
        ), retry=True)
        if response.outcome == agent.TOOL_OUTCOME_RETURNED:
            return response.content
        if response.outcome in (agent.TOOL_OUTCOME_WAITING_FOR_INPUT, agent.TOOL_OUTCOME_WAITING_FOR_CONFIRMATION,
                                agent.TOOL_OUTCOME_JOB_COMPLETED):
            return None
        raise CallbackUnavailable()

    async def complete(self, job, proof, result):
        response = await rpc(self.stub.CompleteJob, agent.CompleteJobRequest(
            lease=self._lease(job, proof), operation_id=str(uuid4()),
            status=agent.CompletionStatus.Value("COMPLETION_STATUS_" + result["status"]), reply=result.get("reply"),
            knowledge_turn_id=result.get("knowledge_turn_id"),
        ), retry=True)
        return response.knowledge_replan


def _legacy_arguments(arguments: dict) -> bool:
    return len(arguments) <= 10 and all(
        (type(value) is int and -(2**53) < value < 2**53)
        or (type(value) is float and math.isfinite(value))
        or (isinstance(value, str) and len(value) <= 100)
        for value in arguments.values()
    )


async def execute(
    client: WorkerClient | GrpcWorkerClient, delivery: Delivery | ModelDelivery, delay: float,
    model_tls: ssl.SSLContext | None = None,
    *, knowledge_answer: bool = False,
) -> None:
    if knowledge_answer:
        if not isinstance(client, GrpcWorkerClient):
            raise InvalidCallback()
        lease = await client.claim(delivery, knowledge_answer=True)
    else:
        lease = await client.claim(delivery)
    if lease is None:
        return
    proof = LeaseProof.from_lease(delivery, lease).model_dump(mode="json")
    job = delivery.job_id
    await client.progress(job, proof)

    async def compute():
        if knowledge_answer:
            await run_knowledge(client, job, proof, model_tls)
            return None
        if isinstance(delivery, ModelDelivery):
            return await run_model(client, job, proof, lease.prompt, model_tls)
        await asyncio.sleep(delay)
        return STUB_REPLY

    execution = asyncio.create_task(compute())
    async def heartbeat():
        while True:
            await asyncio.sleep(lease.renew_after_seconds)
            await client.renew(job, proof)

    renewal = asyncio.create_task(heartbeat())
    try:
        completed, _ = await asyncio.wait((execution, renewal), return_when=asyncio.FIRST_COMPLETED)
        if renewal in completed:
            await renewal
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
        renewal.cancel()
        await asyncio.gather(execution, renewal, return_exceptions=True)
    await client.complete(job, proof, result)


async def process(
    message: aio_pika.abc.AbstractIncomingMessage, client: WorkerClient | GrpcWorkerClient, delay: float,
    *, model_tls: ssl.SSLContext | None = None, model_queue: bool = False, knowledge_answer: bool = False,
) -> None:
    async with message.process(requeue=True, ignore_processed=True):
        try:
            if len(message.body) > 4096:
                raise ValueError
            delivery_type = ModelDelivery if model_queue or knowledge_answer else Delivery
            delivery = delivery_type.model_validate_json(message.body)
            if (str(delivery.event_id) != message.message_id or delivery.trace_id != delivery.job_id
                    or max(delivery.org_id, delivery.dispatch_version) >= 2**63):
                raise ValueError
        except (ValidationError, ValueError):
            LOG.warning("Rejected unsupported worker delivery")
            await message.reject(requeue=False)
            return
        try:
            await execute(client, delivery, delay, model_tls, knowledge_answer=knowledge_answer)
        except Fenced:
            pass
        except InvalidCallback:
            LOG.warning("Worker callback contract invalid job=%s", delivery.job_id)
            await message.reject(requeue=False)
        except httpx.HTTPStatusError as failure:
            if failure.response.status_code not in (400, 422):
                LOG.warning("Worker callback rejected job=%s", delivery.job_id)
                await asyncio.sleep(1)
                await message.nack(requeue=True)
            else:
                LOG.warning("Worker callback contract invalid job=%s", delivery.job_id)
                await message.reject(requeue=False)
        except (httpx.TransportError, ValidationError, CallbackUnavailable):
            LOG.warning("Worker callback unavailable job=%s", delivery.job_id)
            await asyncio.sleep(1)
            await message.nack(requeue=True)


async def worker() -> None:
    broker = os.environ["PAMS_AI_AMQP_URL"]
    ca = os.environ["PAMS_AI_CA_FILE"]
    concurrency = int(os.environ.get("PAMS_AI_WORKER_CONCURRENCY", "2"))
    delay = float(os.environ.get("PAMS_AI_STUB_DELAY_SECONDS", "0"))
    tls = ssl.create_default_context(cafile=ca)
    model_enabled = os.environ.get("PAMS_AI_MODEL_WORKER_ENABLED", "false").lower() == "true"
    knowledge_enabled = os.environ.get("PAMS_AI_KB_ANSWER_WORKER_ENABLED", "false").lower() == "true"
    model_tls = ssl.create_default_context(cafile=os.environ.get("PAMS_AI_MODEL_CA_FILE") or None) if model_enabled else None
    if urlsplit(broker).scheme != "amqps":
        raise ValueError("Worker messaging requires AMQPS")
    if not 1 <= concurrency <= 32 or not 0 <= delay <= 60:
        raise ValueError("Invalid worker concurrency or stub delay")
    logging.getLogger("aio_pika").setLevel(logging.CRITICAL)
    logging.getLogger("aiormq").setLevel(logging.CRITICAL)
    async with callback_transport(tls) as (transport, connection):
        if knowledge_enabled and (not model_enabled or transport != "grpc"):
            raise ValueError("Knowledge answers require the gRPC model worker")
        client = GrpcWorkerClient(connection) if transport == "grpc" else WorkerClient(connection)
        slots = asyncio.Semaphore(concurrency)

        async def consume(message, **queue_options):
            async with slots:
                await process(message, client, delay, model_tls=model_tls, **queue_options)

        while True:
            try:
                connection = await aio_pika.connect(broker, ssl_context=tls, timeout=5)
                async with connection:
                    consumers = [(QUEUE, consume)]
                    if model_enabled:
                        consumers.append((MODEL_QUEUE, partial(consume, model_queue=True)))
                    if knowledge_enabled:
                        consumers.append((KNOWLEDGE_QUEUE, partial(consume, knowledge_answer=True)))
                    channels = []
                    for name, consumer in consumers:
                        channel = await connection.channel()
                        await channel.set_qos(prefetch_count=concurrency)
                        queue = await channel.get_queue(name, ensure=False)
                        await queue.consume(consumer)
                        channels.append(channel)
                    LOG.info("Agent worker consuming deliveries model_queue=%s", model_enabled)
                    await wait_for_broker_close(connection, channels)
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
