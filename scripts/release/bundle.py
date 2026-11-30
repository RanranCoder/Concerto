"""Assemble or verify a digest-pinned Concerto PostgreSQL release bundle."""

import argparse
import hashlib
import json
import re
import subprocess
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
        "formatVersion": 1,
        "sourceCommit": commit,
        "images": images,
        "files": {name: sha256(data) for name, data in files.items()},
        "compatibility": {
            "postgresql": {"backendMin": 76, "backendMax": 80, "fullStack": 80},
            "rabbitmq": {"notification": [1], "agent": [1, 2], "knowledge": [1]},
        },
    }
    directory.mkdir(parents=True)
    for name, data in files.items():
        (directory / name).write_bytes(data)
    (directory / "release.json").write_bytes(json_bytes(manifest))


def verify(directory, require_candidate):
    manifest = json.loads((directory / "release.json").read_bytes())
    if type(manifest["formatVersion"]) is not int or manifest["formatVersion"] != 1:
        raise ValueError("unsupported release bundle format")
    commit = manifest["sourceCommit"]
    if commit is None:
        if require_candidate:
            raise ValueError("this bundle is for local rehearsal")
    elif not isinstance(commit, str) or not COMMIT_SHA.fullmatch(commit):
        raise ValueError("invalid source commit")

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
    check.add_argument("--image", choices=IMAGE_NAMES, help="print one verified image reference")
    args = parser.parse_args()
    try:
        if args.command == "create":
            create(args.directory, args.image, args.candidate)
        else:
            manifest = verify(args.directory, args.candidate)
            print(manifest["images"][args.image] if args.image else "Release bundle verified")
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
