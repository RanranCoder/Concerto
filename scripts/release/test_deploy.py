import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from bundle import IMAGE_NAMES, ROOT, create


@unittest.skipUnless(os.name == "posix" and shutil.which("flock"), "requires the Linux deploy tools")
class DeployTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.log = self.root / "commands.log"
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.env = {
            **os.environ,
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "PAMS_DEPLOY_LOCK_FILE": str(self.root / "deploy.lock"),
            "FIXTURE_LOG": str(self.log),
            "FIXTURE_CONFIG": str(self.root / "compose.json"),
        }
        backend = {
            "PAMS_AI_COMPUTE_GRPC_ENABLED": "false",
            "PAMS_AI_WORKER_GRPC_ENABLED": "false",
            "PAMS_AGENT_KB_PYTHON_ENABLED": "false",
            "PAMS_AGENT_PYTHON_MODEL_ORG_IDS": "",
            "PAMS_AGENT_PYTHON_TOKEN": "fixture-worker",
            "PAMS_AI_API_TOKEN": "fixture-api",
        }
        services = {"backend": {"environment": backend},
                    "ai-worker": {"environment": {"PAMS_AI_JAVA_TRANSPORT": "https"}}}
        (self.root / "compose.json").write_text(json.dumps({"services": services}), encoding="utf-8")
        self.stub("docker", """
printf 'docker %s\n' "$*" >> "$FIXTURE_LOG"
while [ "$#" -gt 0 ]; do
    case "$1" in
        config)
            if [ "$2" = --services ]; then printf 'backend\nweb\nai-api\nai-worker\n';
            else cat "$FIXTURE_CONFIG"; fi
            exit
            ;;
        run) exit "${SCHEMA_STATUS:-0}" ;;
        up) exit "${UP_STATUS:-0}" ;;
        pull|exec) exit 0 ;;
    esac
    shift
done
exit 1
""")
        self.stub("gh", """
printf 'gh %s\n' "$*" >> "$FIXTURE_LOG"
exit "${ATTESTATION_STATUS:-0}"
""")
        self.stub("curl", """
printf 'curl %s\n' "$*" >> "$FIXTURE_LOG"
case "$*" in
    */api/ready) printf ready ;;
    */api/ping) printf '{"code":200,"data":"%s"}' "${PING_RESULT:-pong}" ;;
    *) printf 'text/html; charset=utf-8' ;;
esac
""")
        self.candidate = self.bundle("candidate", "a" * 40, 1)

    def stub(self, name, script):
        file = self.bin / name
        file.write_text("#!/bin/sh\n" + script, encoding="utf-8")
        file.chmod(0o755)

    def bundle(self, name, commit, start):
        directory = self.root / name
        images = [f"{image}=registry.example.org/concerto/{image}@sha256:{index:064x}"
                  for index, image in enumerate(IMAGE_NAMES, start)]
        with patch("bundle.checkout_commit", return_value=commit):
            create(directory, images, candidate=True)
        (directory / "provenance.json").write_text("{}", encoding="utf-8")
        return directory

    def deploy(self, bundle, *approval, **settings):
        self.log.write_text("", encoding="utf-8")
        return subprocess.run(
            ["bash", str(ROOT / "deploy.sh"), "concerto", str(bundle), "https://example.invalid", *approval],
            cwd=self.root, env={**self.env, **settings}, text=True, capture_output=True, timeout=15,
        )

    def test_approved_release_checks_identity_before_docker(self):
        result = self.deploy(self.candidate, "a" * 40)
        self.assertEqual(result.returncode, 0, result.stderr)
        commands = self.log.read_text().splitlines()
        self.assertTrue(commands[0].startswith("gh attestation verify "))
        self.assertIn("--source-ref refs/heads/main", commands[0])
        self.assertIn("--source-digest " + "a" * 40, commands[0])
        self.assertIn("--signer-workflow RanranCoder/Concerto/.github/workflows/build-push-images.yml", commands[0])
        self.assertIn("/provenance.json", commands[0])
        self.assertIn("check-postgresql", commands[4])
        self.assertIn("--wait", commands[5])
        self.assertIn("/api/ping", commands[-1])

    def test_wrong_approved_commit_stops_before_provenance_and_docker(self):
        result = self.deploy(self.candidate, "b" * 40)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("does not match the approved commit", result.stderr)
        self.assertEqual(self.log.read_text(), "")

    def test_rejected_attestation_stops_before_docker(self):
        result = self.deploy(self.candidate, "a" * 40, ATTESTATION_STATUS="1")
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("docker ", self.log.read_text())

    def test_schema_preflight_failure_leaves_existing_services_in_place(self):
        result = self.deploy(self.candidate, "a" * 40, SCHEMA_STATUS="1")
        self.assertNotEqual(result.returncode, 0)
        commands = self.log.read_text()
        self.assertIn("check-postgresql", commands)
        self.assertNotIn(" up ", commands)
        self.assertNotIn("curl ", commands)

    def test_failed_service_start_stops_before_reload_and_smoke(self):
        result = self.deploy(self.candidate, "a" * 40, UP_STATUS="1")
        self.assertNotEqual(result.returncode, 0)
        commands = self.log.read_text()
        self.assertIn(" up ", commands)
        self.assertNotIn(" exec ", commands)
        self.assertNotIn("curl ", commands)

    def test_failed_smoke_is_reported_and_previous_compatible_bundle_can_be_reapplied(self):
        result = self.deploy(self.candidate, "a" * 40, PING_RESULT="unexpected")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("API smoke check failed", result.stderr)
        self.assertEqual(sum(" up " in line for line in self.log.read_text().splitlines()), 1)
        previous = self.bundle("previous", "b" * 40, 11)
        fallback = self.deploy(previous)
        self.assertEqual(fallback.returncode, 0, fallback.stderr)
        self.assertIn(str(previous), self.log.read_text())
