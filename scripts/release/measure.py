"""Measure the same authenticated, read-only workload before and after a release."""

import argparse
import hashlib
import json
import math
import os
import sys
import time
from pathlib import Path
from urllib.error import URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


PATHS = {
    "login": "/api/auth/login",
    "activities": "/api/activities?page=1&size=20",
    "schedule_preview": "/api/activity-schedules/generate/preview",
}


class RejectRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request(opener, site, operation, payload=None, token=None):
    headers = {"Accept": "application/json"}
    body = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    started = time.perf_counter()
    try:
        with opener.open(Request(site + PATHS[operation], data=body, headers=headers), timeout=30) as response:
            raw = response.read()
        elapsed_ms = (time.perf_counter() - started) * 1000
        reply = json.loads(raw)
        if isinstance(reply, dict) and reply.get("code") == 200 and isinstance(reply.get("data"), dict):
            return reply["data"], elapsed_ms
    except (URLError, TimeoutError, ValueError) as error:
        raise RuntimeError(f"{operation} failed ({type(error).__name__})") from None
    raise RuntimeError(f"{operation} did not return a successful API result")


def measure(args):
    site = args.site.rstrip("/")
    url = urlsplit(site)
    if (url.scheme not in {"https", "http"} or not url.hostname or
            url.username or url.password or url.path or url.query or url.fragment):
        raise ValueError("--site must be an HTTP(S) origin without credentials")
    if url.scheme == "http" and url.hostname not in {"localhost", "127.0.0.1", "::1"}:
        raise ValueError("HTTPS is required for a non-loopback site")
    if args.samples < 20:
        raise ValueError("--samples must be at least 20")
    fixture = json.loads(args.fixture.read_text(encoding="utf-8"))
    if not isinstance(fixture, dict):
        raise ValueError("the fixture must contain a schedule preview request object")
    username = os.environ.get("CONCERTO_BENCH_USER")
    password = os.environ.get("CONCERTO_BENCH_PASSWORD")
    if not username or not password:
        raise ValueError("set CONCERTO_BENCH_USER and CONCERTO_BENCH_PASSWORD for the test account")
    opener = build_opener(RejectRedirects())
    samples = {operation: [] for operation in PATHS}
    for attempt in range(args.samples + 3):
        login, login_ms = request(opener, site, "login", {"username": username, "password": password})
        token = login.get("token")
        if not isinstance(token, str) or not token:
            raise RuntimeError("login did not return a token")
        activities, activities_ms = request(opener, site, "activities", token=token)
        preview, preview_ms = request(opener, site, "schedule_preview", fixture, token)
        if not isinstance(activities.get("records"), list) or not preview.get("fingerprint"):
            raise RuntimeError("the fixture did not return an activity page and a schedule preview")
        if attempt >= 3:
            samples["login"].append(login_ms)
            samples["activities"].append(activities_ms)
            samples["schedule_preview"].append(preview_ms)
    workload = json.dumps({"paths": PATHS, "preview": fixture}, sort_keys=True).encode()
    return {
        "release": args.release,
        "fixture_sha256": hashlib.sha256(workload).hexdigest(),
        "samples": args.samples,
        "p95_ms": {
            name: sorted(values)[math.ceil(0.95 * len(values)) - 1]
            for name, values in samples.items()
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--site", required=True)
    parser.add_argument("--release", required=True, help="release or commit identifier for this run")
    parser.add_argument("--fixture", type=Path, required=True)
    parser.add_argument("--samples", type=int, default=50)
    parser.add_argument("--baseline", type=Path, help="earlier JSON report from this workload")
    args = parser.parse_args()
    try:
        result = measure(args)
        if args.baseline:
            baseline = json.loads(args.baseline.read_text(encoding="utf-8"))
            if not isinstance(baseline, dict) or any(
                baseline.get(key) != result[key] for key in ("fixture_sha256", "samples")
            ):
                raise ValueError("the baseline uses a different fixture or sample count")
            result["baseline_release"] = baseline["release"]
            result["within_120_percent"] = {
                key: value <= 1.2 * baseline["p95_ms"][key]
                for key, value in result["p95_ms"].items()
            }
    except (OSError, KeyError, TypeError, ValueError, RuntimeError) as error:
        parser.exit(2, f"{error}\n")
    print(json.dumps(result, indent=2))
    return 0 if all(result.get("within_120_percent", {}).values()) else 1


if __name__ == "__main__":
    sys.exit(main())
