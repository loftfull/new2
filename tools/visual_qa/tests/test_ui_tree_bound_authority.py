from __future__ import annotations

import json
from pathlib import Path

import pytest

from tools.visual_qa.ui_tree import evaluate_files


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
EXPECTATION_FILES = (
    "topics-home-ui-tree.json",
    "saved-ui-tree.json",
    "tags-ui-tree.json",
    "search-ui-tree.json",
    "material-detail-ui-tree.json",
)


def _tree(path: Path, *, layout_bounds=(0, 0, 40, 40), diagnostic_bounds=(50, 0, 90, 40)) -> None:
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
                            "bounds": list(layout_bounds),
                        },
                        {
                            "type": "compose",
                            "testTag": "diagnostic-node",
                            "bounds": list(diagnostic_bounds),
                        },
                    ],
                },
            }
        ),
        encoding="utf-8",
    )


def _measurement_evidence(source_type: str, *, authority_scope: str | None = None) -> dict:
    evidence = {
        "sourceType": source_type,
        "canonicalReference": "design/reference/derived/topics-home-reference.png",
        "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.bottomNavigation",
        "method": "independent canonical boundary measurement",
        "implementationIndependent": True,
    }
    if source_type != "canonical-diagnostic-region":
        evidence["authorityScope"] = authority_scope or "screen-specific"
    return evidence


def _expectations(
    path: Path,
    *,
    include_layout: bool = True,
    layout_scope: str = "screen-specific",
    malformed_layout_evidence=None,
) -> None:
    items = []
    if include_layout:
        items.append(
            {
                "id": "layout",
                "selector": {"testTag": "layout-node"},
                "expectedBounds": [0, 0, 40, 40],
                "tolerancePx": 0,
                "boundKind": "layout",
                "measurementEvidence": (
                    _measurement_evidence(
                        "canonical-layout-boundary",
                        authority_scope=layout_scope,
                    )
                    if malformed_layout_evidence is None
                    else malformed_layout_evidence
                ),
            }
        )
    items.append(
        {
            "id": "diagnostic",
            "selector": {"testTag": "diagnostic-node"},
            "expectedBounds": [0, 60, 10, 70],
            "tolerancePx": 0,
            "boundKind": "diagnostic",
            "measurementEvidence": _measurement_evidence("canonical-diagnostic-region"),
        }
    )
    path.write_text(json.dumps({"uiTreeExpectations": items}), encoding="utf-8")


def test_diagnostic_mismatch_is_reported_but_cannot_fail_an_authoritative_layout_pass(tmp_path: Path) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    output = tmp_path / "evidence.json"
    _tree(tree)
    _expectations(expectations)

    passed, payload = evaluate_files(tree, expectations, output)

    assert passed is True
    assert payload["status"] == "passed"
    assert payload["authoritativeExpectationCount"] == 1
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 1
    assert payload["diagnosticExpectationCount"] == 1
    by_id = {item["expectation_id"]: item for item in payload["evidence"]}
    assert by_id["layout"]["authoritative"] is True
    assert by_id["layout"]["authority_scope"] == "screen-specific"
    assert by_id["layout"]["passed"] is True
    assert by_id["diagnostic"]["authoritative"] is False
    assert by_id["diagnostic"]["authority_scope"] is None
    assert by_id["diagnostic"]["passed"] is False


def test_authoritative_layout_mismatch_still_fails_closed(tmp_path: Path) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree, layout_bounds=(0, 0, 45, 40))
    _expectations(expectations)

    passed, payload = evaluate_files(tree, expectations, tmp_path / "evidence.json")

    assert passed is False
    assert payload["status"] == "failed"
    assert payload["authoritativeExpectationCount"] == 1
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 1
    assert payload["diagnosticExpectationCount"] == 1


def test_shared_layout_authority_alone_is_provenance_blocked(tmp_path: Path) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, layout_scope="shared-cross-screen")

    passed, payload = evaluate_files(tree, expectations, tmp_path / "evidence.json")

    assert passed is False
    assert payload["status"] == "provenance_blocked"
    assert payload["provenanceBlocked"] is True
    assert payload["authoritativeExpectationCount"] == 1
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 0


