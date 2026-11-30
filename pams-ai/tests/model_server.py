import json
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

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            responses = self.path == "/v1/responses"
            messages = body["input" if responses else "messages"]
            allowed = self.headers.get("Authorization") == "Bearer " + SYNTHETIC_MODEL_KEY
            records.append((self.path, body, allowed))
            system = messages[0]["content"]
            prompt = messages[-1]["content"]
            name = "queryActivityOverview"
            arguments = {}
            if "协调 Agent" in system:
                if "暂停模型夹具" in prompt:
                    unblock.wait(timeout=20)
                text = "协调摘要包含合成号码 13912345678"
                calls = False
            elif "【资料】" in prompt:
                if "暂停知识问答夹具" in prompt:
                    unblock.wait(timeout=20)
                text = "补充后的答案 [1]" if "以补充要求为准" in prompt else "知识问答夹具完成 [1]"
                calls = False
            elif body.get("tools"):
                text = ""
                calls = True
                if "创建活动" in prompt:
                    name = "createActivity"
                    arguments = {"name": "Python 撤权活动" if "撤权" in prompt else "Python 确认活动"}
                    if "缺日期" not in prompt:
                        arguments["startDate"] = "2026-12-10"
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
            with suppress(OSError):
                self.send_response(200 if allowed else 401)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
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
