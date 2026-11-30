FROM python:3.14-slim AS build
WORKDIR /app/pams-ai
RUN pip install --no-cache-dir uv==0.13.10
ENV UV_NO_MANAGED_PYTHON=1 UV_LINK_MODE=copy
COPY pams-ai/pyproject.toml pams-ai/uv.lock ./
RUN uv sync --locked --no-default-groups --group codegen
COPY contracts/proto /app/contracts/proto
COPY pams-ai/generate_proto.py ./
RUN uv run --no-sync python generate_proto.py && uv sync --locked --no-default-groups

FROM python:3.14-slim
WORKDIR /app/pams-ai
ENV PATH="/app/pams-ai/.venv/bin:${PATH}"
COPY --from=build /app/pams-ai/.venv ./.venv
COPY --from=build /app/pams-ai/concerto ./concerto
COPY pams-ai/concerto_ai ./concerto_ai
USER 10001:10001
CMD ["python", "-m", "concerto_ai.api"]
