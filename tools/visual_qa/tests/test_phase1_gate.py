from pathlib import Path
import hashlib
import json
import shutil
import subprocess
import sys

import numpy as np
from PIL import Image

from tools.visual_qa.canonical_identity import PROTECTED_CAPTURE_PROFILE
from tools.visual_qa.phase1_gate import evaluate_phase1_gate


HOME_CAPTURE_TEST = "com.inspira.app.CanonicalHomeActualCaptureTest#captureCanonicalHomeActual"
DETAIL_CAPTURE_TEST = "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureMaterialDetailActual"


def _png(path: Path) -> None:
    Image.fromarray(np.full((40, 40, 3), 255, dtype=np.uint8), "RGB").save(path)


def _tree(path: Path, bounds=(0, 30, 10, 40)) -> None:
    payload = {
        "schemaVersion": 1,
        "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
        "root": {
            "type": "view",
            "bounds": [0, 0, 768, 1480],
            "children": [
                {
                    "type": "compose",
                    "properties": {"ContentDescription": "Темы"},
                    "bounds": list(bounds),
                }
            ],
        },
    }
    path.write_text(json.dumps(payload), encoding="utf-8")


def _expect(
    path: Path,
    expected=(0, 30, 10, 40),
    *,
    authority_scope: str = "screen-specific",
    canonical_reference: str = "ref.png",
    screen_id: str = "topics",
) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": screen_id,
                "uiTreeExpectations": [
                    {
                        "id": "topics-nav",
                        "selector": {"ContentDescription": "Темы"},
                        "expectedBounds": list(expected),
                        "tolerancePx": 4,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "canonical-layout-boundary",
                            "canonicalReference": canonical_reference,
                            "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.bottomNavigation",
                            "method": "synthetic test fixture for reviewed layout-authority behavior",
                            "implementationIndependent": True,
                            "authorityScope": authority_scope,
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def _identity(
    path: Path,
    actual: Path,
    tree: Path,
    *,
    screen_id: str = "topics",
    capture_test_id: str = HOME_CAPTURE_TEST,
) -> None:
    profile = PROTECTED_CAPTURE_PROFILE
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "screenId": screen_id,
                "profileId": profile.profile_id,
                "sdk": profile.sdk,
                "widthDp": profile.width_dp,
                "heightDp": profile.height_dp,
                "densityDpi": profile.density_dpi,
                "runtimeQualifiers": f"en-rUS-{profile.qualifiers}-v{profile.sdk}",
                "actualPath": actual.name,
                "actualSha256": hashlib.sha256(actual.read_bytes()).hexdigest(),
                "uiTreePath": tree.name,
                "uiTreeSha256": hashlib.sha256(tree.read_bytes()).hexdigest(),
                "captureTestId": capture_test_id,
            }
        ),
        encoding="utf-8",
    )


def test_combined_gate_requires_raster_and_ui_tree(tmp_path: Path, register_canonical_reference):
    reference = tmp_path / "ref.png"
    actual = tmp_path / "act.png"
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    identity = tmp_path / "capture.json"
    _png(reference)
    register_canonical_reference("ref.png", reference)
    _png(actual)
    _tree(tree)
    _expect(expectations)
    _identity(identity, actual, tree)

    passed, payload = evaluate_phase1_gate(
        reference,
        actual,
        tree,
        expectations,
        tmp_path / "out",
        capture_identity=identity,
    )

    assert passed is True
    assert payload["screenId"] == "topics"
    assert payload["identityBound"] is True
    assert payload["provenanceBlocked"] is False
    assert payload["raster"]["passed"] is True
    assert payload["geometry"]["passed"] is True
    assert payload["geometry"]["status"] == "passed"


def test_geometry_failure_rejects_even_when_raster_is_identical(tmp_path: Path, register_canonical_reference):
    reference = tmp_path / "ref.png"
    actual = tmp_path / "act.png"
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    identity = tmp_path / "capture.json"
    _png(reference)
    register_canonical_reference("ref.png", reference)
    _png(actual)
    _tree(tree, bounds=(0, 20, 10, 40))
    _expect(expectations, expected=(0, 30, 10, 40))
    _identity(identity, actual, tree)

    passed, payload = evaluate_phase1_gate(
        reference,
        actual,
        tree,
        expectations,
        tmp_path / "out",
        capture_identity=identity,
    )

    assert passed is False
    assert payload["provenanceBlocked"] is False
    assert payload["raster"]["passed"] is True
    assert payload["geometry"]["passed"] is False
    assert payload["geometry"]["status"] == "failed"


def test_shared_only_geometry_provenance_blocks_combined_gate_even_when_raster_matches(tmp_path: Path, register_canonical_reference):
    reference = tmp_path / "ref.png"
    actual = tmp_path / "act.png"
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    identity = tmp_path / "capture.json"
    _png(reference)
    register_canonical_reference("ref.png", reference)
    _png(actual)
    _tree(tree)
    _expect(expectations, authority_scope="shared-cross-screen")
    _identity(identity, actual, tree)

    passed, payload = evaluate_phase1_gate(
        reference,
        actual,
        tree,
        expectations,
        tmp_path / "out",
        capture_identity=identity,
    )

    assert passed is False
    assert payload["provenanceBlocked"] is True
    assert payload["raster"]["passed"] is True
    assert payload["geometry"]["passed"] is False
    assert payload["geometry"]["status"] == "provenance_blocked"


def test_cli_writes_combined_evidence(tmp_path: Path):
    repo = Path(__file__).resolve().parents[3]
    canonical = "design/reference/derived/material-detail-reference.png"
    reference = repo / canonical
    actual = tmp_path / "act.png"
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    identity = tmp_path / "capture.json"
    output = tmp_path / "out"
    shutil.copyfile(reference, actual)
    _tree(tree)
    _expect(
        expectations,
        canonical_reference=canonical,
        screen_id="material-detail",
    )
    _identity(
        identity,
        actual,
        tree,
        screen_id="material-detail",
        capture_test_id=DETAIL_CAPTURE_TEST,
    )

    result = subprocess.run(
        [
            sys.executable,
            "-m",
            "tools.visual_qa.phase1_gate",
            "--reference",
            str(reference),
            "--actual",
            str(actual),
            "--ui-tree",
            str(tree),
            "--expectations",
            str(expectations),
            "--capture-identity",
            str(identity),
            "--output-dir",
            str(output),
        ],
        cwd=repo,
        text=True,
        capture_output=True,
    )

    assert result.returncode == 0
    assert (output / "phase1-gate.json").exists()
