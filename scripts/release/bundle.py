"""Assemble or verify a digest-pinned Concerto PostgreSQL release bundle."""

import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COMPOSE_FILES = ("docker-compose.postgresql.yml", "docker-compose.agent-python.yml")
IMAGE_OVERLAY = "images.compose.json"
SERVICES = {
    "backend": "backend",
    "web": "web",
    "ai-api": "ai",
    "ai-worker": "ai",
    "ai-index-worker": "ai",
    "postgresql": "postgresql",
    "rabbitmq": "rabbitmq",
    "redis": "redis",
}
IMAGE_NAMES = sorted(set(SERVICES.values()))
IMAGE_REF = re.compile(
    r"[a-z0-9][a-z0-9.-]*(?::[0-9]+)?(?:/[a-z0-9]+(?:[._-]+[a-z0-9]+)*)+@sha256:[0-9a-f]{64}"
)
COMMIT_SHA = re.compile(r"[0-9a-f]{40}")
SERVICE_TOKEN = re.compile(r"[A-Za-z0-9_=-]{32,}")


def postgresql_compatibility():
    resources = ROOT / "pams-backend/src/main/resources"
    profile = (resources / "application-postgresql.yml").read_text(encoding="utf-8")
    bounds = dict(re.findall(r"^    (min|max)-schema-version: '([0-9]+)'$", profile, re.MULTILINE))
    migrations = (resources / "db/migration-postgresql").glob("V*__*.sql")
    target = max(int(path.name.split("__", 1)[0][1:]) for path in migrations)
    return {"backendMin": int(bounds["min"]), "backendMax": int(bounds["max"]), "fullStack": target}


def checkout_commit():
    def git(*args):
        return subprocess.run(["git", *args], cwd=ROOT, check=True, capture_output=True, text=True).stdout.strip()

    if git("status", "--porcelain"):
        raise ValueError("a release candidate requires a clean checkout")
    return git("rev-parse", "HEAD")


def validate_images(images):
    if not isinstance(images, dict) or set(images) != set(IMAGE_NAMES):
        raise ValueError(f"expected images for {', '.join(IMAGE_NAMES)}")
    for name, ref in images.items():
        if not isinstance(ref, str) or not IMAGE_REF.fullmatch(ref):
            raise ValueError(f"{name} requires a registry-qualified image repository and sha256 digest")


def image_overlay(images):
    return {"services": {service: {"image": images[name]} for service, name in SERVICES.items()}}


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def json_bytes(value):
    return (json.dumps(value, indent=2, sort_keys=True) + "\n").encode()


def create(directory, image_params, candidate):
    images = {}
    for entry in image_params:
        name, separator, ref = entry.partition("=")
        if not separator or name in images:
            raise ValueError("supply each image once as NAME=REPOSITORY@sha256:DIGEST")
        images[name] = ref
    validate_images(images)
    commit = checkout_commit() if candidate else None
    files = {name: (ROOT / name).read_bytes() for name in COMPOSE_FILES}
    files[IMAGE_OVERLAY] = json_bytes(image_overlay(images))
    manifest = {
        "formatVersion": 2,
        "sourceCommit": commit,
        "images": images,
        "files": {name: sha256(data) for name, data in files.items()},
        "compatibility": {
            "postgresql": postgresql_compatibility(),
            "rabbitmq": {"notification": [1], "agent": [1, 2], "knowledge": [1]},
            "transports": {name: ["https", "grpc"] for name in ("compute", "agent", "knowledge")},
        },
    }
    directory.mkdir(parents=True)
    for name, data in files.items():
        (directory / name).write_bytes(data)
    (directory / "release.json").write_bytes(json_bytes(manifest))


