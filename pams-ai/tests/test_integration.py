import asyncio
import base64
import hashlib
import hmac
import json
import os
import secrets
import socket
import ssl
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import nullcontext
from pathlib import Path
from uuid import uuid4

import aio_pika
import grpc
import httpx
import pytest
from grpc_health.v1 import health_pb2, health_pb2_grpc
from jsonschema import Draft202012Validator
from knowledge_acceptance import verify_knowledge, verify_worker_answers
from live_acceptance import live_config, verify_staging
from model_server import (
    SYNTHETIC_CIPHERTEXT,
    SYNTHETIC_MASTER_KEY,
    SYNTHETIC_MODEL_KEY,
    model_server,
)
from ordinary_acceptance import (
    compare_engine,
    verify_preferences,
    verify_stream,
    verify_worker,
)
from scheduling_acceptance import verify_scheduling
from tool_coverage_acceptance import verify_tools
from worker_business_acceptance import verify_draft, verify_material, verify_revision

from concerto.contracts.agent.v1 import agent_pb2 as agent_rpc
from concerto.contracts.agent.v1.agent_pb2_grpc import AgentWorkerServiceStub
from concerto.contracts.agent.v1.collaboration_pb2 import InferRequest
from concerto.contracts.agent.v1.collaboration_pb2_grpc import (
    CollaborationInferenceServiceStub,
)
from concerto.contracts.indexing.v1 import indexing_pb2 as index_rpc
from concerto.contracts.indexing.v1.indexing_pb2_grpc import IndexWorkerServiceStub
from concerto_ai.collaboration_grpc import SERVICE as COLLABORATION_SERVICE
from concerto_ai.compute_grpc import check_health

AI = Path(__file__).resolve().parents[1]
ROOT = AI.parent
# Fixed synthetic credentials used only in the disposable local acceptance database.
BENCHMARK_PASSWORD = "concerto-acceptance-2026"
BENCHMARK_PASSWORD_HASH = "$2b$12$O2I71imLzqS6xXB4fOAi5uWsBZ1E9zsXQtbfXEKP3lubpT1WzYMC."
SCHEMA = json.loads((AI / "contracts/agent-dispatch-v1.schema.json").read_bytes())
MODEL_SCHEMA = json.loads((AI / "contracts/agent-dispatch-v2.schema.json").read_bytes())
QUEUE = "concerto.agent.python.v1.work"
MODEL_QUEUE = "concerto.agent.python.v2.work"
pytestmark = pytest.mark.skipif(os.environ.get("PAMS_AI_INTEGRATION") != "1", reason="isolated Docker acceptance")


def run(*args, **kwargs):
    return subprocess.run(args, check=True, encoding="utf-8", errors="replace",
                          capture_output=True, **kwargs).stdout.strip()


def docker(*args, **kwargs):
    return run("docker", *args, **kwargs)


def wait(check, timeout=60):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            if result := check():
                return result
        except (httpx.TransportError, subprocess.CalledProcessError):
            pass
        time.sleep(0.25)
    raise AssertionError("Acceptance condition timed out")


def port():
    with socket.socket() as local:
        local.bind(("127.0.0.1", 0))
        return local.getsockname()[1]


def worker_channel(target, cert, token):
    return grpc.secure_channel(target, grpc.composite_channel_credentials(
        grpc.ssl_channel_credentials(cert.read_bytes()), grpc.access_token_call_credentials(token),
    ))


def rejects_rpc(code, method, request):
    with pytest.raises(grpc.RpcError) as error:
        method(request, timeout=5)
    assert error.value.code() == code


def claim_agent_rpc(stub, delivery):
    job_id = delivery["job_id"]
    claim = agent_rpc.ClaimJobRequest(
        job_id=job_id, event_id=delivery["event_id"], org_id=delivery["org_id"],
        dispatch_version=delivery["dispatch_version"], dispatch_schema_version=delivery["schema_version"],
        trace_id=delivery["trace_id"], kind=agent_rpc.JOB_KIND_MODEL,
    )
    response = stub.ClaimJob(claim, timeout=5)
    assert response.HasField("lease")
    assert not stub.ClaimJob(claim, timeout=5).HasField("lease")
    return response.lease


def verify_agent_rpc_receipts(stub, delivery, activity_id, sql):
    job_id = delivery["job_id"]
    lease = claim_agent_rpc(stub, delivery)
    stub.RenewLease(agent_rpc.RenewLeaseRequest(lease=lease), timeout=5)
    request = agent_rpc.PrepareModelTurnRequest(lease=lease, turn_id=str(uuid4()))
    turn = stub.PrepareModelTurn(request, timeout=5)
    assert any("Python 确认活动" in entry.content and f"ID {activity_id}" in entry.content for entry in turn.history)
    assert turn == stub.PrepareModelTurn(request, timeout=5)
    request.summary = "different input"
    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.PrepareModelTurn, request)
    directory = stub.ListTools(agent_rpc.ListToolsRequest(lease=lease), timeout=5)
    tools = {spec.tool.tool_id: spec.tool for spec in directory.tools}
    assert {"queryActivityOverview", "getActivityDetail"} <= tools.keys() and "createActivity" not in tools
    invocation = agent_rpc.InvokeToolRequest(lease=lease, tool=tools["getActivityDetail"], call_id=str(uuid4()),
                                             arguments_json=json.dumps({"activityId": activity_id}).encode())
    result = stub.InvokeTool(invocation, timeout=5)
    assert result.outcome == agent_rpc.TOOL_OUTCOME_RETURNED and "Python 确认活动" in result.content
    assert result == stub.InvokeTool(invocation, timeout=5)
    invocation.arguments_json = b'{"limit":1}'
    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.InvokeTool, invocation)
    completion = agent_rpc.CompleteJobRequest(lease=lease, operation_id=str(uuid4()),
                                               status=agent_rpc.COMPLETION_STATUS_SUCCESS, reply="回执复验")
    stub.CompleteJob(completion, timeout=5)
    stub.CompleteJob(completion, timeout=5)
    completion.operation_id = str(uuid4())
    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.CompleteJob, completion)
    assert sql(f"SELECT model_calls || ':' || tool_calls FROM pams.agent_python_job WHERE id='{job_id}'") == "1:1"
    assert sql(f"SELECT count(*) FROM pams.agent_worker_rpc_receipt WHERE job_id='{job_id}'") == "3"


def verify_agent_rpc_preview(stub, delivery, sql):
    lease = claim_agent_rpc(stub, delivery)
    directory = stub.ListTools(agent_rpc.ListToolsRequest(lease=lease), timeout=5)
    tools = {spec.tool.tool_id: spec.tool for spec in directory.tools}
    request = agent_rpc.InvokeToolRequest(
        lease=lease, tool=tools["createActivity"], call_id=str(uuid4()),
        arguments_json=json.dumps({"name": "Python 回执活动", "startDate": "2026-12-10"}).encode(),
    )
    result = stub.InvokeTool(request, timeout=5)
    assert result.outcome == agent_rpc.TOOL_OUTCOME_WAITING_FOR_CONFIRMATION and result.HasField("action_id")
    assert result == stub.InvokeTool(request, timeout=5)
    assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 回执活动'") == "0"
    assert sql(f"SELECT tool_calls FROM pams.agent_python_job WHERE id='{delivery['job_id']}'") == "1"


def jwt(secret, uid):
    def encode(value):
        return base64.urlsafe_b64encode(value).rstrip(b"=")

    issued = int(time.time())
    body = b".".join((
        encode(b'{"alg":"HS256"}'),
        encode(json.dumps({"sub": "ai_acceptance", "uid": uid, "iat": issued, "exp": issued + 1800}).encode()),
    ))
    return b".".join((body, encode(hmac.digest(secret.encode(), body, hashlib.sha256)))).decode()


def test_java_rabbit_python_sse_contract(tmp_path):
    run_contract(tmp_path, ordinary_only=False)


def test_ordinary_chat_contract(tmp_path):
    run_contract(tmp_path, ordinary_only=True)


def test_collaboration_contract(tmp_path):
    run_contract(tmp_path, ordinary_only=True, collaboration_only=True)


def test_worker_tool_coverage(tmp_path):
    run_contract(tmp_path, ordinary_only=True, tools_only=True)


