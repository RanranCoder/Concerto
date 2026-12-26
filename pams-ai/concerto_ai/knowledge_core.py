"""Knowledge calculations shared by standalone, HTTP and gRPC execution."""

import json
import re
import sys
import unicodedata
from itertools import chain, pairwise
from types import SimpleNamespace

MAX_CHUNKS = 500
MAX_LENGTH = 500
OVERLAP = 70
MAX_TERMS = 12
SENTENCE_END = re.compile(r"[。！？；!?;\n]")
LATIN = re.compile(r"[A-Za-z0-9_]{2,}")
CHINESE = re.compile(r"[\u4e00-\u9fa5]+")
PHRASE = re.compile(r"[A-Za-z0-9]{3,}|[^\x00-\x7f]+")
Window = tuple[int, int, int]


def rewrite_query(query: str) -> str:
    # Prefer the latest correction within the term cap. Never invent a search term.
    parts = query.split("\n\n用户在执行中补充的要求（与前文冲突时，以此为准）：\n")
    cleaned = []
    for part in reversed(parts):
        text = re.sub(
            r"^(?:请问|麻烦|请帮我|帮我|请查询|查询一下|查一下)[，,\s]*",
            "",
            part.strip(),
        )
        cleaned.append(text or part.strip())
    return "\n".join(cleaned)


def terms(query: str) -> dict[str, list[str]]:
    query = rewrite_query(query)
    tokens = dict.fromkeys(LATIN.findall(query))
    for match in CHINESE.finditer(query):
        run = match.group()
        if len(run) == 1:
            tokens[run] = None
        else:
            tokens.update(dict.fromkeys(a + b for a, b in pairwise(run)))
        if len(tokens) >= MAX_TERMS:
            break
    phrases: dict[str, None] = {}
    for run in PHRASE.findall(query):
        if run.isascii():
            phrases[run] = None
            continue
        han = "".join(
            char
            if unicodedata.name(char, "").startswith(
                ("CJK UNIFIED IDEOGRAPH", "CJK COMPATIBILITY IDEOGRAPH")
            )
            or char in "〇々〆"
            else " "
            for char in run
        )
        phrases.update(dict.fromkeys(part for part in han.split() if len(part) >= 3))
    return {"tokens": list(tokens)[:MAX_TERMS], "phrases": list(phrases)[:MAX_TERMS]}


def section_windows(text: str):
    if len(text) <= MAX_LENGTH:
        if text:
            yield 0, len(text)
        return

    start = end = 0
    boundaries = (match.end() for match in SENTENCE_END.finditer(text))
    for stop in chain(boundaries, (len(text),)):
        if stop == end:
            continue
        size = stop - end
        if size > MAX_LENGTH:
            if end > start:
                yield start, end
            for pos in range(end, stop, MAX_LENGTH - OVERLAP):
                yield pos, min(pos + MAX_LENGTH, stop)
                if pos + MAX_LENGTH >= stop:
                    break
            start = end = stop
            continue
        if stop - start > MAX_LENGTH:
            yield start, end
            overlap = min(OVERLAP, MAX_LENGTH - size) if end - start > OVERLAP else 0
            start = end - overlap
        end = stop
        if end - start + OVERLAP > MAX_LENGTH:
            yield start, end
            start = end
    if end > start:
        yield start, end


def chunk(sections: list[str]) -> list[Window]:
    result: list[Window] = []
    for section, content in enumerate(sections):
        for start, stop in section_windows(content):
            result.append((section, start, stop))
            if len(result) == MAX_CHUNKS:
                return result
    return result


def rank(candidates, limit: int) -> list[int]:
    best: dict[int, tuple[int, float]] = {}
    for position, candidate in enumerate(candidates):
        score = (0.4 if candidate.title_only else candidate.score) * candidate.weight
        previous = best.get(candidate.group)
        if previous is None or score > previous[1]:
            best[candidate.group] = (position, score)
    ordered = sorted(best.values(), key=lambda item: item[1], reverse=True)
    return [position for position, _ in ordered[:limit]]


def citations(markers: list[int], count: int) -> list[int]:
    return list(dict.fromkeys(index for index in markers if 1 <= index <= count))


def compute(request):
    match request["operation"]:
        case "terms":
            return terms(request["query"])
        case "chunks":
            return chunk(request["sections"])
        case "rank":
            return rank(
                [SimpleNamespace(**item) for item in request["candidates"]],
                request["limit"],
            )
        case "citations":
            return citations(request["markers"], request["count"])
        case _:
            raise ValueError("Unknown knowledge operation")


if __name__ == "__main__":
    for line in sys.stdin:
        print(json.dumps(compute(json.loads(line))), flush=True)
