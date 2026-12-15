"""Pin our UI-tree reader to Roborazzi's actual emitted JSON shape.

Everything ui_tree.py assumes about the sidecar was, until now, an assumption:
no real Roborazzi run has ever happened in this project. These fixtures are
built from the shipped implementation of Roborazzi 1.74.0, read from the
published sources jar on Maven Central:

  roborazzi-core-1.74.0-sources.jar
    commonMain/com/github/takahirom/roborazzi/UiTreeDump.kt
      toUiTreeJson()   -> { "schemaVersion": 1,
                            "capture": { "imageWidth", "imageHeight", "scale" },
                            "root": <node> }
      serializeNode()  -> key order: n, type, className, id, testTag, bounds,
                          visibility, properties, actions, flags, children
                          bounds are [left, top, right, bottom]
      annotations      -> ((b.left - originX) * scale).roundToInt()
    commonMain/com/github/takahirom/roborazzi/RoboComponentTree.kt
      enum RoboComponentTreeType { Screen, View, Compose }
      val jsonValue get() = name.lowercase()   -> "screen" / "view" / "compose"

  roborazzi-gradle-plugin-1.74.0-sources.jar
    io/github/takahirom/roborazzi/RoborazziPlugin.kt
      project.providers.gradlePropertiesPrefixedBy("roborazzi")
        ... test.systemProperties.putAll(roborazziProperties)
      so `-Proborazzi.dumpUiTree=true` on the Gradle command line does reach
      getSystemProperty("roborazzi.dumpUiTree") inside the test JVM.

Re-check these against the source if the Roborazzi version is ever bumped.
"""

from pathlib import Path
import json

import pytest

from tools.visual_qa.ui_tree import evaluate_files, evaluate_ui_tree_bounds


ROBORAZZI_TREE = {
    "schemaVersion": 1,
    "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
    "root": {
        "type": "screen",
        "className": "android.widget.FrameLayout",
        "bounds": [0, 0, 768, 1480],
        "children": [
            {
                "type": "view",
                "className": "androidx.compose.ui.platform.ComposeView",
                "id": "android:id/content",
                "bounds": [0, 0, 768, 1480],
                "children": [
                    {
                        "n": 1,
                        "type": "compose",
                        "testTag": "home-share-banner",
                        "bounds": [28, 94, 744, 195],
                        "properties": {"ContentDescription": "Поделиться"},
                        "actions": ["OnClick"],
                        "children": [],
                    },
                    {
                        "n": 2,
                        "type": "compose",
                        "testTag": "bottom-navigation",
                        "bounds": [0, 1392, 768, 1480],
                        "properties": {"Text": "Темы"},
                        "flags": ["MergeDescendants"],
                        "children": [],
                    },
                ],
            }
        ],
    },
}


def _expectations(*items) -> list[dict]:
    result: list[dict] = []
    for tag, bounds in items:
        authority_scope = "shared-cross-screen" if tag == "bottom-navigation" else "screen-specific"
        result.append(
            {
                "id": tag,
                "selector": {"testTag": tag},
                "expectedBounds": list(bounds),
                "tolerancePx": 4,
                "boundKind": "layout",
                "measurementEvidence": {
                    "sourceType": "canonical-layout-boundary",
                    "canonicalReference": "design/reference/derived/topics-home-reference.png",
                    "measurementPath": f"synthetic-roborazzi-schema-fixture#{tag}",
                    "method": "synthetic fixture for Roborazzi schema and coordinate mapping",
                    "implementationIndependent": True,
                    "authorityScope": authority_scope,
                },
            }
        )
    return result


def test_top_level_test_tag_is_selectable():
    evidence = evaluate_ui_tree_bounds(
        ROBORAZZI_TREE,
        _expectations(("home-share-banner", [28, 94, 744, 195])),
    )
    assert len(evidence) == 1
    assert evidence[0].actual_bounds == (28, 94, 744, 195)
    assert evidence[0].passed is True


def test_properties_are_still_selectable_alongside_test_tags():
    evidence = evaluate_ui_tree_bounds(
        ROBORAZZI_TREE,
        [
            {
                "id": "banner-by-description",
                "selector": {"ContentDescription": "Поделиться"},
                "expectedBounds": [28, 94, 744, 195],
                "tolerancePx": 4,
            }
        ],
    )
    assert evidence[0].passed is True


