"""Summarize one batch of Concerto backend logs without exporting individual requests."""

import argparse
import json
import re
from collections import Counter, defaultdict
from math import ceil
from pathlib import Path

EVENT = re.compile(r"\bagent\.(route|scheduler|dispatch|finish) request=([\w-]{8,64}) (.*)")
FIELDS = re.compile(r"\b(\w+)=([\w-]+)")


REQUIRED = {
    "route": {"mode", "engine", "reason"},
    "dispatch": {"mode", "engine", "continuation"},
    "scheduler": {"engine"},
    "finish": {"firstTextMs", "elapsedMs", "state", "event"},
}


def p95(values):
    return sorted(values)[ceil(len(values) * 0.95) - 1] if values else None


def summarize(lines):
    requests = defaultdict(dict)
    conflicts = set()
    invalid = 0
    for line in lines:
        match = EVENT.search(line)
        if not match:
            continue
        kind, request, tail = match.groups()
        fields = dict(FIELDS.findall(tail))
        if not fields.get("org", "").isdecimal() or not REQUIRED[kind] <= fields.keys():
            invalid += 1
            continue
        if kind == "finish" and (
            not fields["elapsedMs"].isdecimal()
            or (fields["firstTextMs"] != "null" and not fields["firstTextMs"].isdecimal())
        ):
            invalid += 1
            continue
        key = int(fields["org"]), request
        previous = requests[key].setdefault(kind, fields)
        if previous != fields:
            conflicts.add(key)

    groups = defaultdict(list)
    orphan = 0
    for key, events in requests.items():
        if key in conflicts:
            continue
        route = events.get("route", {})
        dispatch = events.get("dispatch", {})
        scheduler = events.get("scheduler", {})
        continuation = dispatch.get("continuation") == "true"
        if not route and not continuation:
            orphan += 1
            continue
        engine = scheduler.get("engine") or dispatch.get("engine")
        if not engine:
            engine = route["engine"] if route["engine"] in {"java", "python_local"} else "unconfirmed"
        reason = "continuation" if continuation else route["reason"]
        mode = dispatch.get("mode") or route["mode"]
        groups[key[0], mode, engine, reason].append(events.get("finish"))

    rows = []
    for (org, mode, engine, reason), samples in sorted(groups.items()):
        done = [item for item in samples if item]
        states = Counter(item["state"] for item in done)
        failed_states = {"FAILED", "ERROR", "REVOKED", "PARTIAL", "NEEDS_RECONCILE", "RESULT_UNKNOWN"}
        failures = sum(item["event"] == "ERROR" or item["state"] in failed_states for item in done)
        first = [int(item["firstTextMs"]) for item in done if item["firstTextMs"] != "null"]
        rows.append(
            {
                "org": org,
                "mode": mode,
                "engine": engine,
                "reason": reason,
                "requests": len(samples),
                "unfinished": len(samples) - len(done),
                "states": dict(states),
                "failures": failures,
                "failureRate": failures / len(done) if done else None,
                "textSamples": len(first),
                "firstTextP95Ms": p95(first),
                "elapsedP95Ms": p95([int(item["elapsedMs"]) for item in done]),
            }
        )
    return {
        "groups": rows,
        "conflictingRequests": len(conflicts),
        "orphanRequests": orphan,
        "invalidLines": invalid,
    }


def readonly_issues(report, inventory, org):
    """Check a dedicated read-only smoke run, excluding action continuations."""
    issues = [key for key in ("conflictingRequests", "orphanRequests", "invalidLines") if report[key]]
    rows = [
        row for row in report["groups"]
        if row["org"] == org and row["mode"] == "readonly" and row["reason"] != "continuation"
    ]
    if not rows:
        issues.append("missingReadonly")
    for row in rows:
        if row["engine"] != "python_model" or row["reason"] != "readonly_model":
            issues.append("unexpectedRoute")
        if row["failures"] or row["states"].get("SUCCESS", 0) != row["requests"]:
            issues.append("incompleteOrFailed")
        if row["textSamples"] != row["requests"]:
            issues.append("missingText")
    if not inventory.get("snapshot") or not isinstance(inventory.get("inventory"), list):
        issues.append("invalidInventory")
    elif any(item["org"] == org and item["category"] == "receipt_mismatch"
             for item in inventory["inventory"]):
        issues.append("receiptMismatch")
    return sorted(set(issues))


def read_logs(paths):
    for path in paths:
        with path.open(encoding="utf-8", errors="replace") as source:
            yield from source


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--fixture", required=True)
    parser.add_argument("--batch", required=True)
    parser.add_argument("--check-readonly", type=int, metavar="ORG")
    parser.add_argument("--inventory", type=Path)
    parser.add_argument("logs", nargs="+", type=Path)
    args = parser.parse_args()
    if (args.check_readonly is None) != (args.inventory is None):
        parser.error("--check-readonly and --inventory must be supplied together")
    report = summarize(read_logs(args.logs))
    if args.inventory:
        inventory = json.loads(args.inventory.read_text(encoding="utf-8-sig"))
        report["readonlyCheck"] = {
            "org": args.check_readonly,
            "snapshot": inventory.get("snapshot"),
            "issues": readonly_issues(report, inventory, args.check_readonly),
        }
    print(
        json.dumps(
            dict(release=args.release, model=args.model, fixture=args.fixture, batch=args.batch, **report),
            indent=2,
        )
    )
    if args.inventory and report["readonlyCheck"]["issues"]:
        raise SystemExit(1)
