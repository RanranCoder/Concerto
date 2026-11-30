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


async def complete(
    client: httpx.AsyncClient, connection: ModelConnection, messages: list[dict[str, str]],
    tools: list[ToolSpec], token_limit: int,
) -> ModelReply:
    credential = connection.credential
    functions = [{
        "name": tool.name, "description": tool.description, "parameters": tool.parameters, "strict": False,
    } for tool in tools]
    responses = credential.protocol == "openai_responses"
    if responses:
        request = {"model": credential.model, "input": messages, "stream": False,
                   "store": False, "max_output_tokens": token_limit}
        if functions:
            request["tools"] = [{"type": "function", **function} for function in functions]
    else:
        request = {"model": credential.model, "messages": messages, "stream": False,
                   "max_completion_tokens": token_limit}
        if functions:
            request["tools"] = [{"type": "function", "function": function} for function in functions]
    data = await request_model(client, connection, request)
    try:
        return _responses_reply(data) if responses else _chat_reply(data)
    except (ValueError, TypeError, KeyError, IndexError, AttributeError, RecursionError):
        raise ModelFailure() from None


async def request_model(client, connection: ModelConnection, request: dict, response_limit=MAX_RESPONSE_BYTES):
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
                return await _request(client, target, base.host, headers, request, response_limit)
            except (httpx.ConnectError, httpx.ConnectTimeout):
                # The request was never sent. Try the next address approved by Java.
                continue
        raise ModelFailure(retryable=True)
    except httpx.TransportError:
        raise ModelFailure(retryable=True) from None
    except (ValueError, TypeError, KeyError, IndexError, AttributeError, RecursionError):
        raise ModelFailure() from None


async def _request(client, target, hostname, headers, payload, response_limit):
    async with client.stream(
        "POST", target, json=payload, headers=headers, follow_redirects=False,
        extensions={"sni_hostname": hostname},
    ) as response:
        if response.status_code != 200:
            raise ModelFailure(response.status_code in {408, 429} or response.status_code >= 500)
        received = bytearray()
        async for chunk in response.aiter_bytes():
            if len(received) + len(chunk) > response_limit:
                raise ModelFailure()
            received.extend(chunk)
    return json.loads(received)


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
