"""Run the real TLS computation API with pauses at scheduled computation calls for acceptance."""
import asyncio
import os
from pathlib import Path

import uvicorn

from concerto_ai.api import create_app

app = create_app()
gates = {
    "/internal/knowledge/v1/citations": Path(os.environ["PAMS_TEST_KB_CITATION_GATE"]),
    "/internal/scheduling/v1/activity": Path(os.environ["PAMS_TEST_SCHEDULING_GATE"]),
}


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
    if request.url.path.startswith("/internal/scheduling/v1/") and response.status_code == 200:
        operation = request.url.path.rsplit("/", 1)[1]
        Path(os.environ["PAMS_TEST_SCHEDULING_GATE"]).with_suffix("." + operation).touch()
    return response


if __name__ == "__main__":
    uvicorn.run(
        app, host="127.0.0.1", port=int(os.environ["PAMS_AI_API_PORT"]),
        ssl_certfile=os.environ["PAMS_AI_API_TLS_CERT"], ssl_keyfile=os.environ["PAMS_AI_API_TLS_KEY"],
        access_log=False,
    )
