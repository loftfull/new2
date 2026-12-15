"""A node that Roborazzi reports as not rendered must not certify geometry."""

from __future__ import annotations

from pathlib import Path

import pytest

from tools.visual_qa.ui_tree import evaluate_ui_tree_bounds


EXPECTATIONS = [
    {
        "id": "anchor",
        "selector": {"testTag": "anchor"},
        "expectedBounds": [28, 93, 744, 475],
        "tolerancePx": 4,
    }
]


def _tree(visibility: object | None) -> dict:
    node: dict = {
        "type": "compose",
        "testTag": "anchor",
        "bounds": [28, 93, 744, 475],
        "children": [],
    }
    if visibility is not None:
        node["visibility"] = visibility
    return {
        "schemaVersion": 1,
        "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
        "root": {"type": "screen", "bounds": [0, 0, 768, 1480], "children": [node]},
    }


def test_an_omitted_visibility_means_visible_and_still_passes() -> None:
    evidence = evaluate_ui_tree_bounds(_tree(None), EXPECTATIONS)
    assert evidence[0].passed is True
    assert evidence[0].visibility is None


@pytest.mark.parametrize("value", ["invisible", "gone"])
def test_a_node_roborazzi_reports_as_not_rendered_cannot_pass(value: str) -> None:
    evidence = evaluate_ui_tree_bounds(_tree(value), EXPECTATIONS)
    assert evidence[0].actual_bounds == (28, 93, 744, 475)
    assert evidence[0].deltas == (0, 0, 0, 0)
    assert evidence[0].visibility == value
    assert evidence[0].passed is False


def test_an_unrecognised_visibility_value_fails_closed() -> None:
    with pytest.raises(ValueError, match="visibility"):
        evaluate_ui_tree_bounds(_tree("partially-visible"), EXPECTATIONS)


def test_a_non_string_visibility_fails_closed() -> None:
    with pytest.raises(ValueError, match="visibility"):
        evaluate_ui_tree_bounds(_tree(False), EXPECTATIONS)
