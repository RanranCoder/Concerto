import json
import os
import tempfile
import threading
import unittest
from collections import Counter
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from measure import PATHS, measure


class MeasureTest(unittest.TestCase):
    def test_measures_the_three_authenticated_routes_after_warmup(self):
        calls = Counter()
        fixture = {"customActivityName": "Synthetic preview"}

        class Handler(BaseHTTPRequestHandler):
            def respond(self, payload):
                self.send_response(200)
                self.end_headers()
                self.wfile.write(json.dumps({"code": 200, "data": payload}).encode())

            def do_GET(self):
                if self.path != PATHS["activities"] or self.headers["Authorization"] != "Bearer fixture-token":
                    return self.send_error(403)
                calls["activities"] += 1
                self.respond({"records": []})

            def do_POST(self):
                payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                if self.path == PATHS["login"] and payload == {"username": "fixture", "password": "only-test"}:
                    calls["login"] += 1
                    return self.respond({"token": "fixture-token"})
                if (self.path == PATHS["schedule_preview"] and payload == fixture and
                        self.headers["Authorization"] == "Bearer fixture-token"):
                    calls["schedule_preview"] += 1
                    return self.respond({"fingerprint": "fixture-fingerprint"})
                self.send_error(403)

            def log_message(self, *_):
                pass

        with HTTPServer(("127.0.0.1", 0), Handler) as server, tempfile.TemporaryDirectory() as tmp:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                data = Path(tmp, "preview.json")
                data.write_text(json.dumps(fixture), encoding="utf-8")
                args = SimpleNamespace(site=f"http://127.0.0.1:{server.server_port}",
                                       release="fixture", fixture=data, samples=20)
                with patch.dict(os.environ, {"CONCERTO_BENCH_USER": "fixture",
                                             "CONCERTO_BENCH_PASSWORD": "only-test"}):
                    report = measure(args)
                self.assertEqual(calls, {operation: 23 for operation in PATHS})
                self.assertEqual(report["samples"], 20)
                self.assertEqual(set(report["p95_ms"]), set(PATHS))
                self.assertTrue(all(latency > 0 for latency in report["p95_ms"].values()))
                self.assertEqual(len(report["fixture_sha256"]), 64)
            finally:
                server.shutdown()
                thread.join()