def verify(directory, require_candidate, *, expected_commit=None):
    manifest = json.loads((directory / "release.json").read_bytes())
    version = manifest["formatVersion"]
    if type(version) is not int or version not in (1, 2):
        raise ValueError("unsupported release bundle format")
    commit = manifest["sourceCommit"]
    if commit is None:
        if require_candidate:
            raise ValueError("this bundle is for local rehearsal")
    elif not isinstance(commit, str) or not COMMIT_SHA.fullmatch(commit):
        raise ValueError("invalid source commit")
    if expected_commit is not None:
        if not COMMIT_SHA.fullmatch(expected_commit):
            raise ValueError("expected a full lowercase source commit SHA")
        if commit != expected_commit:
            raise ValueError("release source commit does not match the approved commit")

    postgres = manifest["compatibility"]["postgresql"]
    minimum, target, maximum = (postgres[name] for name in ("backendMin", "fullStack", "backendMax"))
    if any(type(version) is not int for version in (minimum, target, maximum)) or not 0 < minimum <= target <= maximum:
        raise ValueError("invalid PostgreSQL compatibility range")
    queues = manifest["compatibility"]["rabbitmq"]
    for name in ("notification", "agent", "knowledge"):
        if not isinstance(queues[name], list) or not queues[name] or any(
            type(v) is not int or v < 1 for v in queues[name]
        ):
            raise ValueError(f"invalid RabbitMQ contract versions for {name}")
    if version == 2:
        transports = manifest["compatibility"]["transports"]
        for name in ("compute", "agent", "knowledge"):
            values = transports[name]
            if not isinstance(values, list) or not values or any(value not in ("https", "grpc") for value in values):
                raise ValueError(f"invalid transport compatibility for {name}")

    images = manifest["images"]
    validate_images(images)
    hashes = manifest["files"]
    if not isinstance(hashes, dict) or set(hashes) != {*COMPOSE_FILES, IMAGE_OVERLAY}:
        raise ValueError("unexpected Compose files")
    for name, digest in hashes.items():
        if sha256((directory / name).read_bytes()) != digest:
            raise ValueError(f"checksum mismatch for {name}")
    if json.loads((directory / IMAGE_OVERLAY).read_bytes()) != image_overlay(images):
        raise ValueError("Compose images do not match the release manifest")
    return manifest


