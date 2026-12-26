import json
import re
import ssl
import threading
from contextlib import contextmanager, suppress
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SYNTHETIC_MODEL_KEY = "fixture-only-provider-key"
SYNTHETIC_MASTER_KEY = "YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE="
SYNTHETIC_CIPHERTEXT = "AAAAAAAAAAAAAAAA.833IxZ3PWdUeRZFUtstL6byRSJ2RVwZdHbPpdo7LW4zOBKZ00cPHyWw="


@contextmanager
def model_server(cert, key):
    records = []
    unblock = threading.Event()
    parallel_reads = threading.Barrier(2, timeout=8)

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            responses = self.path == "/v1/responses"
            messages = body["input" if responses else "messages"]
            allowed = self.headers.get("Authorization") == "Bearer " + SYNTHETIC_MODEL_KEY
            records.append((self.path, body, allowed))
            system = messages[0]["content"]
            prompt = messages[-1].get("content", "")
            name = "queryActivityOverview"
            arguments = {}
            transcript = json.dumps(messages, ensure_ascii=False)
            if "普通取消夹具" in transcript:
                unblock.wait(15)
            if "瞬时超时夹具" in transcript and sum(
                "瞬时超时夹具" in json.dumps(row, ensure_ascii=False) for row in records
            ) == 1:
                self.send_error(408)
                return
            if "connection_probe" in transcript:
                calls = not any(item.get("role") == "tool" for item in messages)
                name, text = "connection_probe", "" if calls else "OK"
            elif "附件续读夹具" in transcript and "协调 Agent" not in system:
                source = re.search(r"附件续读夹具#(\d+)", transcript)
                name = "readMaterialDocument"
                arguments = {"materialId": int(source[1])}
                evidence = transcript.replace(chr(92), "")
                fingerprint = re.search(r'"baseline":\s*"([^"]+)"', evidence)
                if fingerprint:
                    arguments.update(cursor=4, baseline=fingerprint[1])
                calls = "续读末页" not in transcript
                text = "" if calls else "已核对续读末页"
            elif "普通对话补充夹具" in prompt and body.get("tools"):
                unblock.wait(15)
                calls = "只需回答" not in prompt
                name, arguments = "createActivity", {"name": "不应创建", "startDate": "2026-12-10"}
                text = "" if calls else "已按补充要求回答"
            elif "协作规划夹具" in prompt:
                goal = json.loads(prompt)["goal"]
                text = json.dumps({"goal": goal, "constraints": [], "clarifications": [], "steps": [{
                    "id": 1, "agent": "retrieval", "capability": "queryActivityOverview", "task": "核对活动数据",
                    "dependsOn": [], "inputBindings": [], "completionCriteria": "工具返回授权的活动事实",
                }]}, ensure_ascii=False)
                calls = False
            elif "预发联合演练" in transcript:
                calls = "你是检索专家" in system and not any(item.get("role") == "tool" for item in messages)
                text = "" if calls else "已完成活动情况核对。"
            elif "协作夹具" in transcript:
                has_result = any(item.get("type") == "function_call_output" or item.get("role") == "tool"
                                 for item in messages)
                if "你是检索专家" in system:
                    if "并行协作夹具" in transcript and not has_result:
                        parallel_reads.wait()
                        if "仅查询本人的待办" in transcript:
                            name = "queryMyPendingWork"
                    calls = not has_result
                    text = "已核对活动数据。" if has_result else ""
                elif "并行协作夹具" in transcript:
                    calls = True
                    name = "outsideExpertScope"
                    text = ""
                elif "你是策划专家" in system:
                    calls = True
                    name = "createActivity"
                    name_suffix = " Chat" if "协作确认活动 Chat" in transcript else ""
                    arguments = {"name": "协作确认活动" + name_suffix, "startDate": "2026-12-10"}
                    text = ""
                elif "【正文】" in prompt:
                    calls = False
                    text = '{"issues":[]}'
                else:
                    calls = False
                    text = "PASS 已审查协作结果。"
            elif "协调 Agent" in system:
                if "暂停模型夹具" in prompt:
                    unblock.wait(timeout=20)
                text = "协调摘要包含合成号码 13912345678"
                calls = False
            elif "【资料】" in prompt:
                if "暂停知识问答夹具" in prompt:
                    unblock.wait(timeout=20)
                text = "补充后的答案 [1]" if "以补充要求为准" in prompt else "知识问答夹具完成 [1]"
                if "预发时限" in prompt:
                    text = "七天 [1]"
                calls = False
            elif "流式正文夹具" in prompt:
                text = "第一段" + "资料已核对。" * 6 + "联系 13812345678，结束。"
                calls = False
            elif "工具覆盖夹具" in prompt:
                inputs = json.loads(prompt)
                name, arguments = json.loads(inputs["prompt"].split("工具覆盖夹具", 1)[1])
                calls = not inputs.get("tool_results") and name in {t["name"] for t in body.get("tools", [])}
                text = "" if calls else "已核对工具结果。"
            elif "批次七多轮夹具" in prompt:
                inputs = json.loads(prompt)
                activity = int(re.search(r"#([0-9]+)", inputs["prompt"])[1])
                if inputs.get("tool_results"):
                    name = "draftPlanSections"
                    arguments = {"activityId": activity, "documentBody": "<p>多轮验证正文</p>", "saveDraft": True}
                else:
                    name = "getActivityDetail"
                    arguments = {"activityId": activity}
                calls = True
                text = ""
            elif (body.get("tools") and '"tool_results"' not in prompt
                  and not any(item.get("type") == "function_call_output" for item in messages)):
                text = ""
                calls = True
                if "普通预览夹具" in transcript or ("创建活动" in prompt and "Java 回执已确认" not in prompt):
                    name = "createActivity"
                    arguments = {"name": "Python 撤权活动" if "撤权" in prompt else "Python 确认活动"}
                    if "缺日期" not in prompt:
                        arguments["startDate"] = "2030-12-10" if "2030-12-10" in prompt else "2026-12-10"
            else:
                text = "Python 模型夹具完成 13712345678"
                calls = False
            encoded_args = json.dumps(arguments, ensure_ascii=False)
            if responses:
                item = {"type": "function_call", "call_id": "call_fixture", "name": name, "arguments": encoded_args} if calls else {
                    "type": "message", "content": [{"type": "output_text", "text": text}],
                }
                result = {"status": "completed", "output": [item]}
            else:
                message = {"content": text}
                if calls:
                    message["tool_calls"] = [{"id": "call_fixture", "function": {"name": name, "arguments": encoded_args}}]
                result = {"choices": [{"message": message, "finish_reason": "tool_calls" if calls else "stop"}]}
            data = json.dumps(result, ensure_ascii=False).encode()
            streaming = body.get("stream")
            if streaming:
                pieces = [] if calls else [text[:3], text[3:-5], text[-5:]] if len(text) > 8 else [text]
                if responses:
                    events = [{"type": "response.output_text.delta", "delta": part} for part in pieces]
                    events.append({"type": "response.completed", "response": result})
                else:
                    deltas = [{"content": part} for part in pieces]
                    if calls:
                        deltas.append({"tool_calls": [{"index": 0, **message["tool_calls"][0]}]})
                    events = [{"choices": [{"delta": delta}]} for delta in deltas]
                    events.append({"choices": [{"delta": {}, "finish_reason": result["choices"][0]["finish_reason"]}]})
                data = "".join(f"data: {json.dumps(event)}\n\n" for event in events).encode()
                if not responses:
                    data += b"data: [DONE]\n\n"
            with suppress(OSError):
                self.send_response(200 if allowed else 401)
                self.send_header("Content-Type", "text/event-stream" if streaming else "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                if streaming and "流式正文夹具" in prompt and "协调 Agent" not in system:
                    first, data = data.split(b"\n\n", 1)
                    self.wfile.write(first + b"\n\n")
                    self.wfile.flush()
                    unblock.wait(15)
                self.wfile.write(data)

        def log_message(self, *_):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert, key)
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"https://127.0.0.1:{server.server_port}/v1", records, unblock
    finally:
        unblock.set()
        server.shutdown()
        thread.join(timeout=5)
        server.server_close()
