from __future__ import annotations

from hashlib import sha1, sha256
import json
from pathlib import Path
import tempfile
import unittest

from tools.visual_qa.verify_android_media_resources import (
    BinaryIntegrityError,
    git_blob_sha1,
    load_integrity_manifest,
    verify_resource_directory,
)


class AndroidMediaIntegrityTest(unittest.TestCase):
    def test_git_blob_sha1_is_independent_of_sha256(self) -> None:
        payload = b"canonical-media-bytes"
        expected = sha1(b"blob 21\0" + payload).hexdigest()

        self.assertEqual(git_blob_sha1(payload), expected)
        self.assertNotEqual(git_blob_sha1(payload), sha256(payload).hexdigest())

    def test_directory_requires_all_three_integrity_checks(self) -> None:
        payload = b"exact-png-fixture"
        manifest = {
            "schemaVersion": 1,
            "assets": [
                {
                    "resourceName": "home_workspace",
                    "fileName": "home_workspace.png",
                    "byteLength": len(payload),
                    "sha256": sha256(payload).hexdigest(),
                    "gitBlobSha1": git_blob_sha1(payload),
                }
            ],
        }

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            manifest_path = root / "integrity.json"
            resource_dir = root / "drawable-nodpi"
            resource_dir.mkdir()
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            (resource_dir / "home_workspace.png").write_bytes(payload)

            loaded = load_integrity_manifest(manifest_path)
            evidence = verify_resource_directory(loaded, resource_dir)

            self.assertEqual(evidence[0]["byteLength"], len(payload))
            self.assertEqual(evidence[0]["sha256"], sha256(payload).hexdigest())
            self.assertEqual(evidence[0]["gitBlobSha1"], git_blob_sha1(payload))

            (resource_dir / "home_workspace.png").write_bytes(payload + b"!")
            with self.assertRaises(BinaryIntegrityError):
                verify_resource_directory(loaded, resource_dir)

    def test_missing_resource_fails_closed(self) -> None:
        payload = b"required"
        manifest = {
            "schemaVersion": 1,
            "assets": [
                {
                    "resourceName": "saved_workspace",
                    "fileName": "saved_workspace.png",
                    "byteLength": len(payload),
                    "sha256": sha256(payload).hexdigest(),
                    "gitBlobSha1": git_blob_sha1(payload),
                }
            ],
        }

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            with self.assertRaises(BinaryIntegrityError):
                verify_resource_directory(manifest, root)


if __name__ == "__main__":
    unittest.main()
