import json
from pathlib import Path

import pytest

from tools.visual_qa.ui_tree import evaluate_files, evaluate_ui_tree_bounds


def _tree():
    return {
        "schemaVersion": 1,
        "capture": {"imageWidth": 220, "imageHeight": 100, "scale": 2.0},
        "root": {
            "type": "view",
            "bounds": [10, 20, 120, 70],
            "children": [
                {
                    "n": 1,
                    "type": "compose",
                    "testTag": "home:banner",
                    "bounds": [18, 32, 112, 56],
                    "properties": {"ContentDescription": "Share banner"},
                },
                {
                    "n": 2,
                    "type": "compose",
                    "bounds": [20, 60, 80, 68],
                    "properties": {"Text": "Библиотека знаний"},
                },
            ],
        },
    }


def test_ui_tree_maps_raw_bounds_to_image_pixels_and_passes_within_tolerance():
    evidence = evaluate_ui_tree_bounds(
        _tree(),
        [
            {
                "id": "banner",
                "selector": {"testTag": "home:banner"},
                "expectedBounds": [16, 24, 204, 72],
                "tolerancePx": 0,
            }
        ],
    )

    assert evidence[0].passed is True
    assert evidence[0].actual_bounds == (16, 24, 204, 72)
    assert evidence[0].deltas == (0, 0, 0, 0)


def test_ui_tree_can_select_text_and_reports_geometry_failure():
    evidence = evaluate_ui_tree_bounds(
        _tree(),
        [
            {
                "id": "title",
                "selector": {"Text": "Библиотека знаний"},
                "expectedBounds": [19, 79, 139, 95],
                "tolerancePx": 0,
            }
        ],
    )

    assert evidence[0].passed is False
    assert evidence[0].actual_bounds == (20, 80, 140, 96)
    assert evidence[0].deltas == (1, 1, 1, 1)


def test_ui_tree_missing_selector_is_hard_failure():
    evidence = evaluate_ui_tree_bounds(
        _tree(),
        [
            {
                "id": "missing",
                "selector": {"testTag": "does-not-exist"},
                "expectedBounds": [0, 0, 1, 1],
                "tolerancePx": 4,
            }
        ],
    )

    assert evidence[0].passed is False
    assert evidence[0].actual_bounds is None
    assert evidence[0].deltas is None


def test_ui_tree_duplicate_selector_is_hard_failure():
    tree = _tree()
    tree["root"]["children"].append(
        {
            "n": 3,
            "type": "compose",
            "testTag": "home:banner",
            "bounds": [70, 40, 100, 60],
        }
    )

    with pytest.raises(ValueError, match="matches multiple UI-tree nodes"):
        evaluate_ui_tree_bounds(
            tree,
            [
                {
                    "id": "banner",
                    "selector": {"testTag": "home:banner"},
                    "expectedBounds": [16, 24, 204, 72],
                    "tolerancePx": 0,
                }
            ],
        )


def test_view_shell_without_compose_semantics_is_hard_failure(tmp_path: Path):
    tree_path = tmp_path / "empty-semantics.uitree.json"
    expectations_path = tmp_path / "expectations.json"
    tree_path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": {"imageWidth": 158, "imageHeight": 158, "scale": 1.0},
                "root": {
                    "type": "view",
                    "className": "androidx.compose.ui.platform.AndroidComposeView",
                    "bounds": [0, 0, 158, 158],
                    "children": [
                        {
                            "type": "view",
                            "className": "android.view.View",
                            "bounds": [0, 0, 0, 0],
                        }
                    ],
                },
            }
        ),
        encoding="utf-8",
    )
    expectations_path.write_text(
        json.dumps(
            {
                "uiTreeExpectations": [
                    {
                        "id": "home-share-banner",
                        "selector": {"testTag": "home-share-banner"},
                        "expectedBounds": [0, 0, 10, 10],
                        "tolerancePx": 4,
                    }
                ]
            }
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="no Compose semantics"):
        evaluate_files(tree_path, expectations_path, tmp_path / "evidence.json")


def test_empty_expectation_contract_cannot_auto_pass_geometry(tmp_path: Path):
    tree_path = tmp_path / "tree.uitree.json"
    expectations_path = tmp_path / "expectations.json"
    tree_path.write_text(json.dumps(_tree()), encoding="utf-8")
    expectations_path.write_text(json.dumps({"uiTreeExpectations": []}), encoding="utf-8")

    with pytest.raises(ValueError, match="expectations are empty"):
        evaluate_files(tree_path, expectations_path, tmp_path / "evidence.json")