def deployment_check(manifest, config, *, require_grpc=False):
    if manifest["formatVersion"] == 1:
        if require_grpc:
            raise ValueError("gRPC cutover requires a release bundle with transport compatibility")
        return []

    services = config["services"]
    backend = services["backend"]["environment"]
    agent = services["ai-worker"]["environment"]
    index = services.get("ai-index-worker", {}).get("environment")

    def enabled(env, key):
        value = env[key].lower()
        if value not in ("true", "false"):
            raise ValueError(f"set {key} to true or false")
        return value == "true"

    compute_grpc = enabled(backend, "PAMS_AI_COMPUTE_GRPC_ENABLED")
    worker_grpc = enabled(backend, "PAMS_AI_WORKER_GRPC_ENABLED")
    knowledge = enabled(backend, "PAMS_AGENT_KB_PYTHON_ENABLED")
    transports = manifest["compatibility"]["transports"]
    selected = {"compute": "grpc" if compute_grpc else "https", "agent": agent["PAMS_AI_JAVA_TRANSPORT"]}
    if index is not None:
        selected["knowledge"] = index["PAMS_AI_JAVA_TRANSPORT"]
    for name, mode in selected.items():
        if mode not in transports[name]:
            raise ValueError(f"{name} transport is outside the release compatibility range")
    if require_grpc:
        legacy = [name for name, mode in selected.items() if mode != "grpc"]
        if legacy:
            raise ValueError(f"gRPC cutover still uses HTTPS for: {', '.join(legacy)}")
    if not worker_grpc and any(selected.get(name) == "grpc" for name in ("agent", "knowledge")):
        raise ValueError("gRPC callbacks require PAMS_AI_WORKER_GRPC_ENABLED=true")
    if knowledge != (index is not None):
        raise ValueError("enable the knowledge profile together with PAMS_AGENT_KB_PYTHON_ENABLED")
    # Match the Java startup checks before replacing a running backend.
    def organizations(key):
        raw = backend.get(key, "").strip()
        if not raw:
            return set()
        ids = [value.strip() for value in raw.split(",")]
        if any(not re.fullmatch(r"[0-9]{1,19}", value) or not 0 < int(value) < 2**63 for value in ids):
            raise ValueError(f"invalid organization list in {key}")
        return set(map(int, ids))

    models = organizations("PAMS_AGENT_PYTHON_MODEL_ORG_IDS")
    writes = organizations("PAMS_AGENT_PYTHON_WRITE_ORG_IDS")
    answers = organizations("PAMS_AGENT_PYTHON_KB_ORG_IDS")
    if not (writes | answers) <= models:
        raise ValueError("write and knowledge answer organizations require model routing")
    if models and (
        not enabled(agent, "PAMS_AI_MODEL_WORKER_ENABLED")
        or not enabled(backend, "PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS")
    ):
        raise ValueError("model routing requires the model consumer and credential export")
    if answers and (
        backend.get("PAMS_AI_KB_ANSWER_WORKER_ENABLED", "false").lower() != "true"
    ):
        raise ValueError("knowledge answer routing requires its dedicated consumer")
    if backend.get("PAMS_AI_KB_ANSWER_WORKER_ENABLED", "false").lower() == "true" and (
        selected["agent"] != "grpc" or not enabled(agent, "PAMS_AI_MODEL_WORKER_ENABLED")
        or agent.get("PAMS_AI_KB_ANSWER_WORKER_ENABLED", "false").lower() != "true"
    ):
        raise ValueError("the knowledge answer consumer requires the gRPC model worker")
    collab_key = "PAMS_AI_COLLAB_GRPC_ENABLED"
    collab_grpc = enabled(backend, collab_key) if collab_key in backend else False
    if backend.get("PAMS_AGENT_PYTHON_COLLAB_ORG_IDS", "").strip() and (
        not collab_grpc or not enabled(backend, "PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS")
    ):
        raise ValueError("collaboration routing requires its gRPC service and credential export")
    token_keys = []
    if worker_grpc:
        token_keys.append("PAMS_AI_AGENT_GRPC_TOKEN")
        if knowledge:
            token_keys.append("PAMS_AI_INDEX_GRPC_TOKEN")
    if collab_grpc:
        api = services.get("ai-api", {}).get("environment", {})
        if (api.get(collab_key, "false").lower() != "true"
                or api.get("PAMS_AI_COLLAB_GRPC_TOKEN") != backend.get("PAMS_AI_COLLAB_GRPC_TOKEN")):
            raise ValueError("enable the Python collaboration listener with the same service identity")
        token_keys.append("PAMS_AI_COLLAB_GRPC_TOKEN")
    identities = {backend["PAMS_AGENT_PYTHON_TOKEN"], backend["PAMS_AI_API_TOKEN"]}
    for key in token_keys:
        token = backend.get(key, "")
        if not SERVICE_TOKEN.fullmatch(token) or token in identities:
            raise ValueError(f"configure an independent service identity in {key}")
        identities.add(token)

    postgres = manifest["compatibility"]["postgresql"]
    return [str(postgres["fullStack"]), str(postgres["backendMax"])]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    assemble = commands.add_parser("create")
    assemble.add_argument("directory", type=Path)
    assemble.add_argument("--candidate", action="store_true", help="record the commit of a clean checkout")
    assemble.add_argument("--image", action="append", required=True, metavar="NAME=REFERENCE")
    check = commands.add_parser("verify")
    check.add_argument("directory", type=Path)
    check.add_argument("--candidate", action="store_true", help="require a candidate with a source commit")
    check.add_argument("--expected-commit", help="require this full source commit SHA")
    check.add_argument("--image", choices=IMAGE_NAMES, help="print one verified image reference")
    deploy = commands.add_parser("deployment-check", help="validate resolved Compose JSON from stdin")
    deploy.add_argument("directory", type=Path)
    deploy.add_argument("--require-grpc", action="store_true", help="require gRPC for all configured transports")
    args = parser.parse_args()
    try:
        if args.command == "create":
            create(args.directory, args.image, args.candidate)
        elif args.command == "deployment-check":
            manifest = verify(args.directory, require_candidate=True)
            print(*deployment_check(manifest, json.load(sys.stdin), require_grpc=args.require_grpc))
        else:
            manifest = verify(args.directory, args.candidate, expected_commit=args.expected_commit)
            print(manifest["images"][args.image] if args.image else "Release bundle verified")
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
