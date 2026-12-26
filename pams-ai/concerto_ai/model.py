import ipaddress
import json
from dataclasses import dataclass

import httpx

from .contracts import ModelConnection, ToolSpec

MAX_RESPONSE_BYTES = 128 * 1024


class ModelFailure(Exception):
    def __init__(self, retryable: bool = False):
        self.retryable = retryable


@dataclass(frozen=True, repr=False)
class FunctionCall:
    name: str
    arguments: dict


@dataclass(frozen=True, repr=False)
class ModelReply:
    text: str
    calls: tuple[FunctionCall, ...]


def tool_definitions(tools: list[ToolSpec], responses: bool):
    functions = [{
        "name": tool.name, "description": tool.description, "parameters": tool.parameters, "strict": False,
    } for tool in tools]
    if responses:
        return [{"type": "function", **function} for function in functions]
    return [{"type": "function", "function": function} for function in functions]


async def complete(
    client: httpx.AsyncClient, connection: ModelConnection, messages: list[dict[str, str]],
    tools: list[ToolSpec], token_limit: int, *, on_text=None,
) -> ModelReply:
    credential = connection.credential
    responses = credential.protocol == "openai_responses"
    if responses:
        request = {"model": credential.model, "input": messages, "stream": True,
                   "store": False, "max_output_tokens": token_limit}
    else:
        request = {"model": credential.model, "messages": messages, "stream": True,
                   "max_completion_tokens": token_limit}
    if tools:
        request["tools"] = tool_definitions(tools, responses)
    data = await request_model(client, connection, request, on_text=on_text)
    try:
        return _responses_reply(data) if responses else _chat_reply(data)
    except (ValueError, TypeError, KeyError, IndexError, AttributeError, RecursionError):
        raise ModelFailure() from None


async def request_model(client, connection: ModelConnection, request: dict, response_limit=MAX_RESPONSE_BYTES, *, on_text=None):
    credential = connection.credential
    suffix = "/responses" if credential.protocol == "openai_responses" else "/chat/completions"
    try:
        base = httpx.URL(credential.base_url)
        if base.scheme != "https" or not base.host or base.userinfo or base.query or base.fragment:
            raise ModelFailure()
        authority = (f"[{base.host}]" if ":" in base.host else base.host) + (f":{base.port}" if base.port else "")
        headers = {"Authorization": "Bearer " + credential.api_key, "Host": authority}
        for candidate in connection.addresses[:4]:
            # Connect to an approved IP while validating TLS against the service hostname.
            address = ipaddress.ip_address(candidate)
            target = base.copy_with(host=str(address), path=base.path.rstrip("/") + suffix)
            try:
                return await _request(client, target, base.host, headers, request, response_limit, on_text)
            except (httpx.ConnectError, httpx.ConnectTimeout):
                # The request was never sent. Try the next address approved by Java.
                continue
        raise ModelFailure(retryable=True)
    except httpx.TransportError:
        raise ModelFailure(retryable=True) from None
    except (ValueError, TypeError, KeyError, IndexError, AttributeError, RecursionError):
        raise ModelFailure() from None


async def _request(client, target, hostname, headers, payload, response_limit, on_text):
    async with client.stream(
        "POST", target, json=payload, headers=headers, follow_redirects=False,
        extensions={"sni_hostname": hostname},
    ) as response:
        if response.status_code != 200:
            raise ModelFailure(response.status_code in {408, 429} or response.status_code >= 500)
        if payload.get("stream") and "text/event-stream" in response.headers.get("content-type", "").lower():
            # Each provider token carries its own JSON envelope. Bound wire and reconstructed sizes separately.
            data = await _stream_reply(response, "input" in payload, response_limit + 1024 * 1024, on_text)
            if len(json.dumps(data, ensure_ascii=False).encode("utf8")) > response_limit:
                raise ModelFailure()
            return data
        received = bytearray()
        async for chunk in response.aiter_bytes():
            if len(received) + len(chunk) > response_limit:
                raise ModelFailure()
            received.extend(chunk)
    return json.loads(received)


async def _frames(response, limit):
    # Bound even unterminated frames before decoding. UTF-8 code points may span reads.
    pending = bytearray()
    data = []
    async for chunk in response.aiter_bytes():
        limit -= len(chunk)
        if limit < 0:
            raise ModelFailure()
        pending.extend(chunk)
        *lines, tail = pending.split(b"\n")
        pending = bytearray(tail)
        for line in lines:
            line = line.removesuffix(b"\r")
            if line.startswith(b"data:"):
                data.append(line[5:].lstrip(b" "))
            elif not line and data:
                yield b"\n".join(data).decode("utf8")
                data.clear()


async def _stream_reply(response, responses, limit, on_text):
    text = ""
    calls = {}
    finish = None
    async for frame in _frames(response, limit):
        if frame == "[DONE]":
            if responses or finish not in ("stop", "tool_calls"):
                raise ModelFailure()
            if sorted(calls) != list(range(len(calls))) or bool(calls) != (finish == "tool_calls"):
                raise ModelFailure()
            message = {"content": text, "tool_calls": [{"function": calls[i]} for i in sorted(calls)]}
            return {"choices": [{"message": message, "finish_reason": finish}]}
        event = json.loads(frame)
        if "error" in event:
            raise ModelFailure()
        if responses:
            kind = event["type"]
            if kind == "response.completed":
                result = event["response"]
                if text and _responses_reply(result).text != text:
                    raise ModelFailure()
                return result
            if kind in ("error", "response.failed", "response.incomplete"):
                raise ModelFailure()
            if kind != "response.output_text.delta":
                continue
            part = event["delta"]
        else:
            if not event["choices"]:  # usage-only frame
                continue
            choice = event["choices"][0]
            if finish is not None or choice.get("index", 0) != 0:
                raise ModelFailure()
            finish = choice.get("finish_reason")
            delta = choice["delta"]
            part = delta.get("content") or ""
            for call in delta.get("tool_calls") or []:
                index = call["index"]
                if type(index) is not int or not 0 <= index < 128:
                    raise ModelFailure()
                target = calls.setdefault(index, {"name": "", "arguments": ""})
                for key in target:
                    target[key] += call.get("function", {}).get(key) or ""
        if part:
            text += part
            if on_text and not calls:
                await on_text(part)
    # Never execute partial tool arguments or commit a truncated answer.
    raise ModelFailure(retryable=True)


def _function(value: dict) -> FunctionCall:
    name = value["name"]
    source = value["arguments"]
    if not isinstance(name, str) or not isinstance(source, str) or len(name) > 64 or len(source) > 32 * 1024:
        raise ModelFailure()
    args = json.loads(source)
    if not isinstance(args, dict):
        raise ModelFailure()
    return FunctionCall(name, args)


def _responses_reply(data: dict) -> ModelReply:
    if data["status"] != "completed":
        raise ModelFailure()
    text = []
    calls = []
    for output in data["output"]:
        if output["type"] == "message":
            text.extend(part["text"] for part in output["content"] if part["type"] == "output_text")
        elif output["type"] == "function_call":
            calls.append(_function(output))
        elif output["type"] != "reasoning":
            raise ModelFailure()
    return ModelReply("".join(text), tuple(calls))


def _chat_reply(data: dict) -> ModelReply:
    choice = data["choices"][0]
    if choice.get("finish_reason") not in ("stop", "tool_calls"):
        raise ModelFailure()
    message = choice["message"]
    text = message.get("content") or ""
    if not isinstance(text, str):
        raise ModelFailure()
    return ModelReply(text, tuple(_function(call["function"]) for call in (message.get("tool_calls") or [])))
