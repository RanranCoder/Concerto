import os
import secrets
from contextlib import ExitStack
from typing import Annotated

import uvicorn
from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel

from .knowledge import router
from .scheduling import router as scheduling_router


class Health(BaseModel):
    status: str = "ok"
    schema_version: int = 1


def api_token() -> str:
    key = os.environ["PAMS_AI_API_TOKEN"]
    if len(key) < 32 or not key.isascii():
        raise ValueError("Configure an independent API service token")
    return key


def create_app() -> FastAPI:
    key = api_token()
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


def run_api(app="concerto_ai.api:create_app", *, factory=True, host="0.0.0.0", interceptors=()):
    cert = os.environ["PAMS_AI_API_TLS_CERT"]
    key = os.environ["PAMS_AI_API_TLS_KEY"]
    with ExitStack() as servers:
        if grpc_port := os.environ.get("PAMS_AI_GRPC_PORT"):
            from .compute_grpc import serve

            servers.enter_context(serve(f"{host}:{int(grpc_port)}", cert, key, api_token(),
                                        int(os.environ.get("PAMS_AI_GRPC_WORKERS", "4")), interceptors=interceptors))
        if os.environ.get("PAMS_AI_COLLAB_GRPC_ENABLED", "false").lower() == "true":
            from .collaboration_grpc import serve as serve_collaboration

            token = os.environ["PAMS_AI_COLLAB_GRPC_TOKEN"]
            if secrets.compare_digest(token, api_token()):
                raise ValueError("Configure a separate collaboration service identity")
            port = int(os.environ.get("PAMS_AI_COLLAB_GRPC_PORT", "8447"))
            servers.enter_context(serve_collaboration(
                f"{host}:{port}", cert, key, token, int(os.environ.get("PAMS_AI_COLLAB_GRPC_WORKERS", "2")),
                os.environ.get("PAMS_AI_COLLAB_MODEL_CA_FILE") or None,
            ))
        uvicorn.run(
            app, factory=factory, host=host, port=int(os.environ.get("PAMS_AI_API_PORT", "8443")),
            workers=int(os.environ.get("PAMS_AI_API_WORKERS", "1")),
            ssl_certfile=cert, ssl_keyfile=key, access_log=False,
        )


if __name__ == "__main__":
    run_api()
