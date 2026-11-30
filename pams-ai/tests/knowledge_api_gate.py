"""Run the real TLS computation API with pauses at scheduled computation calls for acceptance."""
import asyncio
import os
import time
from pathlib import Path

import grpc

from concerto_ai.api import create_app, run_api

app = create_app()
gates = {
    "/internal/knowledge/v1/citations": Path(os.environ["PAMS_TEST_KB_CITATION_GATE"]),
    "/internal/scheduling/v1/activity": Path(os.environ["PAMS_TEST_SCHEDULING_GATE"]),
}
operations = {
    "ComputeAvailability": "availability", "PlanActivity": "activity",
    "ExtractTerms": "terms", "RankCandidates": "rank", "SelectCitations": "citations", "ChunkSections": "chunks",
}
scheduling_gate = gates["/internal/scheduling/v1/activity"]
citation_gate = gates["/internal/knowledge/v1/citations"]


class ComputeGate(grpc.ServerInterceptor):
    def intercept_service(self, continuation, details):
        handler = continuation(details)
        operation = operations.get(details.method.rsplit("/", 1)[-1])
        if handler is None or operation is None:
            return handler

        def compute(request, context):
            gate = scheduling_gate if operation in ("availability", "activity") else citation_gate
            if operation == "activity" and gate.with_suffix(".retry").exists():
                gate.with_suffix(".retry").unlink()
                context.abort(grpc.StatusCode.UNAVAILABLE, "Fixture transient failure")
            if operation == "activity" and gate.with_suffix(".timeout").exists():
                while context.is_active():
                    time.sleep(0.025)
                return None
            if operation in ("activity", "citations") and gate.exists():
                gate.with_suffix(".entered").touch()
                for _ in range(60):
                    if not gate.exists():
                        break
                    time.sleep(0.025)
            result = handler.unary_unary(request, context)
            gate.with_suffix("." + operation).touch()
            return result

        return grpc.unary_unary_rpc_method_handler(
            compute, request_deserializer=handler.request_deserializer,
            response_serializer=handler.response_serializer,
        )


@app.middleware("http")
async def pause_calls(request, call_next):
    gate = gates.get(request.url.path)
    if gate is not None and gate.exists():
        gate.with_suffix(".entered").touch()
        for _ in range(60):
            if not gate.exists():
                break
            await asyncio.sleep(0.025)
    response = await call_next(request)
    if request.url.path.startswith(("/internal/scheduling/v1/", "/internal/knowledge/v1/")) and response.status_code == 200:
        operation = request.url.path.rsplit("/", 1)[1]
        marker = scheduling_gate if request.url.path.startswith("/internal/scheduling/v1/") else citation_gate
        marker.with_suffix("." + operation).touch()
    return response


if __name__ == "__main__":
    run_api(app, factory=False, host="127.0.0.1", interceptors=(ComputeGate(),))
