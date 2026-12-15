"""Acceptance must not reach the locked profile by resizing a different capture."""

from __future__ import annotations

import json
import shutil
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.phase1_gate import evaluate_phase1_gate


ROOT = Path(__file__).resolve().parents[3]
PROFILE = ROOT / "design/reference/measurement/capture-profile.json"
CANONICAL = "design/reference/derived/material-detail-reference.png"
LOCKED = (768, 1480)


def _inputs(tmp_path: Path) -> tuple[Path, Path]:
    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(ROOT / CANONICAL, reference)
    actual = tmp_path / "actual.png"
    Image.fromarray(np.full((1480, 768, 3), 255, dtype=np.uint8)).save(actual)
    return reference, actual


def _tree(path: Path, *, root_size: tuple[int, int], scale: float | None) -> None:
    width, height = root_size
    factor = 1.0 if scale is None else scale
    capture: dict = {
        "imageWidth": int(width * factor),
        "imageHeight": int(height * factor),
    }
    if scale is not None:
        capture["scale"] = scale
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": capture,
                "root": {
                    "type": "screen",
                    "bounds": [0, 0, width, height],
                    "children": [
                        {
                            "type": "compose",
                            "testTag": "anchor",
                            "bounds": [v / factor for v in (28, 93, 744, 475)],
                            "children": [],
                        }
                    ],
                },
            }
        ),
        encoding="utf-8",
    )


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
                            "method": "synthetic capture-scale fixture",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def _run(tmp_path: Path, **tree_kwargs):
    tree = tmp_path / "tree.uitree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree, **tree_kwargs)
    _expectations(expectations)
    reference, actual = _inputs(tmp_path)
    return evaluate_phase1_gate(
        reference, actual, tree, expectations, tmp_path / "out"
    )


def test_a_half_density_capture_upscaled_into_the_profile_is_refused(tmp_path: Path) -> None:
    with pytest.raises(ValueError, match="resizeScale 2.0"):
        _run(tmp_path, root_size=(384, 740), scale=2.0)


def test_a_downscaled_capture_is_refused_as_well(tmp_path: Path) -> None:
    with pytest.raises(ValueError, match="resizeScale 0.5"):
        _run(tmp_path, root_size=(1536, 2960), scale=0.5)


def test_a_capture_declaring_no_scale_fails_closed(tmp_path: Path) -> None:
    with pytest.raises(ValueError, match="declares no scale"):
        _run(tmp_path, root_size=LOCKED, scale=None)


def test_the_unresized_locked_capture_is_still_accepted(tmp_path: Path) -> None:
    _passed, payload = _run(tmp_path, root_size=LOCKED, scale=1.0)
    assert payload["geometry"]["capture"]["scale"] == 1.0
    assert payload["geometry"]["passed"] is True


def test_the_profile_still_forbids_auto_scaling_in_its_own_words() -> None:
    text = PROFILE.read_text(encoding="utf-8")
    assert "auto-scale" in text
