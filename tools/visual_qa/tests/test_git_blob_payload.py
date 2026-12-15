from __future__ import annotations

import base64
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from tools.visual_qa.binary_integrity import git_blob_sha1
from tools.visual_qa.git_blob_payload import build_create_blob_payload, verify_created_blob


ROOT = Path(__file__).resolve().parents[3]


class GitBlobPayloadTest(unittest.TestCase):
    def test_payload_keeps_full_exact_binary_bytes(self) -> None:
        data = b"\x89PNG\r\n\x1a\n" + bytes(range(256)) * 64
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.png"
            path.write_bytes(data)

            payload = build_create_blob_payload(path)

        self.assertEqual("base64", payload["encoding"])
        self.assertEqual(data, base64.b64decode(payload["content"], validate=True))
        self.assertEqual(len(data), payload["byteLength"])
        self.assertEqual(git_blob_sha1(data), payload["expectedGitBlobSha1"])
        verify_created_blob(payload["expectedGitBlobSha1"], payload["expectedGitBlobSha1"])

    def test_returned_blob_sha_must_match_before_tree_promotion(self) -> None:
        with self.assertRaisesRegex(ValueError, "Git blob SHA mismatch"):
            verify_created_blob("0" * 40, "1" * 40)

    def test_cli_can_stage_payload_when_invoked_as_checked_in_script(self) -> None:
        data = b"canonical-binary-payload"
        with tempfile.TemporaryDirectory() as directory:
            binary = Path(directory) / "fixture.png"
            output = Path(directory) / "fixture.create-blob.json"
            binary.write_bytes(data)

            completed = subprocess.run(
                [
                    sys.executable,
                    str(ROOT / "tools/visual_qa/git_blob_payload.py"),
                    str(binary),
                    "--output",
                    str(output),
                ],
                cwd=ROOT,
                check=False,
                capture_output=True,
                text=True,
            )

            self.assertEqual(0, completed.returncode, completed.stderr)
            self.assertTrue(output.is_file())
            self.assertNotIn(base64.b64encode(data).decode("ascii"), completed.stdout)


if __name__ == "__main__":
    unittest.main()
