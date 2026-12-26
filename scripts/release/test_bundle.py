import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from bundle import (
    IMAGE_NAMES,
    IMAGE_OVERLAY,
    create,
    deployment_check,
    json_bytes,
    postgresql_compatibility,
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
        self.assertEqual(manifest["formatVersion"], 2)
        self.assertEqual(manifest["compatibility"]["postgresql"], postgresql_compatibility())

    def test_historical_manifest_can_still_be_verified(self):
        create(self.directory, self.images, candidate=False)
        manifest = verify(self.directory, require_candidate=False)
        manifest["formatVersion"] = 1
        manifest["compatibility"].pop("transports")
        manifest["compatibility"]["postgresql"] = {"backendMin": 76, "backendMax": 80, "fullStack": 80}
        (self.directory / "release.json").write_bytes(json_bytes(manifest))
        legacy = verify(self.directory, require_candidate=False)
        self.assertEqual(deployment_check(legacy, {}), [])
        with self.assertRaisesRegex(ValueError, "bundle with transport compatibility"):
            deployment_check(legacy, {}, require_grpc=True)

    def test_deployment_validates_effective_protocol_and_consumer_configuration(self):
        create(self.directory, self.images, candidate=False)
        manifest = verify(self.directory, require_candidate=False)
        postgres = manifest["compatibility"]["postgresql"]
        required_range = [str(postgres["fullStack"]), str(postgres["backendMax"])]
        backend = {
            "PAMS_AI_COMPUTE_GRPC_ENABLED": "true",
            "PAMS_AI_WORKER_GRPC_ENABLED": "true",
            "PAMS_AGENT_KB_PYTHON_ENABLED": "true",
            "PAMS_AGENT_PYTHON_MODEL_ORG_IDS": "1",
            "PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS": "true",
            "PAMS_AGENT_PYTHON_TOKEN": "a" * 32,
            "PAMS_AI_API_TOKEN": "b" * 32,
            "PAMS_AI_AGENT_GRPC_TOKEN": "c" * 32,
            "PAMS_AI_INDEX_GRPC_TOKEN": "d" * 32,
        }
        agent = {"PAMS_AI_JAVA_TRANSPORT": "grpc", "PAMS_AI_MODEL_WORKER_ENABLED": "true"}
        index = {"PAMS_AI_JAVA_TRANSPORT": "https"}
        services = {"backend": {"environment": backend}, "ai-worker": {"environment": agent},
                    "ai-index-worker": {"environment": index}}
        config = {"services": services}
        self.assertEqual(deployment_check(manifest, config), required_range)
        with self.assertRaisesRegex(ValueError, "still uses HTTPS for: knowledge"):
            deployment_check(manifest, config, require_grpc=True)
        with patch.dict(backend, PAMS_AI_COMPUTE_GRPC_ENABLED="false"), patch.dict(agent, PAMS_AI_JAVA_TRANSPORT="https"):
            with self.assertRaisesRegex(ValueError, "still uses HTTPS for: compute, agent, knowledge"):
                deployment_check(manifest, config, require_grpc=True)
        index["PAMS_AI_JAVA_TRANSPORT"] = "grpc"
        self.assertEqual(deployment_check(manifest, config), required_range)
        self.assertEqual(deployment_check(manifest, config, require_grpc=True), required_range)
        with patch.dict(backend, PAMS_AI_WORKER_GRPC_ENABLED="false"):
            with self.assertRaisesRegex(ValueError, "gRPC callbacks require"):
                deployment_check(manifest, config)
        with patch.dict(backend, PAMS_AI_INDEX_GRPC_TOKEN=backend["PAMS_AI_AGENT_GRPC_TOKEN"]):
            with self.assertRaisesRegex(ValueError, "PAMS_AI_INDEX_GRPC_TOKEN"):
                deployment_check(manifest, config)
        with patch.dict(agent, PAMS_AI_MODEL_WORKER_ENABLED="false"):
            with self.assertRaisesRegex(ValueError, "model consumer"):
                deployment_check(manifest, config)
        for key in ("PAMS_AGENT_PYTHON_KB_ORG_IDS", "PAMS_AGENT_PYTHON_WRITE_ORG_IDS"):
            with patch.dict(backend, {key: "1, 2"}), self.assertRaisesRegex(ValueError, "require model routing"):
                deployment_check(manifest, config)
        with patch.dict(backend, PAMS_AGENT_PYTHON_WRITE_ORG_IDS="1, 2", PAMS_AGENT_PYTHON_MODEL_ORG_IDS="2,1"):
            self.assertEqual(deployment_check(manifest, config), required_range)
        with patch.dict(backend, PAMS_AGENT_PYTHON_MODEL_ORG_IDS="1,*"), self.assertRaisesRegex(
            ValueError, "invalid organization list"
        ):
            deployment_check(manifest, config)
        with patch.dict(backend, PAMS_AGENT_PYTHON_KB_ORG_IDS="1"):
            with self.assertRaisesRegex(ValueError, "dedicated consumer"):
                deployment_check(manifest, config)
            with patch.dict(backend, PAMS_AI_KB_ANSWER_WORKER_ENABLED="true"):
                with self.assertRaisesRegex(ValueError, "gRPC model worker"):
                    deployment_check(manifest, config)
                with patch.dict(agent, PAMS_AI_KB_ANSWER_WORKER_ENABLED="true"):
                    self.assertEqual(deployment_check(manifest, config), required_range)
        collab = {"PAMS_AI_COLLAB_GRPC_ENABLED": "true", "PAMS_AI_COLLAB_GRPC_TOKEN": "e" * 32}
        services["ai-api"] = {"environment": collab.copy()}
        with patch.dict(backend, **collab, PAMS_AGENT_PYTHON_COLLAB_ORG_IDS="1", PAMS_AGENT_PYTHON_MODEL_ORG_IDS=""):
            self.assertEqual(deployment_check(manifest, config), required_range)
            with patch.dict(backend, PAMS_AGENT_PYTHON_EXPORT_CREDENTIALS="false"):
                with self.assertRaisesRegex(ValueError, "collaboration routing requires"):
                    deployment_check(manifest, config)
            with patch.dict(services["ai-api"]["environment"], PAMS_AI_COLLAB_GRPC_ENABLED="false"):
                with self.assertRaisesRegex(ValueError, "Python collaboration listener"):
                    deployment_check(manifest, config)
        del services["ai-index-worker"]
        with self.assertRaisesRegex(ValueError, "knowledge profile"):
            deployment_check(manifest, config)
        with patch.dict(backend, PAMS_AGENT_KB_PYTHON_ENABLED="false"):
            self.assertEqual(deployment_check(manifest, config, require_grpc=True), required_range)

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
