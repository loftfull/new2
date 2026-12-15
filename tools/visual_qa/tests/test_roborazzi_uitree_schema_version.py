from pathlib import Path
import json

import pytest

from tools.visual_qa.ui_tree import evaluate_files


VALID_TREE = {
    "schemaVersion": 1,
    "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
    "root": {
        "type": "screen",
        "bounds": [0, 0, 768, 1480],
        "children": [
            {
                "type": "compose",
                "testTag": "material-detail-hero",
                "bounds": [28, 93, 744, 475],
                "children": [],
            }
        ],
    },
}

VALID_EXPECTATIONS = {
    "uiTreeExpectations": [
        {
            "id": "material-detail-hero",
            "selector": {"testTag": "material-detail-hero"},
            "expectedBounds": [28, 93, 744, 475],
            "tolerancePx": 4,
            "boundKind": "layout",
            "measurementEvidence": {
                "sourceType": "canonical-layout-boundary",
                "canonicalReference": "design/reference/derived/material-detail-reference.png",
                "measurementPath": "synthetic-schema-version-fixture#material-detail-hero",
                "method": "synthetic fixture for Roborazzi schema-version pin",
                "implementationIndependent": True,
                "authorityScope": "screen-specific",
            },
        }
    ]
}


def _write_fixture(tmp_path: Path, tree: dict) -> tuple[Path, Path, Path]:
    tree_path = tmp_path / "actual.uitree.json"
    tree_path.write_text(json.dumps(tree), encoding="utf-8")
    expectations_path = tmp_path / "expect.json"
    expectations_path.write_text(json.dumps(VALID_EXPECTATIONS), encoding="utf-8")
    return tree_path, expectations_path, tmp_path / "out.json"


@pytest.mark.parametrize("schema_version", [None, 0, 2, True, "1", 1.0])
def test_missing_or_unsupported_roborazzi_schema_version_fails_closed(
    tmp_path: Path, schema_version
) -> None:
    malformed = json.loads(json.dumps(VALID_TREE))
    if schema_version is None:
        del malformed["schemaVersion"]
    else:
        malformed["schemaVersion"] = schema_version

    tree_path, expectations_path, output_path = _write_fixture(tmp_path, malformed)

    with pytest.raises(ValueError, match="schemaVersion"):
        evaluate_files(tree_path, expectations_path, output_path)


def test_exact_pinned_roborazzi_schema_version_remains_accepted(tmp_path: Path) -> None:
    tree_path, expectations_path, output_path = _write_fixture(tmp_path, VALID_TREE)

    passed, payload = evaluate_files(tree_path, expectations_path, output_path)

    assert passed is True
    assert payload["passed"] is True
