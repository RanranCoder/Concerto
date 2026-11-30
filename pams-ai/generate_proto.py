"""Generate Python message and gRPC modules from the shared contracts."""

from pathlib import Path

from grpc_tools import protoc


def main() -> int:
    project = Path(__file__).resolve().parent
    source = project.parent / "contracts" / "proto"
    schemas = sorted(source.rglob("*.proto"))
    if not schemas:
        raise SystemExit(f"No shared Protobuf contracts at {source}")
    return protoc.main([
        "grpc_tools.protoc",
        f"--proto_path={source}",
        f"--python_out={project}",
        f"--pyi_out={project}",
        f"--grpc_python_out={project}",
        *(str(schema) for schema in schemas),
    ])


if __name__ == "__main__":
    raise SystemExit(main())
