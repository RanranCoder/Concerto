import asyncio

import httpx
import pytest

from concerto_ai.api import create_app
from concerto_ai.knowledge import (
    MAX_CHUNKS,
    MAX_LENGTH,
    MAX_TERMS,
    OVERLAP,
    chunk,
    terms,
)


@pytest.mark.parametrize("body", ["长" * 900, "长" * 420 + "。" + "较长" * 248, "甲。\n" * 365, "𠮷" * 942])
def test_windows_cover_codepoints_and_respect_chunk_limits(body):
    covered = 0
    for part, start, stop in chunk(["", body]):
        assert part == 1
        assert 0 <= covered - start <= OVERLAP
        assert covered < stop <= len(body)
        assert stop - start <= MAX_LENGTH
        covered = stop
    assert covered == len(body)
    assert len(chunk(["条"] * (MAX_CHUNKS + 1))) == MAX_CHUNKS


def test_chinese_and_latin_terms_follow_java_precedence():
    assert terms("Review2026，组织部？党 𠮷禾工作室") == {
        "tokens": ["Review2026", "组织", "织部", "党", "禾工", "工作", "作室"],
        "phrases": ["Review2026", "组织部", "𠮷禾工作室"],
    }
    assert len(terms(" ".join(f"A{i}" for i in range(20)))["tokens"]) == MAX_TERMS


def test_internal_endpoints_accept_only_service_identity(monkeypatch):
    secret = "independent-" * 4
    monkeypatch.setenv("PAMS_AI_API_TOKEN", secret)
    async def check():
        transport = httpx.ASGITransport(app=create_app())
        async with httpx.AsyncClient(transport=transport, base_url="http://internal") as client:
            route = "/internal/knowledge/v1/"
            markers = {"markers": [3, 2, 3, 0, 999, 1], "count": 3}
            assert (await client.post(route + "citations", json=markers)).status_code == 401
            headers = {"Authorization": "Bearer " + secret}
            organized = await client.post(route + "citations", json=markers, headers=headers)
            assert organized.json() == [3, 2, 1]
            windows = await client.post(route + "chunks", json={"sections": ["甲。"]}, headers=headers)
            assert windows.json() == [[0, 0, 2]]
            payload = {"limit": 3, "candidates": [
                {"group": 1, "score": 1, "weight": 1, "title_only": False},
                {"group": 2, "score": 1, "weight": 1, "title_only": False},
                {"group": 1, "score": 2, "weight": 0.5, "title_only": False},
                {"group": 3, "score": 30, "weight": 1, "title_only": True},
            ]}
            ranking = await client.post(route + "rank", json=payload, headers=headers)
            assert ranking.json() == [0, 1, 3]

    asyncio.run(check())


def test_corrections_have_priority_over_long_initial_query():
    query = "请问，" + "志愿时长与活动签到培训材料审批" * 3
    query += "\n\n用户在执行中补充的要求（与前文冲突时，以此为准）：\n请帮我查询财务报销"
    result = terms(query)
    assert "财务" in result["tokens"] and "报销" in result["tokens"]
    assert all(term in query for group in result.values() for term in group)
