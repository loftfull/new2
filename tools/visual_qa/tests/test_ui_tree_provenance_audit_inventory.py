from __future__ import annotations

import json
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
AUDIT_PATH = MEASUREMENT / "ui-tree-provenance-audit.json"
PRIMARY_SOURCE = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
SECONDARY_SOURCE = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
EXPECTATION_FILES = (
    "topics-home-ui-tree.json",
    "saved-ui-tree.json",
    "tags-ui-tree.json",
    "search-ui-tree.json",
    "material-detail-ui-tree.json",
)
POST_REVIEW_EXACT_MEDIA_ADDITIONS = {
    ("topics", "home-media-workspace"),
    ("saved", "saved-media-workspace"),
}
XHDPI = 2.0


def _payload(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def _audit() -> dict:
    return _payload(AUDIT_PATH)


def _audit_entry(screen_id: str, expectation_id: str) -> dict:
    return next(
        item
        for item in _audit()["entries"]
        if item["screenId"] == screen_id and item["expectationId"] == expectation_id
    )


def _expectation(file_name: str, expectation_id: str) -> dict:
    payload = _payload(MEASUREMENT / file_name)
    return next(
        item
        for item in payload["uiTreeExpectations"]
        if item["id"] == expectation_id
    )


def test_provenance_audit_remains_an_exact_snapshot_of_the_pre_review_macro_inventory() -> None:
    """Keep the 38-entry Issue #22 audit immutable as historical diagnostic evidence.

    The file records the state inspected at sourceHead 69679fd3 before the
    reviewed gate model was integrated. New independently measured exact-media
    anchors belong to the live schema-v2 expectation contracts, not by rewriting
    the historical audit as though they existed at that source head.
    """
    audit = _audit()
    assert audit["schemaVersion"] == 1
    assert audit["issue"] == 22
    assert audit["reviewPullRequest"] == 23
    assert audit["status"] == "under-independent-review"
    assert audit["gateIntegration"] == "none-pending-independent-review"
    assert audit["sourceHead"] == "69679fd3cabcea980f974311409a89bbdebbb1ba"
    assert audit["summary"]["expectationCount"] == 38

    live_pre_review_set: dict[tuple[str, str], tuple[str, list[int]]] = {}
    for file_name in EXPECTATION_FILES:
        payload = _payload(MEASUREMENT / file_name)
        for item in payload["uiTreeExpectations"]:
            key = (payload["screenId"], item["id"])
            if key in POST_REVIEW_EXACT_MEDIA_ADDITIONS:
                continue
            selector = item["selector"]
            assert set(selector) == {"testTag"}
            live_pre_review_set[key] = (selector["testTag"], item["expectedBounds"])

    observed = {
        (item["screenId"], item["expectationId"]): (
            item["testTag"],
            item["expectedBounds"],
        )
        for item in audit["entries"]
    }
    assert observed == live_pre_review_set

    allowed = {"layout-supported", "layout-candidate", "diagnostic", "mixed"}
    for item in audit["entries"]:
        assert item["provisionalClass"] in allowed
        assert item["gateAuthority"] is False
        assert item["evidence"], f"missing evidence for {item['expectationId']}"


def test_post_review_exact_media_entries_are_diagnostic_and_not_backfilled_into_historical_audit() -> None:
    audit_keys = {
        (item["screenId"], item["expectationId"])
        for item in _audit()["entries"]
    }
    assert audit_keys.isdisjoint(POST_REVIEW_EXACT_MEDIA_ADDITIONS)

    live_authority = set()
    present_as_diagnostic = set()
    for file_name in EXPECTATION_FILES:
        payload = _payload(MEASUREMENT / file_name)
        for item in payload["uiTreeExpectations"]:
            evidence = item["measurementEvidence"]
            key = (payload["screenId"], item["id"])
            if (
                item["boundKind"] == "layout"
                and evidence.get("sourceType") == "exact-canonical-media-frame"
                and evidence.get("authorityScope") == "screen-specific"
            ):
                live_authority.add(key)
            elif item["boundKind"] == "diagnostic":
                present_as_diagnostic.add(key)

    # PR #29 withdrew the Home and Saved anchors. Their tagged Box is the first
    # child of a card whose 0.5dp border draws inward over the same uninset
    # geometry, so the exact crop is not proven to be the Compose layout box.
    # The entries must still EXIST - their coordinates remain useful evidence -
    # but they must not carry layout authority.
    assert POST_REVIEW_EXACT_MEDIA_ADDITIONS.isdisjoint(live_authority), (
        "Home/Saved exact-media anchors were demoted; they must not regain "
        "screen-specific layout authority without an outer-box ownership proof"
    )
    assert POST_REVIEW_EXACT_MEDIA_ADDITIONS <= present_as_diagnostic


def test_tags_cluster_grid_records_the_420px_vs_399px_layout_contradiction() -> None:
    source = SECONDARY_SOURCE.read_text(encoding="utf-8")
    card_height_match = re.search(
        r"private fun ReferenceClusterCard[\s\S]*?\.height\((\d+)\.dp\)",
        source,
    )
    assert card_height_match is not None
    card_height_dp = int(card_height_match.group(1))

    cluster_start = source.index('.testTag("tags-cluster-grid")')
    cluster_window = source[cluster_start : cluster_start + 1_200]
    gap_match = re.search(
        r"verticalArrangement = Arrangement\.spacedBy\((\d+)\.dp\)",
        cluster_window,
    )
    assert gap_match is not None
    gap_dp = int(gap_match.group(1))

    production_height_px = int(round((2 * card_height_dp + gap_dp) * XHDPI))
    expectation = _expectation("tags-ui-tree.json", "tags-cluster-grid")
    expected_height_px = expectation["expectedBounds"][3] - expectation["expectedBounds"][1]

    assert production_height_px == 420
    assert expected_height_px == 399
    entry = _audit_entry("tags", "tags-cluster-grid")
    assert entry["provisionalClass"] == "diagnostic"
    assert entry["gateAuthority"] is False


def test_detail_carousel_dots_macro_is_ink_sized_while_tagged_row_fills_content_width() -> None:
    source = SECONDARY_SOURCE.read_text(encoding="utf-8")
    start = source.index('.testTag("detail-carousel-dots")')
    window = source[start : start + 260]
    assert ".fillMaxWidth()" in window

    expectation = _expectation("material-detail-ui-tree.json", "detail-carousel-dots")
    expected_width_px = expectation["expectedBounds"][2] - expectation["expectedBounds"][0]
    assert expected_width_px == 105

    entry = _audit_entry("material-detail", "detail-carousel-dots")
    assert entry["provisionalClass"] == "diagnostic"
    assert entry["gateAuthority"] is False


def test_saved_result_toolbar_records_fixed_child_vs_macro_height_conflict_without_tuning_production() -> None:
    source = PRIMARY_SOURCE.read_text(encoding="utf-8")
    # Anchor on the declaration, not on an empty parameter list: the toolbar
    # gained parameters when the sort control became functional, and the boolean
    # `grid = true/false` toggle became a typed SavedLibraryView. Neither change
    # touches what this test is about - a fixed 28dp child inside a 52px macro.
    start = source.index("private fun SavedResultToolbar(")
    end = source.index("private fun SavedViewToggle", start)
    toolbar = source[start:end]
    assert ".height(28.dp)" in toolbar
    assert "SavedLibraryView.GRID" in toolbar
    assert "SavedLibraryView.LIST" in toolbar

    expectation = _expectation("saved-ui-tree.json", "saved-result-sort-band")
    expected_height_px = expectation["expectedBounds"][3] - expectation["expectedBounds"][1]
    fixed_child_height_px = int(round(28 * XHDPI))
    assert expected_height_px == 52
    assert fixed_child_height_px == 56
    assert expected_height_px < fixed_child_height_px

    entry = _audit_entry("saved", "saved-result-sort-band")
    assert entry["provisionalClass"] == "mixed"
    assert entry["gateAuthority"] is False


def test_historical_layout_supported_classes_remain_narrow_and_unchanged() -> None:
    audit = _audit()
    supported = {
        (item["screenId"], item["expectationId"])
        for item in audit["entries"]
        if item["provisionalClass"] == "layout-supported"
    }
    assert supported == {
        ("topics", "bottom-navigation"),
        ("saved", "bottom-navigation"),
        ("tags", "bottom-navigation"),
        ("search", "bottom-navigation"),
        ("material-detail", "bottom-navigation"),
        ("material-detail", "detail-hero-media"),
    }