def test_staging_rehearsal(tmp_path):
    run_contract(tmp_path, ordinary_only=True, staging=True)


@pytest.mark.skipif(os.environ.get("PAMS_AI_LIVE") != "1", reason="requires explicit paid model opt-in")
def test_live_provider(tmp_path):
    config = live_config(Path(os.environ.get("PAMS_AI_LIVE_ENV", ROOT / ".env")))
    run_contract(tmp_path, ordinary_only=True, staging=True, live=config)


def run_contract(tmp_path, *, ordinary_only, collaboration_only=False, tools_only=False, staging=False, live=None):
    transport = os.environ.get("PAMS_AI_TEST_COMPUTE_TRANSPORT", "grpc")
    assert transport in ("https", "grpc")
    use_grpc = transport == "grpc"
    worker_transport = os.environ.get("PAMS_AI_TEST_WORKER_TRANSPORT", "grpc")
    assert worker_transport in ("https", "grpc")
    worker_grpc = worker_transport == "grpc"
    if staging and not (worker_grpc and use_grpc):
        pytest.skip("staging requires gRPC")
    pg = "pams-ai-pg-" + uuid4().hex[:8]
    rabbit = "pams-ai-mq-" + uuid4().hex[:8]
    processes = []
    logs = []
    database = "pams_ai_acceptance"
    service_token = secrets.token_urlsafe(40)
    agent_token = secrets.token_urlsafe(40)
    index_token = secrets.token_urlsafe(40)
    api_token = secrets.token_urlsafe(40)
    collab_token = secrets.token_urlsafe(40)
    jwt_secret = secrets.token_urlsafe(40)
    passwords = {name: secrets.token_hex(16) for name in ("pg", "rabbit", "migrator", "runtime", "trust")}
    cert = tmp_path / "tls.crt"
    key = tmp_path / "tls.key"
    trust = tmp_path / "trust.p12"
    jar = ROOT / "pams-backend/target/pams-backend-1.0.0.jar"
    assert jar.is_file(), "Build the backend before running cross-service acceptance"

    def start(name, args, env, cwd):
        log = tmp_path / (name + ".log")
        with log.open("w", encoding="utf-8") as output:
            proc = subprocess.Popen(args, cwd=cwd, env={**os.environ, **env}, stdout=output, stderr=subprocess.STDOUT)
        processes.append(proc)
        logs.append(log)
        return proc

    def sql(query):
        return docker("exec", pg, "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                      "-U", "postgres", "-d", database, "-c", query)

    def inventory():
        query = (ROOT / "scripts/release/agent_inventory.sql").read_text(encoding="utf-8")
        return json.loads(sql(query))["inventory"]

    def host_port(name, container_port):
        return int(docker("port", name, str(container_port)).splitlines()[0].rsplit(":", 1)[1])

    def dbjob(request_id):
        row = sql(f"""SELECT row_to_json(x) FROM (
                       SELECT id, status, attempt, lease_until, dispatch_version, stream_id, conversation_id, prompt,
                              engine, input_version, model_calls, tool_calls, context_history, action_id
                       FROM pams.agent_python_job WHERE request_id = '{request_id}'
                       ) x""")
        return json.loads(row) if row else {}

    def stop(proc):
        if proc.poll() is None:
            proc.kill()
            proc.wait(timeout=10)

    try:
        run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
            "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1",
            "-out", str(cert), "-keyout", str(key))
        run("keytool", "-importcert", "-noprompt", "-storetype", "JKS" if ordinary_only else "PKCS12", "-keystore", str(trust),
            "-storepass", passwords["trust"], "-alias", "test-only", "-file", str(cert))
        key.chmod(0o644)
        tmp_path.chmod(0o755)
        rabbit_conf = tmp_path / "rabbitmq.conf"
        rabbit_conf.write_text("""
listeners.tcp = none
listeners.ssl.default = 5671
ssl_options.cacertfile = /probe/tls.crt
ssl_options.certfile = /probe/tls.crt
ssl_options.keyfile = /probe/tls.key
ssl_options.verify = verify_none
ssl_options.fail_if_no_peer_cert = false
""", encoding="utf-8")
        docker("run", "--detach", "--name", pg, "-p", "127.0.0.1::5432",
               "-e", "POSTGRES_DB=" + database, "-e", "POSTGRES_PASSWORD=" + passwords["pg"],
               "-e", "POSTGRES_INITDB_ARGS=--encoding=UTF8 --locale=C.UTF-8", "postgres:18")
        docker("run", "--detach", "--name", rabbit, "-p", "127.0.0.1::5671",
               "-e", "RABBITMQ_DEFAULT_USER=acceptance", "-e", "RABBITMQ_DEFAULT_PASS=" + passwords["rabbit"],
               "--mount", f"type=bind,src={tmp_path},dst=/probe,readonly",
               "-e", "RABBITMQ_CONFIG_FILE=/probe/rabbitmq.conf", "rabbitmq:4.2")
        # PostgreSQL's initialization server listens on the Unix socket before the final TCP server.
        wait(lambda: docker("exec", pg, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", "-d", database))
        wait(lambda: sql("SELECT 1"))
        docker("exec", "-i", pg, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", database,
               input=(ROOT / "scripts/postgresql/provision.sql").read_text(encoding="utf-8"))
        sql(f"ALTER ROLE pams_migrator PASSWORD '{passwords['migrator']}';"
            f"ALTER ROLE pams_runtime PASSWORD '{passwords['runtime']}'")
        pg_url = f"jdbc:postgresql://127.0.0.1:{host_port(pg, 5432)}/{database}"
        with (tmp_path / "flyway.log").open("w", encoding="utf-8") as output:
            logs.append(tmp_path / "flyway.log")
            subprocess.run(["java", "-jar", str(jar), "migrate-postgresql", "empty-seed"], cwd=tmp_path,
                           env={**os.environ, "PAMS_PG_MIGRATION_URL": pg_url, "PAMS_PG_MIGRATION_USER": "pams_migrator",
                                "PAMS_PG_MIGRATION_PASSWORD": passwords["migrator"]},
                           stdout=output, stderr=subprocess.STDOUT, check=True, timeout=90)
        uid = int(sql("""
            WITH role AS (INSERT INTO pams.sys_role (code, name, org_id) VALUES ('AI_ACCEPTANCE','Acceptance',1) RETURNING id)
            INSERT INTO pams.sys_user (username, password, real_name, role_id, org_id)
            SELECT 'ai_acceptance','unused','Acceptance',id,1 FROM role RETURNING id
            """))
        sql(f"UPDATE pams.organization SET owner_user_id = {uid} WHERE id = 1")
        wait(lambda: docker("exec", rabbit, "rabbitmq-diagnostics", "-q", "check_running"))
        rabbit_port = host_port(rabbit, 5671)
        http_port, tls_port, api_port, grpc_port, worker_port = port(), port(), port(), port(), port()
        grpc_target = f"127.0.0.1:{grpc_port}"
        worker_target = f"127.0.0.1:{worker_port}"
        collab_port = port()
        collab_target = f"127.0.0.1:{collab_port}"
        java_url = f"https://127.0.0.1:{tls_port}/internal/agent-python/"
        rabbit_url = f"amqps://acceptance:{passwords['rabbit']}@127.0.0.1:{rabbit_port}/"
        java_env = {
            "SPRING_PROFILES_ACTIVE": "postgresql", "PAMS_PG_URL": pg_url, "PAMS_PG_USER": "pams_runtime",
            "PAMS_PG_PASSWORD": passwords["runtime"], "PAMS_JWT_SECRET": jwt_secret,
            "PAMS_AGENT_PYTHON_ENABLED": "true", "PAMS_AGENT_PYTHON_ORG_IDS": "1",
            "PAMS_AGENT_PYTHON_MODEL_ORG_IDS": "1", "PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS": "true",
            "PAMS_AGENT_PYTHON_WRITE_ORG_IDS": "1",
            "PAMS_AGENT_PYTHON_KB_ORG_IDS": "1" if worker_grpc else "",
            "PAMS_AGENT_PYTHON_COLLAB_ORG_IDS": "1" if worker_grpc else "",
            "PAMS_AI_COLLAB_GRPC_ENABLED": str(worker_grpc).lower(),
            "PAMS_AI_COLLAB_GRPC_URL": "https://" + collab_target,
            "PAMS_AI_COLLAB_GRPC_CA": str(cert), "PAMS_AI_COLLAB_GRPC_TOKEN": collab_token,
            "PAMS_AGENT_CONTROLLED_PLANNING_ENABLED": str(worker_grpc).lower(),
            "PAMS_AGENT_CONTROLLED_PLANNING_ORG_IDS": "1" if worker_grpc else "",
            "PAMS_AI_KB_ANSWER_WORKER_ENABLED": str(worker_grpc).lower(),
            "PAMS_AI_ENCRYPTION_KEY": SYNTHETIC_MASTER_KEY, "PAMS_AI_INTERNAL_HOSTS": "127.0.0.1",
            "PAMS_SCHEDULING_PYTHON_ENABLED": "true", "PAMS_SCHEDULING_PYTHON_ORGS": "1",
            "PAMS_SCHEDULING_PYTHON_URL": f"https://127.0.0.1:{api_port}/internal/scheduling/v1/",
            "PAMS_SCHEDULING_PYTHON_CA": str(cert),
            "PAMS_AGENT_KB_PYTHON_ENABLED": "true", "PAMS_AGENT_KB_PYTHON_ORGS": "1",
            "PAMS_AGENT_KB_PYTHON_URL": f"https://127.0.0.1:{api_port}/internal/knowledge/v1/",
            "PAMS_AI_API_TOKEN": api_token, "PAMS_AGENT_KB_PYTHON_CA": str(cert),
            "PAMS_AI_COMPUTE_GRPC_ENABLED": str(use_grpc).lower(),
            "PAMS_AI_COMPUTE_GRPC_URL": "https://" + grpc_target, "PAMS_AI_COMPUTE_GRPC_CA": str(cert),
            "PAMS_AGENT_PYTHON_TOKEN": service_token, "PAMS_AGENT_PYTHON_TLS_PORT": str(tls_port),
            "PAMS_AGENT_PYTHON_TLS_CERT": str(cert), "PAMS_AGENT_PYTHON_TLS_KEY": str(key),
            "PAMS_AI_WORKER_GRPC_ENABLED": str(worker_grpc).lower(),
            "PAMS_AI_WORKER_GRPC_PORT": str(worker_port),
            "PAMS_AI_AGENT_GRPC_TOKEN": agent_token, "PAMS_AI_INDEX_GRPC_TOKEN": index_token,
            "PAMS_RABBIT_HOST": "127.0.0.1", "PAMS_RABBIT_PORT": str(rabbit_port),
            "PAMS_RABBIT_USER": "acceptance", "PAMS_RABBIT_PASSWORD": passwords["rabbit"], "PAMS_RABBIT_TLS": "true",
            "PAMS_RABBIT_TRUST_STORE": trust.as_uri(), "PAMS_RABBIT_TRUST_STORE_PASSWORD": passwords["trust"],
        }
        if staging:
            for capability in ("KB", "WRITE", "COLLAB"):
                java_env[f"PAMS_AGENT_PYTHON_{capability}_ORG_IDS"] = ""
            java_env["PAMS_AI_ENCRYPTION_KEY"] = base64.b64encode(secrets.token_bytes(32)).decode()
            java_env["SERVER_ADDRESS"] = "127.0.0.1"
        if live:
            java_env["PAMS_AI_INTERNAL_HOSTS"] = ""
        preflight = ["java", "-jar", str(jar), "check-postgresql"]
        schema_version = int(sql("""
            SELECT version FROM pams_flyway.flyway_schema_history
            WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1
            """))
        current = str(schema_version)
        previous = str(schema_version - 1)
        preflight_env = {**os.environ, **java_env}
        with pytest.raises(subprocess.CalledProcessError) as incompatible:
            run(*preflight, previous, previous, env=preflight_env, cwd=tmp_path, timeout=20)
        assert f"outside {previous}" in incompatible.value.stderr
        assert f"passed at V{current}" in run(*preflight, current, current, env=preflight_env, cwd=tmp_path, timeout=20)

        def start_java(name, **overrides):
            jvm = ["java"]
            if ordinary_only and not live:
                jvm.append(f"-Djavax.net.ssl.trustStore={trust}")
            lease = 60 if staging else 6
            return start(name, [*jvm, "-jar", str(jar), f"--server.port={http_port}", "--pams.agent.provider=stub",
                                f"--pams.agent.python.lease-seconds={lease}"], {**java_env, **overrides}, tmp_path)

        java = start_java("java", **({"PAMS_AGENT_PYTHON_SYNC_WAIT_MS": "5000"} if ordinary_only else {}))
        gate = tmp_path / "citation.gate"
        scheduling_gate = tmp_path / "scheduling.gate"

        def api(use_gates=False):
            args = ([str(AI / "tests/knowledge_api_gate.py")] if use_gates
                    else ["-m", "concerto_ai.api"])
            return start("python-api-" + uuid4().hex[:6], [sys.executable, *args], {
                "PAMS_AI_API_TOKEN": api_token, "PAMS_AI_API_TLS_CERT": str(cert), "PAMS_AI_API_TLS_KEY": str(key),
                "PAMS_AI_API_PORT": str(api_port), "PAMS_TEST_KB_CITATION_GATE": str(gate),
                "PAMS_AI_GRPC_PORT": str(grpc_port),
                "PAMS_AI_COLLAB_GRPC_ENABLED": str(worker_grpc).lower(),
                "PAMS_AI_COLLAB_GRPC_PORT": str(collab_port), "PAMS_AI_COLLAB_GRPC_TOKEN": collab_token,
                "PAMS_AI_COLLAB_MODEL_CA_FILE": "" if live else str(cert),
                "PAMS_TEST_SCHEDULING_GATE": str(scheduling_gate), "PYTHONPATH": str(AI),
            }, AI)

        api_proc = api()

        worker_env = {
            "PAMS_AGENT_PYTHON_TOKEN": service_token, "PAMS_AI_CA_FILE": str(cert),
            "PAMS_AI_JAVA_URL": java_url, "PAMS_AI_AMQP_URL": rabbit_url,
            "PAMS_AI_JAVA_TRANSPORT": worker_transport, "PAMS_AI_JAVA_GRPC_URL": "https://" + worker_target,
        }

        def index_worker():
            env = {
                **worker_env, "PAMS_AI_INDEX_GRPC_TOKEN": index_token,
                "PAMS_AI_CONSUMER_HEARTBEAT": str(tmp_path / "knowledge-worker-heartbeat"),
            }
            proc = start("knowledge-worker", [sys.executable, "-m", "concerto_ai.knowledge_worker"], env, AI)
            wait(lambda: run(sys.executable, "-m", "concerto_ai.release_health", "index",
                             cwd=AI, env={**os.environ, **env}, timeout=5) == "")
            return proc

        def worker(name, delay, model=False, knowledge=False):
            env = {
                **worker_env, "PAMS_AI_AGENT_GRPC_TOKEN": agent_token,
                "PAMS_AI_STUB_DELAY_SECONDS": str(delay),
                "PAMS_AI_MODEL_WORKER_ENABLED": str(model).lower(), "PAMS_AI_MODEL_CA_FILE": "" if live else str(cert),
                "PAMS_AI_KB_ANSWER_WORKER_ENABLED": str(knowledge).lower(),
                "PAMS_AI_CONSUMER_HEARTBEAT": str(tmp_path / (name + "-heartbeat")),
            }
            proc = start(name, [sys.executable, "-m", "concerto_ai.worker"], env, AI)
            if name == "worker-before-crash":
                wait(lambda: run(sys.executable, "-m", "concerto_ai.release_health", "agent",
                                 cwd=AI, env={**os.environ, **env}, timeout=5) == "")
            return proc

        tls = ssl.create_default_context(cafile=str(cert))
        with (
            httpx.Client(base_url=f"http://127.0.0.1:{http_port}/api/", trust_env=False, timeout=12,
                         headers={"Authorization": "Bearer " + jwt(jwt_secret, uid)}) as public,
            httpx.Client(base_url=java_url, verify=tls, trust_env=False,
                         headers={"Authorization": "Bearer " + service_token}) as internal,
        ):
            wait(lambda: public.get("ready").status_code == 200)
            wait(lambda: {QUEUE, MODEL_QUEUE, "concerto.knowledge.python.v1.work"}.issubset(
                docker("exec", rabbit, "rabbitmqctl", "-q", "list_queues", "name").splitlines()))
            wait(lambda: sql("SELECT count(*) FROM pams.authorization_bootstrap WHERE org_id = 1") == "1")
            sql(f"""
                INSERT INTO pams.role_grant (org_id, role_id, permission_id, scope_type)
                SELECT 1, u.role_id, p.id, 'ORG' FROM pams.sys_user u CROSS JOIN pams.permission p
                WHERE u.id = {uid} AND p.code IN ('activity:view', 'activity:create', 'kb:read', 'kb:index:manage',
                    'kb:document:manage', 'course:manage', 'schedule:generate', 'schedule:publish',
                    'plan:view', 'plan:edit', 'material:view', 'file:view')
                """)
            if staging:
                sql(f"""
                    INSERT INTO pams.role_grant (org_id, role_id, permission_id, scope_type)
                    SELECT 1, u.role_id, p.id, 'ORG' FROM pams.sys_user u CROSS JOIN pams.permission p
                    WHERE u.id = {uid} AND p.code = 'org:manage'
                    """)
            if collaboration_only:
                sql(f"""
                    INSERT INTO pams.role_grant (org_id, role_id, permission_id, scope_type)
                    SELECT 1, u.role_id, p.id, 'ORG' FROM pams.sys_user u CROSS JOIN pams.permission p
                    WHERE u.id = {uid} AND p.code = 'task:view'
                    """)
            assert internal.get("health").json() == {"schema_version": 1}
            assert internal.get("knowledge/v1/health").json() == {"schema_version": 1}
            if worker_grpc:
                agent_health = health_pb2.HealthCheckRequest(service=agent_rpc.DESCRIPTOR.services_by_name[
                    "AgentWorkerService"].full_name)
                index_health = health_pb2.HealthCheckRequest(service=index_rpc.DESCRIPTOR.services_by_name[
                    "IndexWorkerService"].full_name)
                for rejected_token in (service_token, api_token, index_token):
                    with worker_channel(worker_target, cert, rejected_token) as channel:
                        rejects_rpc(grpc.StatusCode.UNAUTHENTICATED, AgentWorkerServiceStub(channel).ClaimJob,
                                    agent_rpc.ClaimJobRequest())
                with worker_channel(worker_target, cert, agent_token) as channel:
                    probe = health_pb2_grpc.HealthStub(channel).Check
                    assert probe(agent_health, timeout=2).status == health_pb2.HealthCheckResponse.SERVING
                    rejects_rpc(grpc.StatusCode.PERMISSION_DENIED, probe, index_health)
                    rejects_rpc(grpc.StatusCode.UNAUTHENTICATED, IndexWorkerServiceStub(channel).ClaimJob,
                                index_rpc.ClaimJobRequest())
                    rejects_rpc(grpc.StatusCode.INVALID_ARGUMENT, AgentWorkerServiceStub(channel).ClaimJob,
                                agent_rpc.ClaimJobRequest())
            assert internal.get("health", headers={"Authorization": "Bearer " + api_token}).status_code == 401
            assert internal.get(f"http://127.0.0.1:{http_port}/internal/agent-python/health").status_code == 404
            health = f"https://127.0.0.1:{api_port}/internal/health"
            wait(lambda: httpx.get(health, verify=tls, trust_env=False).status_code == 401)
            assert httpx.get(health, verify=tls, trust_env=False,
                             headers={"Authorization": "Bearer " + api_token}).json()["schema_version"] == 1
            if use_grpc:
                assert check_health(grpc_target, cert, api_token)
                with pytest.raises(grpc.RpcError) as rejected:
                    check_health(grpc_target, cert, service_token)
                assert rejected.value.code() == grpc.StatusCode.UNAUTHENTICATED

            def submit(message="请测试 13812345678", conversation=None, mode="readonly", refs=None, *, collab=False):
                response = public.post("agent/chat", json={
                    "requestId": uuid4().hex, "background": True, "message": message, "conversationId": conversation,
                    "mode": mode, "collab": collab, "refs": refs or [],
                })
                response.raise_for_status()
                return response.json()["data"]

            def verify_collaboration(provider, model_requests):
                assert check_health(collab_target, cert, collab_token, COLLABORATION_SERVICE)
                for token, code in ((api_token, grpc.StatusCode.UNAUTHENTICATED),
                                    (collab_token, grpc.StatusCode.INVALID_ARGUMENT)):
                    with worker_channel(collab_target, cert, token) as channel:
                        rejects_rpc(code, CollaborationInferenceServiceStub(channel).Infer, InferRequest())
                for protocol, endpoint in (("openai_responses", "/v1/responses"),
                                           ("openai_chat_completions", "/v1/chat/completions")):
                    sql(f"UPDATE pams.agent_provider_config SET protocol='{protocol}', version=version+1 WHERE id={provider}")
                    preview = public.post("agent/team/plan/controlled", json={
                        "goal": "查询活动，协作规划夹具", "toolMode": "readonly",
                    }).raise_for_status().json()["data"]
                    assert preview["status"] == "MODEL_PLAN_VALIDATED" and preview["previewOnly"]
                    assert model_requests[-1][0] == endpoint and model_requests[-1][2]
                    count = len(model_requests)
                    name = "协作确认活动" if protocol == "openai_responses" else "协作确认活动 Chat"
                    collaboration = submit("查询活动并策划方案，协作夹具 " + name, mode="standard", collab=True)
                    stream = collaboration["streamId"]
                    request_id = collaboration["requestId"]
                    assert not dbjob(request_id)
                    action = wait(lambda stream=stream: sql(f"""
                        SELECT action_task_id FROM pams.agent_work_item w JOIN pams.agent_run r ON r.id=w.run_id
                        WHERE r.stream_id='{stream}' AND w.status='WAITING_CONFIRM'
                        """), timeout=25)
                    frames = public.get(f"agent/streams/{stream}/events").text
                    events = [line.removeprefix("event:") for line in frames.splitlines() if line.startswith("event:")]
                    assert {"COLLAB_DECISION", "TOOL_END", "PLAN_READY", "MESSAGE_DONE", "stream_closed"} <= set(events), events
                    assert '"executionState":"WAITING_CONFIRM"' in frames and '"provider":"python"' in frames
                    captures = model_requests[count:]
                    assert all(path == endpoint and allowed for path, _, allowed in captures)
                    history = [item for _, body, _ in captures
                               for item in body["input" if protocol == "openai_responses" else "messages"]]
                    assert any(item.get("type") == "function_call_output" or item.get("role") == "tool"
                               for item in history)
                    assert sql(f"SELECT count(*) FROM pams.activity WHERE name='{name}'") == "0"
                    plan = public.get(f"agent/tasks/{action}").raise_for_status().json()["data"]["plan"]
                    assert sql(f"""SELECT blackboard_json->>'pythonScheduled' FROM pams.agent_run
                                   WHERE stream_id='{stream}' AND dispatch_token IS NULL""") == "true"
                    if collaboration_only and protocol == "openai_responses":
                        stop(api_proc)
                        api()
                        wait(lambda: httpx.get(health, verify=tls, trust_env=False).status_code == 401)
                        assert check_health(collab_target, cert, collab_token, COLLABORATION_SERVICE)
                    for _ in range(2):
                        confirmation = public.post(f"agent/tasks/{action}/confirm", json={
                            "mode": "standard", "confirmToken": plan["confirmToken"],
                        }).raise_for_status().json()["data"]
                        assert confirmation["status"] == "SUCCESS"
                    wait(lambda stream=stream: sql(f"SELECT status FROM pams.agent_run WHERE stream_id='{stream}'")
                         == "SUCCESS")
                    assert sql(f"SELECT count(*) FROM pams.activity WHERE name='{name}'") == "1"
                    wait(lambda stream=stream: sql(f"""
                        SELECT blackboard_json->'findings'->0->>'agent' FROM pams.agent_run
                        WHERE stream_id='{stream}' AND dispatch_token IS NULL
                        """) == "reviewer")
                    assert sql(f"""
                        SELECT ref.value->>'actionId' FROM pams.agent_step s
                        JOIN pams.agent_run r ON r.id=s.run_id,
                        LATERAL jsonb_each(s.input_json->'inputRefs') ref
                        WHERE r.stream_id='{stream}' AND s.agent_name='reviewer' AND ref.value->>'actionId'<>'0'
                        """) == action
                    assert sql(f"""
                        SELECT string_agg(w.agent_name || ':' || w.attempt, ',' ORDER BY w.node_key)
                        FROM pams.agent_work_item w JOIN pams.agent_run r ON r.id=w.run_id
                        WHERE r.stream_id='{stream}' AND w.status='SUCCESS'
                        """) == "retrieval:1,planning:1,reviewer:1"

                if collaboration_only:
                    failed = submit("查询活动资料和本人待办并写推文，并行协作夹具", mode="standard", collab=True)
                    stream = failed["streamId"]
                    public.get(f"agent/streams/{stream}/events").raise_for_status()
                    assert sql(f"""
                        SELECT string_agg(w.agent_name || ':' || w.status || ':' || w.attempt, ',' ORDER BY w.node_key)
                        FROM pams.agent_work_item w JOIN pams.agent_run r ON r.id=w.run_id
                        WHERE r.stream_id='{stream}' AND r.dispatch_token IS NULL
                        """) == "retrieval:SUCCESS:1,retrieval:SUCCESS:1,writing:FAILED:1,reviewer:QUEUED:0"

            if staging:
                worker("staging", 0, model=True, knowledge=True)
                wait(lambda: "consuming" in (tmp_path / "staging.log").read_text(encoding="utf-8").lower())
                with nullcontext() if live else model_server(cert, key) as fixture:
                    config = live or dict(displayName="Rehearsal", modelId="fixture", apiKey=SYNTHETIC_MODEL_KEY,
                                          protocol="openai_chat_completions", baseUrl=fixture[0])
                    def advance(capability):
                        nonlocal java
                        assert not any(row["category"] == "receipt_mismatch" for row in inventory())
                        stop(java)
                        java_env[f"PAMS_AGENT_PYTHON_{capability}_ORG_IDS"] = "1"
                        java = start_java("java-" + capability.lower(), PAMS_AGENT_PYTHON_SYNC_WAIT_MS="5000")
                        wait(lambda: public.get("ready").status_code == 200)

                    report = verify_staging(public, sql, submit, wait, dbjob, config, advance)
                    assert not any(row["category"] == "receipt_mismatch" for row in inventory())
                    if any(config["apiKey"].encode() in path.read_bytes() for path in logs):
                        raise AssertionError("provider secret found in child logs")
                    report["source"] = "live" if live else "rehearsal"
                    report["backendSha256"] = hashlib.sha256(jar.read_bytes()).hexdigest()
                    (tmp_path / "staging.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
                return

            if ordinary_only:
                with model_server(cert, key) as (model_url, model_requests, unblock):
                    provider = int(sql(f"""
                        INSERT INTO pams.agent_provider_config
                            (org_id, display_name, protocol, base_url, model_id, api_key_ciphertext)
                        VALUES (1, 'Synthetic', 'openai_responses', '{model_url}', 'fixture', '{SYNTHETIC_CIPHERTEXT}')
                        RETURNING id
                        """))
                    sql(f"INSERT INTO pams.agent_provider_default (org_id, config_id) VALUES (1, {provider})")
                    if collaboration_only:
                        verify_collaboration(provider, model_requests)
                        assert "org=1 engine=python_collab" in (tmp_path / "java.log").read_text(encoding="utf-8")
                        return
                    worker("ordinary", 0, model=True)
                    wait(lambda: "consuming" in (tmp_path / "ordinary.log").read_text(encoding="utf-8").lower())
                    if tools_only:
                        verify_tools(public, sql, uid, submit, wait, dbjob, model_requests)
                        return
                    if worker_grpc:
                        verify_preferences(public, submit, wait, dbjob, model_requests)
                        for cancel in (False, True):
                            verify_stream(public, submit, wait, dbjob, unblock, cancel=cancel)
                    material = verify_worker(public, sql, uid, tmp_path, submit, wait, dbjob, model_requests, unblock)
                    baseline = (public, submit, wait, dbjob, model_requests, unblock, material, worker_grpc)
                    compare_engine("python", *baseline)
                    snapshot = inventory()
                    assert any(row["category"] == "attachments" for row in snapshot)
                    assert not any(row["category"] == "receipt_mismatch" for row in snapshot), snapshot
                    stop(java)
                    java = start_java("standalone-baseline", PAMS_AGENT_PYTHON_ORG_IDS="",
                                      PAMS_AGENT_PYTHON_MODEL_ORG_IDS="", PAMS_AGENT_PYTHON_WRITE_ORG_IDS="",
                                      PAMS_AGENT_PYTHON_KB_ORG_IDS="", PAMS_AGENT_PYTHON_COLLAB_ORG_IDS="")
                    wait(lambda: public.get("ready").status_code == 200)
                    compare_engine("python_local", *baseline)
                    assert "engine=python_local" in (tmp_path / "standalone-baseline.log").read_text(encoding="utf-8")
                    assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 确认活动'") == "1"
                return

            def restart_api():
                api(use_gates=True)
                wait(lambda: httpx.get(health, verify=tls, trust_env=False).status_code == 401)
                if use_grpc:
                    assert check_health(grpc_target, cert, api_token)

            def stop_api():
                stop(api_proc)
                assert public.get("ready").status_code == 200
                if use_grpc:
                    with pytest.raises(grpc.RpcError) as unavailable:
                        check_health(grpc_target, cert, api_token)
                    assert unavailable.value.code() in (grpc.StatusCode.UNAVAILABLE, grpc.StatusCode.DEADLINE_EXCEEDED)

            def report_index_failure(job_id, lease_token):
                with worker_channel(worker_target, cert, index_token) as channel:
                    stub = IndexWorkerServiceStub(channel)
                    proof = index_rpc.IndexLease(job_id=job_id, lease_token=lease_token)
                    report = index_rpc.FailJobRequest(
                        lease=proof, reason=index_rpc.INDEX_FAILURE_REASON_COMPUTATION_FAILED,
                    )
                    stub.FailJob(report, timeout=5)
                    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.FailJob, report)

            verify_knowledge(public, internal, sql, submit, wait, rabbit_url, tls, index_worker,
                             stop_api, restart_api,
                             lambda: wait(lambda: "concerto.knowledge.python.v1.work" in
                                          docker("exec", rabbit, "rabbitmqctl", "-q", "list_queues", "name")), gate,
                             report_failure=report_index_failure if worker_grpc else None)

            def measure_preview(request):
                release = os.environ.get("PAMS_AI_BENCHMARK_RELEASE")
                if not release:
                    return
                sql(f"UPDATE pams.sys_user SET password = '{BENCHMARK_PASSWORD_HASH}' WHERE id = {uid}")
                fixture = tmp_path / "schedule-preview.json"
                fixture.write_text(json.dumps(request), encoding="utf-8")
                report = run(
                    sys.executable, str(ROOT / "scripts/release/measure.py"),
                    "--site", f"http://127.0.0.1:{http_port}", "--release", release,
                    "--fixture", str(fixture), "--samples", "50",
                    env={**os.environ, "CONCERTO_BENCH_USER": "ai_acceptance",
                         "CONCERTO_BENCH_PASSWORD": BENCHMARK_PASSWORD},
                )
                print(report)

            verify_scheduling(public, sql, uid, wait, scheduling_gate, measure_preview, use_grpc)
            if use_grpc:
                assert "status=DEADLINE_EXCEEDED" in (tmp_path / "java.log").read_text(encoding="utf-8")

            # A future schema is dead-lettered; a duplicate current event remains safe.
            first = submit()
            job = dbjob(first["requestId"])
            assert job["prompt"] == "请测试 138****5678"
            wait(lambda: QUEUE in docker("exec", rabbit, "rabbitmqctl", "-q", "list_queues", "name"), timeout=25)

            async def queued_delivery():
                connection = await aio_pika.connect(rabbit_url, ssl_context=tls)
                async with connection:
                    channel = await connection.channel()
                    queue = await channel.get_queue(QUEUE, ensure=False)
                    for _ in range(60):
                        if item := await queue.get(fail=False):
                            break
                        await asyncio.sleep(0.25)
                    else:
                        raise AssertionError("Java did not publish the task")
                    event = json.loads(item.body)
                    Draft202012Validator(SCHEMA).validate(event)
                    assert event["job_id"] == job["id"]
                    await item.reject(requeue=True)
                    for payload in (event, {**event, "schema_version": 999}):
                        await channel.default_exchange.publish(
                            aio_pika.Message(json.dumps(payload).encode(), message_id=event["event_id"]), routing_key=QUEUE)
                    return event

            event = asyncio.run(queued_delivery())
            started = worker("worker-before-crash", 40)
            request = first["requestId"]
            original = wait(lambda: (row := dbjob(request))["lease_until"] and row, timeout=20)
            renewed = wait(lambda: (row := dbjob(request))["lease_until"] != original["lease_until"] and row, timeout=12)
            assert renewed["attempt"] == 1
            old_token = sql(f"SELECT lease_token FROM pams.agent_python_job WHERE id = '{job['id']}'")
            old = {"event_id": event["event_id"], "dispatch_version": 1, "org_id": 1, "attempt": 1, "lease_token": old_token}
            route = f"jobs/{job['id']}/"
            assert internal.post(route + "complete", json={"lease": {**old, "org_id": 99},
                                 "status": "SUCCESS", "reply": "forged"}).status_code == 409
            assert internal.post(route + "credential", json={**old, "lease_token": str(uuid4())}).status_code == 409
            assert internal.post(route + "credential", json=old).status_code == 204
            # A job queued by an older backend could still have a current model binding.
            legacy_provider = int(sql(f"""
                INSERT INTO pams.agent_provider_config
                    (org_id, display_name, protocol, base_url, model_id, api_key_ciphertext, version)
                VALUES (1, 'Legacy fixture', 'openai_responses', 'https://127.0.0.1/v1', 'fixture', '{SYNTHETIC_CIPHERTEXT}', 1)
                RETURNING id
                """))
            sql(f"INSERT INTO pams.agent_provider_default (org_id, config_id) VALUES (1, {legacy_provider});"
                f"UPDATE pams.agent_python_job SET provider_id = {legacy_provider}, provider_version = 1 "
                f"WHERE id = '{job['id']}'")
            assert internal.post(route + "credential", json=old).status_code == 204
            assert internal.post(route + "model-turn", json={"lease": old}).status_code == 409
            if worker_grpc:
                lease = agent_rpc.AgentLease(job_id=job["id"], event_id=event["event_id"],
                                            dispatch_version=1, attempt=1, lease_token=old_token)
                with worker_channel(worker_target, cert, agent_token) as channel:
                    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, AgentWorkerServiceStub(channel).GetModelConnection,
                                agent_rpc.GetModelConnectionRequest(lease=lease))
            sql(f"UPDATE pams.agent_python_job SET provider_id = NULL, provider_version = NULL WHERE id = '{job['id']}';"
                "DELETE FROM pams.agent_provider_default WHERE org_id = 1;"
                f"DELETE FROM pams.agent_provider_config WHERE id = {legacy_provider}")
            stop(started)
            sql(f"UPDATE pams.agent_python_job SET lease_until = clock_timestamp() - interval '1 second'"
                f" WHERE id = '{job['id']}'")
            assert internal.post(route + "complete", json={"lease": old, "status": "SUCCESS", "reply": "late"}).status_code == 409
            wait(lambda: dbjob(request)["dispatch_version"] == 2)
            sql(f"UPDATE pams.agent_python_dispatch SET available_at = clock_timestamp() WHERE job_id = '{job['id']}'"
                " AND dispatch_version = 2")
            recovered = worker("worker-recovered", 0)
            wait(lambda: dbjob(request)["status"] == "SUCCESS")
            assert dbjob(request)["prompt"] is None and dbjob(request)["attempt"] == 2
            assert sql(f"SELECT count(*) FROM pams.agent_message WHERE stream_id='{first['streamId']}' AND role='ASSISTANT'") == "1"
            frames = public.get(f"agent/streams/{first['streamId']}/events", headers={"Last-Event-ID": "0"}).text
            assert "event:MESSAGE_DELTA" in frames and "event:MESSAGE_DONE" in frames and "event:stream_closed" in frames
            assert "13812345678" not in frames and "forged" not in frames and "late" not in frames
            assert public.get(f"agent/requests/{request}").json()["data"]["status"] == "SUCCESS"
            stop(recovered)

            cancelled = submit()
            delayed = worker("worker-cancelled", 40)
            wait(lambda: dbjob(cancelled["requestId"])["status"] == "RUNNING")
            assert public.post(f"agent/chat/{cancelled['streamId']}/abort").json()["data"]["aborted"]
            wait(lambda: dbjob(cancelled["requestId"])["status"] == "CANCELLED")

            revoked = submit()
            wait(lambda: dbjob(revoked["requestId"])["status"] == "RUNNING")
            sql("UPDATE pams.organization SET authz_version = authz_version + 1 WHERE id = 1")
            wait(lambda: dbjob(revoked["requestId"])["status"] == "REVOKED")
            assert public.get(f"agent/requests/{revoked['requestId']}").status_code == 403
            stop(delayed)

            async def dead_lettered():
                connection = await aio_pika.connect(rabbit_url, ssl_context=tls)
                async with connection:
                    channel = await connection.channel()
                    queue = await channel.get_queue("concerto.agent.python.v1.dead", ensure=False)
                    item = await queue.get(fail=False)
                    assert item and json.loads(item.body)["schema_version"] == 999
                    await item.ack()

            asyncio.run(dead_lettered())

            with model_server(cert, key) as (model_url, model_requests, unblock):
                provider = int(sql(f"""
                    INSERT INTO pams.agent_provider_config
                        (org_id, display_name, protocol, base_url, model_id, api_key_ciphertext)
                    VALUES (1, 'Synthetic', 'openai_responses', '{model_url}', 'fixture', '{SYNTHETIC_CIPHERTEXT}')
                    RETURNING id
                    """))
                sql(f"INSERT INTO pams.agent_provider_default (org_id, config_id) VALUES (1, {provider})")
                conversation = job["conversation_id"]
                sql(f"""
                    INSERT INTO pams.agent_message (conversation_id, org_id, role, content, sensitivity)
                    VALUES ({conversation}, 1, 'ASSISTANT', 'RESTRICTED_FIXTURE_MARKER', 'restricted')
                    """)

                async def inspect_model_delivery(job_id, *, requeue=True):
                    connection = await aio_pika.connect(rabbit_url, ssl_context=tls)
                    async with connection:
                        channel = await connection.channel()
                        queue = await channel.get_queue(MODEL_QUEUE, ensure=False)
                        for _ in range(60):
                            if item := await queue.get(fail=False):
                                payload = json.loads(item.body)
                                Draft202012Validator(MODEL_SCHEMA).validate(payload)
                                assert payload["job_id"] == job_id
                                assert b"13812345678" not in item.body and SYNTHETIC_MODEL_KEY.encode() not in item.body
                                if requeue:
                                    await item.reject(requeue=True)
                                else:
                                    await item.ack()
                                return payload
                            await asyncio.sleep(0.25)
                    raise AssertionError("Java did not publish v2 model work")

                def verify_connection_fence(change):
                    probe = submit("查询活动，验证模型凭据领取")
                    probe_job = dbjob(probe["requestId"])["id"]
                    delivery = asyncio.run(inspect_model_delivery(probe_job, requeue=False))
                    probe_route = f"jobs/{probe_job}/"
                    channel_context = worker_channel(worker_target, cert, agent_token) if worker_grpc else nullcontext()
                    with channel_context as channel:
                        if worker_grpc:
                            stub = AgentWorkerServiceStub(channel)
                            lease = claim_agent_rpc(stub, delivery)
                            wrong_job = agent_rpc.AgentLease.FromString(lease.SerializeToString())
                            wrong_job.job_id = str(uuid4())
                            rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.GetModelConnection,
                                        agent_rpc.GetModelConnectionRequest(lease=wrong_job))

                            def check_connection(*, allowed):
                                request = agent_rpc.GetModelConnectionRequest(lease=lease)
                                if allowed:
                                    connection = stub.GetModelConnection(request, timeout=5).connection
                                    assert hmac.compare_digest(connection.api_key, SYNTHETIC_MODEL_KEY) is True
                                else:
                                    rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.GetModelConnection, request)
                        else:
                            body = internal.post(probe_route + "claim", json=delivery).raise_for_status().json()
                            proof = {key: delivery[key] for key in ("event_id", "dispatch_version", "org_id")}
                            proof.update(attempt=body["attempt"], lease_token=body["lease_token"])
                            assert internal.post(probe_route + "credential", json=proof).status_code == 409
                            assert internal.post(probe_route + "model-turn",
                                                 json={"lease": {**proof, "org_id": 99}}).status_code == 409

                            def check_connection(*, allowed):
                                response = internal.post(probe_route + "model-turn", json={"lease": proof})
                                if allowed:
                                    assert response.status_code == 200
                                    assert response.headers["cache-control"] == "no-store"
                                    secret = response.json()["connection"]["credential"]["api_key"]
                                    assert hmac.compare_digest(secret, SYNTHETIC_MODEL_KEY) is True
                                else:
                                    assert response.status_code == 409

                        check_connection(allowed=True)
                        if change == "expire":
                            sql("UPDATE pams.agent_python_job SET lease_until = clock_timestamp() - interval '1 second' "
                                f"WHERE id = '{probe_job}'")
                        elif change == "provider":
                            sql(f"UPDATE pams.agent_provider_config SET version = version + 1 WHERE id = {provider}")
                        else:
                            sql("UPDATE pams.organization SET authz_version = authz_version + 1 WHERE id = 1")
                        check_connection(allowed=False)
                    if change == "expire":
                        public.post(f"agent/chat/{probe['streamId']}/abort").raise_for_status()

                for change in ("expire", "provider", "authorization"):
                    verify_connection_fence(change)

                next_job = submit("查询我的活动，号码 13812345678", conversation)
                asyncio.run(inspect_model_delivery(dbjob(next_job["requestId"])["id"]))
                model_worker = worker("worker-model", 0, model=True, knowledge=worker_grpc)
                for protocol, endpoint in (("openai_responses", "/v1/responses"),
                                           ("openai_chat_completions", "/v1/chat/completions")):
                    if protocol != "openai_responses":
                        sql(f"UPDATE pams.agent_provider_config SET protocol = '{protocol}', version = version + 1 "
                            f"WHERE id = {provider}")
                        next_job = submit("查询我的活动，号码 13812345678", conversation)
                    done = wait(lambda request_id=next_job["requestId"]:
                                (row := dbjob(request_id))["status"] == "SUCCESS" and row, timeout=25)
                    assert (done["engine"], done["input_version"], done["model_calls"], done["tool_calls"]) == ("MODEL", 2, 3, 1)
                    assert done["context_history"] is None
                    captures = model_requests[-3:]
                    assert all(path == endpoint and allowed for path, _, allowed in captures)
                    wire = json.dumps(captures, ensure_ascii=False)
                    assert "138****5678" in wire and "139****5678" in wire and "queryActivityOverview" in wire
                    assert all(secret not in wire for secret in (
                        "13812345678", "13912345678", "RESTRICTED_FIXTURE_MARKER", SYNTHETIC_MODEL_KEY,
                    ))
                    final_request = captures[-1][1]
                    facts = json.loads(final_request["input" if protocol == "openai_responses" else "messages"][-1]["content"])
                    assert facts["tool_results"][0]["tool"] == "queryActivityOverview"
                    frames = public.get(f"agent/streams/{next_job['streamId']}/events").text
                    assert "event:MESSAGE_DONE" in frames and "137****5678" in frames and "13712345678" not in frames
                    assert SYNTHETIC_MODEL_KEY not in frames
                    assert "Python Worker 正在处理本轮请求。" in frames
                    if worker_grpc:
                        verify_stream(public, submit, wait, dbjob, unblock, cancel=False)

                if worker_grpc:
                    verify_collaboration(provider, model_requests)
                    verify_worker_answers(public, sql, submit, wait, dbjob, model_requests, unblock)
                    unblock.clear()
                    count = len(model_requests)
                    recovering = submit("志愿时长 如何补录 暂停知识问答夹具", mode="kb")
                    wait(lambda: len(model_requests) == count + 1, timeout=20)
                    kb_request = recovering["requestId"]
                    first_attempt = dbjob(kb_request)
                    assert first_attempt["context_history"]
                    kb_job = first_attempt["id"]
                    proof = json.loads(sql(f"""
                        SELECT json_build_object('job_id', j.id, 'event_id', d.event_id, 'dispatch_version', j.dispatch_version,
                                                 'attempt', j.attempt, 'lease_token', j.lease_token)
                        FROM pams.agent_python_job j JOIN pams.agent_python_dispatch d
                          ON d.job_id=j.id AND d.dispatch_version=j.dispatch_version AND d.route='work'
                        WHERE j.id='{kb_job}'
                        """))
                    with worker_channel(worker_target, cert, agent_token) as channel:
                        stub = AgentWorkerServiceStub(channel)
                        lease = agent_rpc.AgentLease(**proof)
                        assert not stub.ListTools(agent_rpc.ListToolsRequest(lease=lease), timeout=5).tools
                        rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.GetModelConnection,
                                    agent_rpc.GetModelConnectionRequest(lease=lease))
                        rejects_rpc(grpc.StatusCode.FAILED_PRECONDITION, stub.CompleteJob, agent_rpc.CompleteJobRequest(
                            lease=lease, operation_id=str(uuid4()), status=agent_rpc.COMPLETION_STATUS_SUCCESS,
                            reply="未获准发布的模型文本", knowledge_turn_id=str(uuid4()),
                        ))
                    stop(model_worker)
                    sql("UPDATE pams.agent_python_job SET lease_until=clock_timestamp()-interval '1 second' "
                        f"WHERE id='{kb_job}'")
                    wait(lambda: dbjob(kb_request)["dispatch_version"] == 2)
                    sql("UPDATE pams.agent_python_dispatch SET available_at=clock_timestamp() "
                        f"WHERE job_id='{kb_job}' AND dispatch_version=2")
                    unblock.set()
                    model_worker = worker("worker-knowledge-recovered", 0, model=True, knowledge=True)
                    wait(lambda: dbjob(kb_request)["status"] == "SUCCESS", timeout=25)
                    assert dbjob(kb_request)["attempt"] == 2
                    assert model_requests[-1] == model_requests[-2]
                    stream = recovering["streamId"]
                    assert sql(f"SELECT count(*) FROM pams.agent_message WHERE stream_id='{stream}' AND role='ASSISTANT'") == "1"
                    assert sql(f"SELECT count(*) FROM pams.kb_retrieval_log WHERE stream_id='{stream}'") == "1"
                unblock.clear()
                count = len(model_requests)
                paused = submit("暂停模型夹具")
                wait(lambda: len(model_requests) == count + 1, timeout=20)
                response = public.post(f"agent/chat/{paused['streamId']}/abort")
                assert response.json()["data"]["aborted"]
                wait(lambda: dbjob(paused["requestId"])["status"] == "CANCELLED")
                unblock.set()
                stop(model_worker)

                unblock.clear()
                restarted = worker("worker-model-before-crash", 0, model=True)
                count = len(model_requests)
                interrupted = submit("暂停模型夹具，测试 Worker 恢复")
                wait(lambda: len(model_requests) > count, timeout=20)
                stop(restarted)
                restart_id = interrupted["requestId"]
                interrupted_job = dbjob(restart_id)["id"]
                sql(f"UPDATE pams.agent_python_job SET lease_until = clock_timestamp() - interval '1 second'"
                    f" WHERE id = '{interrupted_job}'")
                wait(lambda: dbjob(restart_id)["dispatch_version"] == 2)
                sql(f"UPDATE pams.agent_python_dispatch SET available_at = clock_timestamp() WHERE job_id = '{interrupted_job}'"
                    " AND dispatch_version = 2")
                unblock.set()
                recovered_model = worker("worker-model-recovered", 0, model=True)
                wait(lambda: dbjob(restart_id)["status"] == "SUCCESS", timeout=25)
                assert dbjob(restart_id)["attempt"] == 2
                assert sql(f"SELECT count(*) FROM pams.agent_message WHERE stream_id='{interrupted['streamId']}'"
                           " AND role='ASSISTANT'") == "1"

                form_job = submit("创建活动，缺日期，请准备表单", mode="standard")
                form_id = form_job["requestId"]
                waiting_form = wait(lambda: (row := dbjob(form_id))["status"] == "WAITING_INPUT" and row)
                assert waiting_form["lease_until"] is None and waiting_form["prompt"] is None
                frames = public.get(f"agent/streams/{form_job['streamId']}/events").text
                assert "event:INPUT_NEEDED" in frames and "event:stream_closed" in frames

                # Stop new routing while a model request and a user interaction are in flight.
                unblock.clear()
                count = len(model_requests)
                in_flight = submit("暂停模型夹具，测试灰度暂停")
                wait(lambda: len(model_requests) > count, timeout=20)
                stop(recovered_model)
                queued = submit("查询活动，测试灰度暂停前已受理的任务")
                assert dbjob(queued["requestId"])["status"] == "QUEUED"
                stop(java)
                java = start_java("java-routing-paused", PAMS_AGENT_PYTHON_ORG_IDS="",
                                  PAMS_AGENT_PYTHON_MODEL_ORG_IDS="", PAMS_AGENT_PYTHON_WRITE_ORG_IDS="",
                                  PAMS_AGENT_PYTHON_KB_ORG_IDS="", PAMS_AGENT_PYTHON_COLLAB_ORG_IDS="")
                wait(lambda: public.get("ready").status_code == 200)
                assert internal.get("health").status_code == 200
                routed_to_java = submit("查询活动，测试灰度暂停后的新请求")
                assert not dbjob(routed_to_java["requestId"])
                java_frames = public.get(f"agent/streams/{routed_to_java['streamId']}/events").text
                assert "event:MESSAGE_DONE" in java_frames
                if worker_grpc:
                    kb_on_java = submit("志愿时长 如何补录", mode="kb")
                    assert not dbjob(kb_on_java["requestId"])
                    wait(lambda: sql("SELECT count(*) FROM pams.kb_retrieval_log "
                                     f"WHERE stream_id='{kb_on_java['streamId']}'") == "1")

                # Keep the existing dispatcher and worker contract available until the old jobs settle.
                flight_id = in_flight["requestId"]
                flight_job = wait(lambda: (row := dbjob(flight_id))["dispatch_version"] == 2 and row)
                sql(f"UPDATE pams.agent_python_dispatch SET available_at = clock_timestamp() "
                    f"WHERE job_id = '{flight_job['id']}' AND dispatch_version = 2")
                unblock.set()
                drain_worker = worker("worker-model-draining", 0, model=True)
                for request_id in (queued["requestId"], flight_id):
                    wait(lambda request_id=request_id: dbjob(request_id)["status"] == "SUCCESS", timeout=25)

                action = waiting_form["action_id"]
                form_sent = public.post(f"agent/tasks/{action}/input", json={
                    "mode": "standard", "values": {"startDate": "2026-12-10"},
                }).raise_for_status().json()["data"]
                assert form_sent["status"] == "PLAN" and dbjob(form_id)["status"] == "WAITING_CONFIRM"
                assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 确认活动'") == "0"

                def confirm():
                    return public.post(f"agent/tasks/{action}/confirm", json={
                        "mode": "standard", "confirmToken": form_sent["plan"]["confirmToken"],
                    }).raise_for_status().json()["data"]

                with ThreadPoolExecutor(max_workers=2) as pool:
                    confirmations = list(pool.map(lambda _: confirm(), range(2)))
                assert all(item["status"] == "SUCCESS" for item in confirmations)
                resume = confirmations[0]["continuation"]
                assert confirmations[1]["continuation"] == resume
                assert resume["streamId"] != form_job["streamId"]
                assert public.post(f"agent/tasks/{action}/confirm", json={
                    "mode": "standard", "confirmToken": form_sent["plan"]["confirmToken"] + "invalid",
                }).status_code == 403
                assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 确认活动'") == "1"
                assert public.get(f"agent/requests/{form_id}").json()["data"]["continuation"] == resume
                wait(lambda: dbjob(resume["requestId"])["status"] == "SUCCESS", timeout=25)
                assert "event:MESSAGE_DONE" in public.get(f"agent/streams/{resume['streamId']}/events").text

                stop(java)
                start_java("java-routing-restored")
                wait(lambda: public.get("ready").status_code == 200)
                cannot_confirm = submit("创建活动，测试撤权", mode="standard")
                denied_id = cannot_confirm["requestId"]
                waiting_plan = wait(lambda: (row := dbjob(denied_id))["status"] == "WAITING_CONFIRM" and row)
                denied_action = waiting_plan["action_id"]
                plan = public.get(f"agent/tasks/{denied_action}").json()["data"]["plan"]
                sql("UPDATE pams.organization SET authz_version = authz_version + 1 WHERE id = 1")
                refused = public.post(f"agent/tasks/{denied_action}/confirm", json={
                    "mode": "standard", "confirmToken": plan["confirmToken"],
                })
                assert refused.status_code == 403
                wait(lambda: dbjob(denied_id)["status"] == "REVOKED")
                assert sql("SELECT count(*) FROM pams.activity WHERE name = 'Python 撤权活动'") == "0"
                if worker_grpc:
                    activity_id = int(sql("SELECT id FROM pams.activity WHERE name = 'Python 确认活动'"))
                    multi = submit(f"批次七多轮夹具\n为活动 #{activity_id} 生成并保存 Word 策划书草稿", mode="standard")
                    multi_id = multi["requestId"]
                    saved = wait(lambda: (row := dbjob(multi_id))["status"] == "SUCCESS" and row, timeout=30)
                    assert (saved["model_calls"], saved["tool_calls"]) == (3, 2)
                    assert sql(f"SELECT count(*) FROM pams.activity_plan WHERE activity_id={activity_id} "
                               "AND status='DRAFT' AND document_file_id IS NOT NULL") == "1"
                stop(drain_worker)
                if worker_grpc:
                    probe = submit("验证 gRPC 操作回执", refs=[{"type": "activity", "id": activity_id}])
                    delivery = asyncio.run(inspect_model_delivery(dbjob(probe["requestId"])["id"], requeue=False))
                    with worker_channel(worker_target, cert, agent_token) as channel:
                        verify_agent_rpc_receipts(AgentWorkerServiceStub(channel), delivery, activity_id, sql)
                        preview = submit("验证 gRPC 写入预览回执", mode="standard")
                        delivery = asyncio.run(inspect_model_delivery(dbjob(preview["requestId"])["id"], requeue=False))
                        verify_agent_rpc_preview(AgentWorkerServiceStub(channel), delivery, sql)
                        def queued(message, mode="readonly"):
                            accepted = submit(message, mode=mode)
                            job = dbjob(accepted["requestId"])
                            return accepted, asyncio.run(inspect_model_delivery(job["id"], requeue=False))

                        stub = AgentWorkerServiceStub(channel)
                        plan_id = verify_draft(stub, claim_agent_rpc, queued, public, sql, activity_id, explicit=True)
                        verify_revision(stub, claim_agent_rpc, queued, public, sql, plan_id)
                        verify_draft(stub, claim_agent_rpc, queued, public, sql, activity_id, explicit=False)
                        verify_material(stub, claim_agent_rpc, queued, rejects_rpc, sql, tmp_path, uid)

            for path in logs:
                raw = path.read_bytes()
                assert all(value not in raw for value in (
                    b"13812345678", b"13912345678", service_token.encode(), agent_token.encode(),
                    index_token.encode(), SYNTHETIC_MODEL_KEY.encode(),
                ))
    except Exception:
        if live:
            raise
        for path in logs:
            print(f"===== {path.name} =====")
            raw = path.read_bytes().decode("utf-8", errors="replace")
            # An assertion may fail before a child has flushed its output.
            print("\n".join(raw.splitlines()[-45:]))
        raise
    finally:
        for proc in reversed(processes):
            stop(proc)
        subprocess.run(["docker", "rm", "-f", rabbit, pg], capture_output=True, check=False)
