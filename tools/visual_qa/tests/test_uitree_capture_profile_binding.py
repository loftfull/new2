"""A UI tree captured at the wrong device profile must not certify geometry.

The canonical acceptance profile is 768x1480 app-content pixels and explicitly
forbids stretching or silently aligning a differently captured implementation.
The raster stage already enforces image dimensions; these tests pin the same
requirement for the independent Roborazzi UI-tree evidence.
"""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.phase1_gate import evaluate_phase1_gate


ROOT = Path(__file__).resolve().parents[3]
PROFILE = ROOT / "design/reference/measurement/capture-profile.json"
CANONICAL = "design/reference/derived/material-detail-reference.png"


def _inputs(tmp_path: Path) -> tuple[Path, Path]:
    import shutil

    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(ROOT / CANONICAL, reference)
    actual = tmp_path / "actual.png"
    Image.fromarray(np.full((1480, 768, 3), 255, dtype=np.uint8)).save(actual)
    return reference, actual


def _profile_dimensions() -> tuple[int, int]:
    payload = json.loads(PROFILE.read_text(encoding="utf-8"))["robolectric"]
    return payload["expectedContentWidthPx"], payload["expectedContentHeightPx"]


def _tree(path: Path, capture: dict | None) -> None:
    payload: dict = {
        "schemaVersion": 1,
        "root": {
            "type": "screen",
            "bounds": [0, 0, 768, 1480],
            "children": [
                {
                    "type": "compose",
                    "testTag": "anchor",
                    "bounds": [28, 93, 744, 475],
                    "children": [],
                }
            ],
        },
    }
    if capture is not None:
        payload["capture"] = capture
    path.write_text(json.dumps(payload), encoding="utf-8")


def _expectations(path: Path) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": "material-detail",
                "uiTreeExpectations": [
                    {
                        "id": "anchor",
                        "selector": {"testTag": "anchor"},
                        "expectedBounds": [28, 93, 744, 475],
                        "tolerancePx": 4,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "exact-canonical-media-frame",
                            "canonicalReference": CANONICAL,
                            "measurementPath": "synthetic#anchor",
                            "method": "synthetic capture-profile fixture",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def test_a_tree_captured_at_the_wrong_profile_is_refused(tmp_path: Path) -> None:
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree, {"imageWidth": 360, "imageHeight": 640, "scale": 1.0})
    _expectations(expectations)
    reference, actual = _inputs(tmp_path)

    with pytest.raises(ValueError, match="not the locked capture profile"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_a_tree_with_no_capture_dimensions_fails_closed(tmp_path: Path) -> None:
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree, {"scale": 1.0})
    _expectations(expectations)
    reference, actual = _inputs(tmp_path)

    with pytest.raises(ValueError, match="no imageWidth/imageHeight"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_a_tree_with_no_capture_block_fails_closed(tmp_path: Path) -> None:
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree, None)
    _expectations(expectations)
    reference, actual = _inputs(tmp_path)

    with pytest.raises(ValueError, match="no capture block"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_the_locked_profile_dimensions_are_accepted(tmp_path: Path) -> None:
    width, height = _profile_dimensions()
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree, {"imageWidth": width, "imageHeight": height, "scale": 1.0})
    _expectations(expectations)
    reference, actual = _inputs(tmp_path)

    _passed, payload = evaluate_phase1_gate(
        reference, actual, tree, expectations, tmp_path / "out"
    )

    assert payload["geometry"]["capture"]["imageWidth"] == width
    assert payload["geometry"]["passed"] is True


def test_the_profile_contract_still_declares_the_locked_dimensions() -> None:
    assert _profile_dimensions() == (768, 1480)


RESIZE_SCALE_PROPERTY = "roborazzi.record.resizeScale"
_BUILD_INPUTS = (
    "gradle.properties",
    "app/build.gradle.kts",
    "build.gradle.kts",
    ".github/workflows/android-foundation.yml",
)


def test_the_build_does_not_override_roborazzi_resize_scale() -> None:
    overriding = [
        name
        for name in _BUILD_INPUTS
        if (ROOT / name).is_file()
        and RESIZE_SCALE_PROPERTY in (ROOT / name).read_text(encoding="utf-8")
    ]
    assert overriding == []


def test_the_ui_tree_sidecar_is_actually_requested_by_the_capture_run() -> None:
    workflow = (ROOT / ".github/workflows/android-foundation.yml").read_text(
        encoding="utf-8"
    )
    assert "-Proborazzi.dumpUiTree=true" in workflow