def test_screen_without_authoritative_layout_expectation_emits_diagnostics_and_is_provenance_blocked(tmp_path: Path) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    output = tmp_path / "evidence.json"
    _tree(tree)
    _expectations(expectations, include_layout=False)

    passed, payload = evaluate_files(tree, expectations, output)

    assert passed is False
    assert payload["status"] == "provenance_blocked"
    assert payload["provenanceBlocked"] is True
    assert payload["authoritativeExpectationCount"] == 0
    assert payload["screenSpecificAuthoritativeExpectationCount"] == 0
    assert payload["diagnosticExpectationCount"] == 1
    assert output.exists()
    assert len(payload["evidence"]) == 1
    assert payload["evidence"][0]["expectation_id"] == "diagnostic"
    assert payload["evidence"][0]["authoritative"] is False


@pytest.mark.parametrize(
    "evidence",
    [
        "free-form source claim",
        {},
        {
            "sourceType": "canonical-layout-boundary",
            "canonicalReference": "design/reference/derived/topics-home-reference.png",
            "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.bottomNavigation",
            "method": "production source says 44dp",
            "implementationIndependent": False,
            "authorityScope": "screen-specific",
        },
        {
            "sourceType": "canonical-layout-boundary",
            "canonicalReference": "design/reference/derived/topics-home-reference.png",
            "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.bottomNavigation",
            "method": "independent canonical boundary measurement",
            "implementationIndependent": True,
        },
        {
            "sourceType": "canonical-layout-boundary",
            "canonicalReference": "design/reference/derived/topics-home-reference.png",
            "measurementPath": "design/reference/measurement/topics-home.json#macroBoundsPx.bottomNavigation",
            "method": "independent canonical boundary measurement",
            "implementationIndependent": True,
            "authorityScope": "diagnostic-only",
        },
    ],
)
def test_layout_authority_requires_structured_implementation_independent_measurement_evidence(
    tmp_path: Path, evidence
) -> None:
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    _tree(tree)
    _expectations(expectations, malformed_layout_evidence=evidence)

    with pytest.raises(ValueError, match="measurementEvidence"):
        evaluate_files(tree, expectations, tmp_path / "evidence.json")


def test_repository_contracts_separate_shared_from_screen_specific_layout_authority() -> None:
    authoritative = set()
    shared_authoritative = set()
    screen_specific_authoritative = set()
    total = 0

    for file_name in EXPECTATION_FILES:
        payload = json.loads((MEASUREMENT / file_name).read_text(encoding="utf-8"))
        screen_id = payload["screenId"]
        layout_count = 0
        for item in payload["uiTreeExpectations"]:
            total += 1
            assert item["boundKind"] in {"layout", "diagnostic"}
            evidence = item["measurementEvidence"]
            assert isinstance(evidence, dict)
            assert evidence["implementationIndependent"] is True
            assert evidence["sourceType"] in {
                "canonical-layout-boundary",
                "exact-canonical-media-frame",
                "canonical-diagnostic-region",
            }
            for field in ("canonicalReference", "measurementPath", "method"):
                assert isinstance(evidence[field], str) and evidence[field].strip()
            if item["boundKind"] == "layout":
                layout_count += 1
                key = (screen_id, item["id"])
                authoritative.add(key)
                assert evidence["authorityScope"] in {
                    "screen-specific",
                    "shared-cross-screen",
                }
                if evidence["authorityScope"] == "screen-specific":
                    screen_specific_authoritative.add(key)
                else:
                    shared_authoritative.add(key)
        assert layout_count >= 1, f"{screen_id} has no layout evidence at all"

    assert total == 40
    assert authoritative == {
        ("topics", "bottom-navigation"),
        ("saved", "bottom-navigation"),
        ("tags", "bottom-navigation"),
        ("search", "bottom-navigation"),
        ("material-detail", "bottom-navigation"),
        ("material-detail", "detail-hero-media"),
    }
    assert shared_authoritative == {
        ("topics", "bottom-navigation"),
        ("saved", "bottom-navigation"),
        ("tags", "bottom-navigation"),
        ("search", "bottom-navigation"),
        ("material-detail", "bottom-navigation"),
    }
    assert screen_specific_authoritative == {
        ("material-detail", "detail-hero-media"),
    }
