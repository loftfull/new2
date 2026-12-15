from __future__ import annotations

import json
from pathlib import Path

import pytest

from tools.visual_qa.ui_tree import evaluate_files


def _tree(path: Path, *, bounds=(0, 0, 40, 40)) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": {"imageWidth": 100, "imageHeight": 100, "scale": 1.0},
                "root": {
                    "type": "view",
                    "bounds": [0, 0, 100, 100],
                    "children": [
                        {
                            "type": "compose",
                            "testTag": "layout-node",
                            "bounds": list(bounds),
                        }
                    ],
                },
            }
        ),
        encoding="utf-8",
    )


def _expectations(path: Path, expected_bounds, *, tolerance_px=0) -> None:
    path.write_text(
        json.dumps(
            {
                "uiTreeExpectations": [
                    {
                        "id": "layout",
                        "selector": {"testTag": "layout-node"},
                        "expectedBounds": expected_bounds,
                        "tolerancePx": tolerance_px,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "canonical-layout-boundary",
                            "canonicalReference": "design/reference/derived/topics-home-reference.png",
                            "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.layout",
                            "method": "independent canonical boundary measurement",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ]
            }
        ),
        encoding="utf-8",
    )


@pytest.mark.parametrize(
    "expected_bounds",
    [
        [0, 0, 40, 40, 999],
        [0, 0, 40],
        [0, 0, float("nan"), 40],
        [0, 0, float("inf"), 40],
        [0, 0, True, 40],
        [0, 0, 0, 40],
        [0, 40, 40, 0],
    ],
)
def test_malformed_expected_bounds_fail_closed_before_geometry_scoring(
    tmp_path: Path, expected_bounds
) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, expected_bounds)

    with pytest.raises(ValueError, match="expectedBounds"):
        evaluate_files(tree, expectations, tmp_path / "evidence.json")


@pytest.mark.parametrize(
    "tolerance_px",
    [
        True,
        -1,
        4.5,
        float("nan"),
        float("inf"),
        "4",
        5,
        999,
    ],
)
def test_malformed_or_weakened_tolerance_fails_closed_before_geometry_scoring(
    tmp_path: Path, tolerance_px
) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, [0, 0, 40, 40], tolerance_px=tolerance_px)

    with pytest.raises(ValueError, match="tolerancePx"):
        evaluate_files(tree, expectations, tmp_path / "evidence.json")


def test_missing_tolerance_fails_closed_instead_of_defaulting_to_maximum_allowance(
    tmp_path: Path,
) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, [0, 0, 40, 40], tolerance_px=4)
    payload = json.loads(expectations.read_text(encoding="utf-8"))
    del payload["uiTreeExpectations"][0]["tolerancePx"]
    expectations.write_text(json.dumps(payload), encoding="utf-8")

    with pytest.raises(ValueError, match="tolerancePx"):
        evaluate_files(tree, expectations, tmp_path / "evidence.json")


@pytest.mark.parametrize("tolerance_px", [0, 4])
def test_non_weakened_integer_tolerance_remains_scoreable(
    tmp_path: Path, tolerance_px: int
) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, [0, 0, 40, 40], tolerance_px=tolerance_px)

    passed, payload = evaluate_files(tree, expectations, tmp_path / "evidence.json")

    assert passed is True
    assert payload["status"] == "passed"
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 1


def test_exact_four_coordinate_positive_integer_box_remains_scoreable(tmp_path: Path) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, [0, 0, 40, 40])

    passed, payload = evaluate_files(tree, expectations, tmp_path / "evidence.json")

    assert passed is True
    assert payload["status"] == "passed"
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 1
