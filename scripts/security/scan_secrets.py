"""Scan Git-tracked files and new commit blobs without printing secret values."""

import argparse
from pathlib import Path
import re
import subprocess


# Recognizable credential formats only; no broad exclusions for docs or fixtures.
RULES = {
    "api-key": re.compile(rb"\bsk-(?:proj-|ant-api\d+-)?[A-Za-z0-9_-]{32,}\b"),
    "github-token": re.compile(rb"\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{60,})\b"),
    "aws-access-key": re.compile(rb"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b"),
    "private-key": re.compile(rb"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----"),
}


def git(*args):
    return subprocess.check_output(["git", *args])


def findings(data):
    return [(data.count(b"\n", 0, match.start()) + 1, name)
            for name, rule in RULES.items() for match in rule.finditer(data)]


def scan_worktree(root):
    result = []
    for raw in git("ls-files", "-z").split(b"\0"):
        if not raw:
            continue
        path = raw.decode("utf-8")
        file = root / path
        if file.is_file() and not file.is_symlink():
            result.extend((path, line, rule) for line, rule in findings(file.read_bytes()))
    return result


def scan_commits(base):
    # Scan complete blobs, including secrets added and removed in intermediate commits.
    commits = git("rev-list", f"{base}..HEAD").decode().splitlines()
    seen = set()
    result = []
    for commit in commits:
        for entry in git("ls-tree", "-rz", commit).split(b"\0"):
            if not entry:
                continue
            metadata, raw_path = entry.split(b"\t", 1)
            mode, kind, oid = metadata.split()
            if kind != b"blob" or mode == b"120000" or oid in seen:
                continue
            seen.add(oid)
            path = raw_path.decode("utf-8")
            data = git("cat-file", "blob", oid.decode())
            result.extend((f"{commit[:12]}:{path}", line, rule)
                          for line, rule in findings(data))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", help="also scan every commit after this trusted revision")
    args = parser.parse_args()
    root = Path(git("rev-parse", "--show-toplevel").decode().strip())
    result = scan_worktree(root)
    if args.base:
        result.extend(scan_commits(args.base))
    for path, line, rule in result:
        print(f"{path}:{line}: {rule} [REDACTED]")
    print(f"Secret scan: {len(result)} finding(s).")
    return 1 if result else 0


if __name__ == "__main__":
    raise SystemExit(main())
