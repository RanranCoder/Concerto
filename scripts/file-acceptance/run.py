"""Exercise file transfers against an isolated Concerto deployment."""

import argparse
import base64
import hashlib
import http.client
import json
import os
import tempfile
import time
from contextlib import closing
from datetime import UTC, datetime
from urllib.parse import urlsplit
from uuid import uuid4

MIB = 1024 * 1024
CHUNK = 256 * 1024
PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8"
    "/x8AAwMCAO+aTgkAAAAASUVORK5CYII="
)


def expect(response, status, operation):
    if response.status != status:
        raise RuntimeError(f"{operation}: expected HTTP {status}, got {response.status}")


def data(response):
    body = json.load(response)
    if body.get("code") != 200:
        raise RuntimeError("Unexpected Concerto result code")
    return body["data"]


def connection(origin):
    client = http.client.HTTPSConnection if origin.scheme == "https" else http.client.HTTPConnection
    return closing(client(origin.hostname, origin.port, timeout=120))


def upload(origin, auth, source, size, filename, request_id, *, rate=0, expected=200, discard_receipt=False):
    boundary = uuid4().hex
    start = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="uploadRequestId"\r\n\r\n{request_id}\r\n'
        f'--{boundary}\r\nContent-Disposition: form-data; name="bizType"\r\n\r\nOTHER\r\n'
        f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
        "Content-Type: application/octet-stream\r\n\r\n"
    ).encode()
    end = f"\r\n--{boundary}--\r\n".encode()
    started = time.monotonic()
    with connection(origin) as conn:
        conn.putrequest("POST", "/api/files/upload")
        conn.putheader("Authorization", auth)
        conn.putheader("Content-Type", f"multipart/form-data; boundary={boundary}")
        conn.putheader("Content-Length", str(len(start) + size + len(end)))
        conn.endheaders(start)
        source.seek(0)
        sent = 0
        while block := source.read(CHUNK):
            conn.send(block)
            sent += len(block)
            if rate:
                time.sleep(max(0, started + sent / rate - time.monotonic()))
        conn.send(end)
        with conn.getresponse() as response:
            expect(response, expected, "Upload")
            result = data(response) if expected == 200 and not discard_receipt else None
    return result, round(time.monotonic() - started, 3)


def download(origin, auth, file_id):
    started = time.monotonic()
    with connection(origin) as conn:
        conn.request("GET", f"/api/files/{file_id}/download", headers={"Authorization": auth})
        with conn.getresponse() as response:
            expect(response, 200, "Download")
            digest = hashlib.sha256()
            received = 0
            while block := response.read(CHUNK):
                digest.update(block)
                received += len(block)
            return received, digest.hexdigest(), response.getheader("Content-Type"), round(time.monotonic() - started, 3)


def run(origin, user, password, size, rate):
    with connection(origin) as conn:
        conn.request("GET", "/api/ready")
        with conn.getresponse() as response:
            expect(response, 200, "Readiness")
            if response.read() != b"ready":
                raise RuntimeError("Unexpected readiness response")
        conn.request("POST", "/api/auth/login", json.dumps({"username": user, "password": password}),
                     {"Content-Type": "application/json"})
        with conn.getresponse() as response:
            expect(response, 200, "Login")
            auth = "Bearer " + data(response)["token"]

    run_id = uuid4()
    filename = f"f01-acceptance-{run_id.hex}.txt"
    with tempfile.TemporaryFile() as fixture:
        digest = hashlib.sha256()
        for offset in range(0, size, CHUNK):
            block = os.urandom(min(CHUNK, size - offset))
            fixture.write(block)
            digest.update(block)
        original, upload_seconds = upload(origin, auth, fixture, size, filename, run_id, rate=rate)
        retry, _ = upload(origin, auth, fixture, size, filename, run_id)
        if retry["id"] != original["id"] or original["size"] != size:
            raise RuntimeError("Upload replay did not preserve the original file")
        actual_size, actual_sha, _, download_seconds = download(origin, auth, original["id"])
        if actual_size != size or actual_sha != digest.hexdigest():
            raise RuntimeError("Downloaded file did not match the upload")

    with tempfile.TemporaryFile() as image:
        image.write(PNG)
        preview_name = f"f01-acceptance-{run_id.hex}.png"
        preview_id = uuid4()
        upload(origin, auth, image, len(PNG), preview_name, preview_id, discard_receipt=True)
        preview, _ = upload(origin, auth, image, len(PNG), preview_name, preview_id)
        preview_size, preview_sha, media_type, _ = download(origin, auth, preview["id"])
        if (preview_size, preview_sha, media_type) != (len(PNG), hashlib.sha256(PNG).hexdigest(), "image/png"):
            raise RuntimeError("Preview bytes or media type did not match the image")
        image.seek(0)
        image.write(b"x")
        upload(origin, auth, image, len(PNG), preview_name, preview_id, expected=409)

    return {
        "timestamp": datetime.now(UTC).isoformat(),
        "bytes": size, "rate_bytes_per_second": rate,
        "upload_seconds": upload_seconds, "download_seconds": download_seconds,
        "file_id": original["id"], "sha256": actual_sha, "preview_file_id": preview["id"],
        "same_request_returns_original": True, "discarded_receipt_retried": True,
        "changed_replay_status": 409, "preview_media_type": media_type,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--site", required=True, help="Origin of a dedicated test deployment")
    parser.add_argument("--allow-http", action="store_true", help="Allow HTTP for a dedicated internal test deployment")
    parser.add_argument("--size-mib", type=int, default=96, choices=range(1, 101), metavar="1–100")
    parser.add_argument("--rate-mib", type=float, default=2, help="Upload limit in MiB/s, at least 0.1")
    args = parser.parse_args()
    origin = urlsplit(args.site)
    allow_http = args.allow_http or origin.hostname in ("127.0.0.1", "::1", "localhost")
    if (not origin.hostname or origin.username or origin.password or origin.path not in ("", "/")
            or origin.query or origin.fragment or not (
                origin.scheme == "https" or origin.scheme == "http" and allow_http
            )):
        parser.error("provide an HTTPS origin, a loopback HTTP origin, or use --allow-http for an internal test origin")
    if not 0.1 <= args.rate_mib < float("inf"):
        parser.error("--rate-mib must be finite and at least 0.1")
    user = os.getenv("CONCERTO_FILE_ACCEPTANCE_USER")
    password = os.getenv("CONCERTO_FILE_ACCEPTANCE_PASSWORD")
    if not user or not password:
        parser.error("set CONCERTO_FILE_ACCEPTANCE_USER and CONCERTO_FILE_ACCEPTANCE_PASSWORD")
    try:
        print(json.dumps(run(origin, user, password, args.size_mib * MIB, int(args.rate_mib * MIB)), indent=2))
    except (OSError, RuntimeError, http.client.HTTPException, ValueError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
