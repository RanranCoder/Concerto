import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


class RecoveryManifestTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.point = self.write("point.json", {
            "systemIdentifier": "7123456789012345678", "database": "pams_acceptance",
            "restorePoint": "fixture", "lsn": "0/03001000", "timestamp": "2026-12-07T10:00:00+00:00",
            "walSegment": "000000010000000000000003", "snapshotId": "source-v1",
            "reconciliationSha256": "a" * 64,
        })
        self.backup = self.write("backup_manifest", {
            "System-Identifier": 7123456789012345678, "WAL-Ranges": [{"End-LSN": "0/02001000"}],
        })
        self.wal = self.root / "000000010000000000000003"
        self.wal.write_bytes(b"synthetic WAL marker")
        self.attachments = self.write("attachments.json", {"files": []})
        self.release = self.write("release.json", {"formatVersion": 2})
        self.manifest = self.root / "recovery.json"

    def write(self, name, contents):
        path = self.root / name
        path.write_text(json.dumps(contents), encoding="utf-8")
        return path

    def run_tool(self, *mode, key_version="key-v1"):
        script = Path(__file__).with_name("record-recovery.py")
        return subprocess.run([
            sys.executable, str(script), *map(str, mode),
            "--backup-manifest", str(self.backup), "--archived-segment", str(self.wal),
            "--attachments-manifest", str(self.attachments), "--release-manifest", str(self.release),
            "--attachments-snapshot-id", "attachments-v1", "--ai-key-version", key_version,
        ], capture_output=True, text=True, check=False)

    def test_verify_all_artifacts_without_rewriting_the_record(self):
        self.record()
        before = self.manifest.read_bytes()
        result = self.run_tool("--verify", self.manifest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.manifest.read_bytes(), before)

    def test_verify_rejects_modified_wal_with_the_same_filename(self):
        self.record()
        self.wal.write_bytes(b"corrupt WAL segment")
        result = self.run_tool("--verify", self.manifest)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("archived WAL segment does not match", result.stderr)

    def test_verify_rejects_the_wrong_key_version(self):
        self.record()
        result = self.run_tool("--verify", self.manifest, key_version="key-v2")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("AI key version does not match", result.stderr)

    def test_verify_requires_the_recorded_reconciliation(self):
        report = self.write("reconciliation.json", {
            "status": "PASS", "targetDatabase": "pams_acceptance",
            "snapshotId": "source-v1", "reconciliationSha256": "a" * 64,
        })
        self.record("--reconciliation", report)
        missing = self.run_tool("--verify", self.manifest)
        self.assertNotEqual(missing.returncode, 0)
        self.assertIn("Provide the same reconciliation artifact", missing.stderr)
        result = self.run_tool("--verify", self.manifest, "--reconciliation", report)
        self.assertEqual(result.returncode, 0, result.stderr)

    def record(self, *options):
        result = self.run_tool("--point", self.point, "--output", self.manifest, *options)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
