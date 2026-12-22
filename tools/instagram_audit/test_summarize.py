import json
import sys
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from summarize import summarize


class SummaryTest(unittest.TestCase):
    def test_verified_partial_is_not_ready_and_playback_has_its_own_counts(self):
        result = summarize([
            {"state": "READY", "checks": "PASS", "format": "Видео", "originalImages": 0, "originalVideos": 1,
             "media": [{"type": "video/mp4", "playback": "PASS"}, {"type": "image/jpeg", "role": "POSTER", "decode": "PASS"}]},
            {"state": "PARTIAL", "checks": "PASS", "format": "Карусель", "expected": 3,
             "originalImages": 1, "originalVideos": 0, "media": [{"type": "video/mp4"}]},
            {"state": "PROCESSING", "format": "Reels", "media": [{"type": "video/mp4", "playback": "decoder error"}]},
        ])
        self.assertEqual(result["import_states"]["READY"], 1)
        self.assertEqual(result["import_states"]["PARTIAL"], 1)
        self.assertEqual(result["import_states"]["PROCESSING"], 1)
        self.assertEqual(result["case_checks"], {"PASS": 2, "FAIL": 0, "NOT_RUN": 0, "UNRECORDED": 1})
        self.assertEqual(result["video_playback"], {"PASS": 1, "FAIL": 1, "NOT_RUN": 0, "UNRECORDED": 1})
        self.assertEqual(result["image_decode"]["PASS"], 1)
        self.assertEqual(result["image_decode_posters_included"]["PASS"], 1)
        self.assertEqual(result["validation"]["saved_below_known_expected"], 1)

    def test_saved_response_report_does_not_imply_device_playback(self):
        result = summarize([
            {"outcome": "READY", "verified": True, "videos": 1, "images": 0},
            {"outcome": "LINK_ONLY_UNSUPPORTED", "verified": True},
            {"outcome": "READY", "videos": 0, "images": 0, "expected": 2},
            {"outcome": "READY"},
        ])
        self.assertEqual(result["case_checks"]["PASS"], 2)
        self.assertEqual(result["import_states"]["LINK_ONLY_UNSUPPORTED"], 1)
        self.assertEqual(result["video_playback"], {"PASS": 0, "FAIL": 0, "NOT_RUN": 0, "UNRECORDED": 0})
        self.assertEqual(result["validation"]["ready_with_zero_originals"], 1)
        self.assertEqual(result["validation"]["ready_without_original_counts"], 1)
        self.assertEqual(result["validation"]["ready_below_known_expected"], 1)

    def test_cli_output_contains_no_arbitrary_input_strings(self):
        secret = "PRIVATE-test-canary"
        with TemporaryDirectory() as temp:
            report = Path(temp) / "report.json"
            report.write_text(json.dumps([{
                "url": f"https://example.org/{secret}",
                "noteIntent": secret,
                "message": secret,
                "state": secret,
                "format": secret,
                "failure": secret,
                "media": [{"type": f"video/{secret}", "playback": secret, secret: secret}],
            }]))
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name("summarize.py")), str(report)],
                capture_output=True, text=True, check=True,
            )
            self.assertNotIn(secret, process.stdout + process.stderr)
            self.assertEqual(json.loads(process.stdout)["import_states"]["UNKNOWN"], 1)

    def test_cli_error_does_not_echo_input_or_path(self):
        secret = "PRIVATE-bad-json"
        with TemporaryDirectory() as temp:
            report = Path(temp) / secret
            report.write_text(secret)
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name("summarize.py")), str(report)],
                capture_output=True, text=True,
            )
            self.assertEqual(process.returncode, 2)
            self.assertEqual(process.stdout, "")
            self.assertNotIn(secret, process.stderr)

    def test_invalid_argument_error_does_not_echo_unknown_options(self):
        secret = "--PRIVATE-option"
        process = subprocess.run(
            [sys.executable, str(Path(__file__).with_name("summarize.py")), "report.json", secret],
            capture_output=True, text=True,
        )
        self.assertEqual(process.returncode, 2)
        self.assertNotIn(secret, process.stdout + process.stderr)