def test_bounds_are_left_top_right_bottom_and_scale_maps_like_roborazzi():
    scaled = json.loads(json.dumps(ROBORAZZI_TREE))
    scaled["capture"]["scale"] = 0.5
    scaled["root"]["bounds"] = [10, 20, 778, 1500]
    node = scaled["root"]["children"][0]["children"][0]
    node["bounds"] = [110, 220, 210, 320]

    evidence = evaluate_ui_tree_bounds(
        scaled,
        _expectations(("home-share-banner", [50, 100, 100, 150])),
    )
    assert evidence[0].actual_bounds == (50, 100, 100, 150)
    assert evidence[0].passed is True


def test_screen_and_view_node_types_do_not_satisfy_the_compose_guard(tmp_path: Path):
    view_only = json.loads(json.dumps(ROBORAZZI_TREE))
    composed = view_only["root"]["children"][0]
    composed["children"] = []

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(view_only), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="no Compose semantics"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")


def test_full_roborazzi_shaped_tree_evaluates_end_to_end(tmp_path: Path):
    tree_path = tmp_path / "topics-home-actual.uitree.json"
    tree_path.write_text(json.dumps(ROBORAZZI_TREE), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {
                "uiTreeExpectations": _expectations(
                    ("home-share-banner", [28, 94, 744, 195]),
                    ("bottom-navigation", [0, 1392, 768, 1480]),
                )
            }
        ),
        encoding="utf-8",
    )
    output = tmp_path / "ui-tree.json"

    passed, payload = evaluate_files(tree_path, expectations_path, output)

    assert passed is True
    assert output.exists()
    assert len(payload["evidence"]) == 2
    assert all(item["passed"] for item in payload["evidence"])
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 1


@pytest.mark.parametrize("scale", [None, 0, -1, True, "1.0", float("nan"), float("inf")])
def test_missing_or_invalid_capture_scale_fails_closed_before_geometry_scoring(
    tmp_path: Path, scale
) -> None:
    malformed = json.loads(json.dumps(ROBORAZZI_TREE))
    if scale is None:
        del malformed["capture"]["scale"]
    else:
        malformed["capture"]["scale"] = scale

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(malformed), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="capture.scale"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")


@pytest.mark.parametrize(
    "bounds",
    [
        [28, 94, 744, 195, 999],
        [28, 94, 744],
        [28, 94, True, 195],
        [28, 94, float("nan"), 195],
        [28, 94, float("inf"), 195],
    ],
)
def test_malformed_runtime_node_bounds_fail_closed_instead_of_ignoring_extra_coordinates(
    tmp_path: Path, bounds
) -> None:
    malformed = json.loads(json.dumps(ROBORAZZI_TREE))
    node = malformed["root"]["children"][0]["children"][0]
    node["bounds"] = bounds

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(malformed), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="bounds"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")


@pytest.mark.parametrize("field", ["imageWidth", "imageHeight"])
@pytest.mark.parametrize("value", [None, 0, -1, True, "768", 1.5, float("nan"), float("inf")])
def test_missing_or_invalid_capture_dimensions_fail_closed_before_geometry_scoring(
    tmp_path: Path, field: str, value
) -> None:
    malformed = json.loads(json.dumps(ROBORAZZI_TREE))
    if value is None:
        del malformed["capture"][field]
    else:
        malformed["capture"][field] = value

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(malformed), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match=fr"capture\.{field}"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")


@pytest.mark.parametrize(
    "bounds",
    [
        [0, 0, 0, 1480],
        [0, 0, 768, 0],
        [10, 0, 0, 1480],
        [0, 20, 768, 10],
    ],
)
def test_non_positive_runtime_root_bounds_fail_closed_before_geometry_scoring(
    tmp_path: Path, bounds
) -> None:
    malformed = json.loads(json.dumps(ROBORAZZI_TREE))
    malformed["root"]["bounds"] = bounds

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(malformed), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="root bounds must define a positive box"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")


@pytest.mark.parametrize(
    "bounds",
    [
        [28, 94, 28, 195],
        [28, 94, 744, 94],
        [744, 94, 28, 195],
        [28, 195, 744, 94],
    ],
)
def test_non_positive_runtime_node_bounds_fail_closed_instead_of_becoming_visual_mismatch(
    tmp_path: Path, bounds
) -> None:
    malformed = json.loads(json.dumps(ROBORAZZI_TREE))
    node = malformed["root"]["children"][0]["children"][0]
    node["bounds"] = bounds

    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(malformed), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(
        json.dumps(
            {"uiTreeExpectations": _expectations(("home-share-banner", [28, 94, 744, 195]))}
        ),
        encoding="utf-8",
    )

    with pytest.raises(ValueError, match="node bounds must define a positive box"):
        evaluate_files(tree_path, expectations_path, tmp_path / "out.json")
