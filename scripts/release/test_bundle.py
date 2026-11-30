import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from bundle import (
    IMAGE_NAMES,
    IMAGE_OVERLAY,
    create,
    json_bytes,
    sha256,
    verify,
)


class ReleaseBundleTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name) / "release"
        self.images = [
            f"{name}=registry.example.org/concerto/{name}@sha256:{index:064x}"
            for index, name in enumerate(IMAGE_NAMES, 1)
        ]

    def test_candidate_records_source_and_digest_pinned_services(self):
        with patch("bundle.checkout_commit", return_value="a" * 40):
            create(self.directory, self.images, candidate=True)
        manifest = verify(self.directory, require_candidate=True)
        self.assertEqual(manifest["sourceCommit"], "a" * 40)
        self.assertEqual(manifest["images"], dict(entry.split("=", 1) for entry in self.images))

    def test_rehearsal_cannot_be_used_as_candidate(self):
        create(self.directory, self.images, candidate=False)
        self.assertIsNone(verify(self.directory, require_candidate=False)["sourceCommit"])
        with self.assertRaisesRegex(ValueError, "local rehearsal"):
            verify(self.directory, require_candidate=True)

    def test_tag_is_rejected(self):
        self.images[0] = self.images[0].split("@")[0] + ":latest"
        with self.assertRaisesRegex(ValueError, "sha256 digest"):
            create(self.directory, self.images, candidate=False)
        self.assertFalse(self.directory.exists())

    def test_compose_edit_breaks_checksum(self):
        create(self.directory, self.images, candidate=False)
        (self.directory / IMAGE_OVERLAY).write_text("{}", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            verify(self.directory, require_candidate=False)

    def test_overlay_must_match_even_if_checksum_does(self):
        create(self.directory, self.images, candidate=False)
        manifest = verify(self.directory, require_candidate=False)
        data = json_bytes({"services": {"backend": {"image": manifest["images"]["web"]}}})
        (self.directory / IMAGE_OVERLAY).write_bytes(data)
        manifest["files"][IMAGE_OVERLAY] = sha256(data)
        (self.directory / "release.json").write_bytes(json_bytes(manifest))
        with self.assertRaisesRegex(ValueError, "do not match"):
            verify(self.directory, require_candidate=False)
