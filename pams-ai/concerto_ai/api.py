import os
import secrets
from typing import Annotated

import uvicorn
from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel

from .knowledge import router
from .scheduling import router as scheduling_router


class Health(BaseModel):
    status: str = "ok"
    schema_version: int = 1


def create_app() -> FastAPI:
    key = os.environ["PAMS_AI_API_TOKEN"]
    if len(key) < 32 or not key.isascii():
        raise ValueError("Configure an independent API service token")
    app = FastAPI(title="Concerto AI internal API", version="1.0.0", docs_url=None, redoc_url=None, openapi_url=None)

    def authenticate(authorization: Annotated[str | None, Header()] = None) -> None:
        expected = ("Bearer " + key).encode()
        if authorization is None or not secrets.compare_digest(expected, authorization.encode()):
            raise HTTPException(401, "Unauthorized")

    @app.get("/internal/health", response_model=Health, dependencies=[Depends(authenticate)])
    def health() -> Health:
        return Health()

    app.include_router(router(authenticate))
    app.include_router(scheduling_router(authenticate))

    return app


if __name__ == "__main__":
    uvicorn.run(
        "concerto_ai.api:create_app",
        factory=True,
        host="0.0.0.0",
        port=int(os.environ.get("PAMS_AI_API_PORT", "8443")),
        workers=int(os.environ.get("PAMS_AI_API_WORKERS", "1")),
        ssl_certfile=os.environ["PAMS_AI_API_TLS_CERT"],
        ssl_keyfile=os.environ["PAMS_AI_API_TLS_KEY"],
        access_log=False,
    )
