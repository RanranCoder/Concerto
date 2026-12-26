from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Delivery(StrictModel):
    event_id: UUID
    job_id: UUID
    dispatch_version: int = Field(ge=1, strict=True)
    org_id: int = Field(ge=1, strict=True)
    type: Literal["agent.chat.stub"]
    schema_version: int = Field(ge=1, le=1, strict=True)
    trace_id: UUID


class ModelDelivery(StrictModel):
    event_id: UUID
    job_id: UUID
    dispatch_version: int = Field(ge=1, strict=True)
    org_id: int = Field(ge=1, strict=True)
    type: Literal["agent.chat.model"]
    schema_version: int = Field(ge=2, le=2, strict=True)
    trace_id: UUID


class Lease(StrictModel):
    attempt: int = Field(ge=1, strict=True)
    lease_token: UUID = Field(repr=False)
    input_version: int = Field(ge=1, le=1, strict=True)
    prompt: str = Field(max_length=2000, repr=False)
    renew_after_seconds: int = Field(ge=2, le=40, strict=True)


class ModelLease(Lease):
    input_version: int = Field(ge=2, le=2, strict=True)


class LeaseProof(StrictModel):
    event_id: UUID
    dispatch_version: int
    org_id: int
    attempt: int
    lease_token: UUID = Field(repr=False)

    @classmethod
    def from_lease(cls, delivery: Delivery | ModelDelivery, lease: Lease) -> "LeaseProof":
        return cls(
            event_id=delivery.event_id,
            dispatch_version=delivery.dispatch_version,
            org_id=delivery.org_id,
            attempt=lease.attempt,
            lease_token=lease.lease_token,
        )


class ModelCredential(StrictModel):
    protocol: Literal["openai_responses", "openai_chat_completions"]
    base_url: str
    model: str
    api_key: str = Field(repr=False)


class ModelConnection(StrictModel):
    credential: ModelCredential = Field(repr=False)
    addresses: list[str] = Field(min_length=1)


class ContextMessage(StrictModel):
    role: Literal["USER", "ASSISTANT"]
    content: str = Field(repr=False)


class ToolSpec(StrictModel):
    name: str
    description: str
    parameters: dict
    schema_version: str = "1"


class ModelTurn(StrictModel):
    connection: ModelConnection = Field(repr=False)
    history: list[ContextMessage] = Field(repr=False)
    summary: str | None = Field(repr=False)
    tools: list[ToolSpec]
    context_bytes: int = Field(default=64512, ge=0)
    allow_answer_progress: bool = False
