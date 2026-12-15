from __future__ import annotations

import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
FRAME = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalMediaFrame.kt"

CASES = (
    (
        "topics-home-ui-tree.json",
        "topics-media-slices.json",
        "home_workspace",
        "home-media-workspace",
        [28, 565, 260, 788],
    ),
    (
        "saved-ui-tree.json",
        "saved-media-slices.json",
        "saved_workspace",
        "saved-media-workspace",
        [24, 232, 374, 443],
    ),
)


def _json(name: str) -> dict:
    return json.loads((MEASUREMENT / name).read_text(encoding="utf-8"))


def test_home_saved_visible_media_crops_do_not_claim_layout_authority_without_box_ownership_proof() -> None:
    """Exact photo pixels are not automatically exact Compose layout-box evidence.

    The shared Home/Saved card draws a 0.5dp border on the parent Column while
    CanonicalMediaFrame's tagged Box is its first child with no layout inset.
    Canonical slice contracts begin at the visible photographic pixels. Until
    runtime UI-tree evidence or a separate implementation-independent outer-box
    measurement proves those coordinate systems are identical, these anchors
    must remain diagnostic and cannot unlock screen-specific geometry PASS.
    """
    for expectation_name, slices_name, resource_name, expectation_id, expected_bounds in CASES:
        slices = _json(slices_name)
        crop = next(item for item in slices["slices"] if item["resourceName"] == resource_name)
        derived_bounds = [
            crop["xPx"],
            crop["yPx"],
            crop["xPx"] + crop["widthPx"],
            crop["yPx"] + crop["heightPx"],
        ]
        assert derived_bounds == expected_bounds

        contract = _json(expectation_name)
        expectation = next(
            item for item in contract["uiTreeExpectations"] if item["id"] == expectation_id
        )
        assert expectation["selector"] == {"testTag": expectation_id}
        assert expectation["expectedBounds"] == derived_bounds
        assert expectation["tolerancePx"] == 4
        assert expectation["boundKind"] == "diagnostic"

        evidence = expectation["measurementEvidence"]
        assert evidence["sourceType"] == "canonical-diagnostic-region"
        assert evidence["implementationIndependent"] is True
        assert "authorityScope" not in evidence
        assert evidence["canonicalReference"].startswith("design/reference/derived/")
        assert slices_name in evidence["measurementPath"]
        assert resource_name in evidence["measurementPath"]
        assert "visible" in evidence["method"].lower()
        assert "layout" in evidence["method"].lower()


def test_home_saved_exact_media_tags_remain_geometry_neutral_diagnostic_hooks() -> None:
    source = FRAME.read_text(encoding="utf-8")

    # Keep the semantics hooks: they remain useful once real runtime UI-tree
    # evidence exists. The correction is authority, not production geometry.
    assert '"home_workspace" -> Modifier.testTag("home-media-workspace")' in source
    assert '"saved_workspace" -> Modifier.testTag("saved-media-workspace")' in source
    assert ".then(mediaEvidenceModifier)" in source
    assert ".canonicalMediaGeometry(binding)" in source
