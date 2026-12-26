"""Pure knowledge calculations. Source metadata and permissions stay in Java."""

from typing import Annotated

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from . import knowledge_core
from .knowledge_core import (
    MAX_CHUNKS,
    MAX_LENGTH,
    MAX_TERMS,
    OVERLAP,
    Window,
    chunk,
    rewrite_query,
    section_windows,
    terms,
)
from .local_runtime import ANSWER_POLICY

__all__ = [
    "MAX_CHUNKS",
    "MAX_LENGTH",
    "MAX_TERMS",
    "OVERLAP",
    "Window",
    "chunk",
    "terms",
    "rewrite_query",
    "section_windows",
    "answer_messages",
    "rank",
    "citations",
    "router",
    "TextQuery",
    "Sections",
    "Ranking",
    "Candidate",
    "Markers",
]


def answer_messages(messages):
    # Keep Java's approved fragment numbers and organization prompt intact.
    system, *evidence = messages
    return [{**system, "content": system["content"] + ANSWER_POLICY}, *evidence]


class TextQuery(BaseModel):
    query: Annotated[str, Field(max_length=8192)]


class Sections(BaseModel):
    sections: Annotated[list[str], Field(max_length=50_000)]


class Candidate(BaseModel):
    group: int
    score: float = Field(allow_inf_nan=False, ge=0)
    weight: float = Field(allow_inf_nan=False, ge=0)
    title_only: bool


class Ranking(BaseModel):
    candidates: Annotated[list[Candidate], Field(max_length=1024)]
    limit: int = Field(ge=1, le=512)


class Markers(BaseModel):
    markers: Annotated[list[int], Field(max_length=8192)]
    count: int = Field(ge=0, le=512)


def rank(request: Ranking) -> list[int]:
    return knowledge_core.rank(request.candidates, request.limit)


def citations(request: Markers) -> list[int]:
    return knowledge_core.citations(request.markers, request.count)


def router(auth) -> APIRouter:
    api = APIRouter(prefix="/internal/knowledge/v1", dependencies=[Depends(auth)])

    @api.post("/terms")
    def compute_terms(request: TextQuery) -> dict[str, list[str]]:
        return terms(request.query)

    @api.post("/rank")
    def compute_rank(request: Ranking) -> list[int]:
        return rank(request)

    @api.post("/citations")
    def compute_citations(request: Markers) -> list[int]:
        return citations(request)

    @api.post("/chunks")
    def compute_chunks(request: Sections) -> list[Window]:
        return chunk(request.sections)

    return api
