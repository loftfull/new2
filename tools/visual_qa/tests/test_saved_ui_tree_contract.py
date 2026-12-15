from pathlib import Path
import json
import pytest


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"


def _bounds(rect: dict) -> list[int]:
    height = rect.get("height")
    bottom = rect.get("bottomY", rect["y"] + height if height is not None else None)
    return [rect["x"], rect["y"], rect["x"] + rect["width"], bottom]


CONTRACTS = [
    (
        "saved",
        "saved-grid.json",
        "saved-ui-tree.json",
        {
            "saved-title-band": "titleBand",
            "saved-filter-chips-band": "filterChipsBand",
            "saved-result-sort-band": "resultSortBand",
            "saved-material-grid": "materialGrid",
            "bottom-navigation": "bottomNavigation",
        },
        {"saved-media-workspace"},
        # PR #29: the tagged Box is the first child of a card whose 0.5dp border
        # draws inward over the same uninset geometry, so the crop is not proven
        # to be the Compose layout box.
        "diagnostic",
    ),
    (
        "tags",
        "tags-library.json",
        "tags-ui-tree.json",
        {
            "tags-title-band": "titleBand",
            "tags-subtitle-band": "subtitleBand",
            "tags-search": "tagSearch",
            "tags-popular-heading": "popularHeading",
            "tags-popular-grid": "popularTagGrid",
            "tags-cluster-heading": "clusterHeading",
            "tags-cluster-grid": "clusterGrid",
            "tags-material-heading": "tagMaterialHeading",
            "tags-material-row": "tagMaterialRow",
            "bottom-navigation": "bottomNavigation",
        },
        set(),
        "layout",
    ),
    (
        "search",
        "search-results.json",
        "search-ui-tree.json",
        {
            "search-title-band": "titleBand",
            "search-query-field": "queryField",
            "search-recent-queries": "recentQueries",
            "search-segmented-filter": "segmentedFilter",
            "search-topic-section": "topicSection",
            "search-tag-section": "tagSection",
            "search-post-section": "postSection",
            "bottom-navigation": "bottomNavigation",
        },
        set(),
        "layout",
    ),
    (
        "material-detail",
        "material-detail.json",
        "material-detail-ui-tree.json",
        {
            "detail-top-bar": "topBar",
            "detail-carousel-dots": "carouselDots",
            "detail-title-band": "titleBand",
            "detail-metadata-cards": "metadataCards",
            "detail-tags-band": "tagsBand",
            "detail-author-comment": "authorComment",
            "detail-action-row": "actionRow",
            "detail-related-heading": "relatedHeading",
            "detail-related-grid": "relatedGrid",
            "bottom-navigation": "bottomNavigation",
        },
        {"detail-hero-media"},
        # The detail hero has no card border around it: the tagged node IS the
        # media box, which is why it remains the one screen-specific anchor.
        "layout",
    ),
]


@pytest.mark.parametrize(
    "screen_id,measurement_name,expectations_name,mapping,exact_ids,exact_bound_kind", CONTRACTS
)
def test_macro_coordinates_are_preserved_without_claiming_all_entries_are_layout_boxes(
    screen_id: str,
    measurement_name: str,
    expectations_name: str,
    mapping: dict[str, str],
    exact_ids: set[str],
    exact_bound_kind: str,
):
    """Macro rectangles stay traceable while exact-media authority stays separate."""
    measurement = json.loads((MEASUREMENT / measurement_name).read_text(encoding="utf-8"))
    expectations = json.loads((MEASUREMENT / expectations_name).read_text(encoding="utf-8"))
    expected_by_id = {item["id"]: item for item in expectations["uiTreeExpectations"]}

    assert expectations["screenId"] == screen_id
    assert set(expected_by_id) == set(mapping) | exact_ids
    for expectation_id, macro_key in mapping.items():
        expectation = expected_by_id[expectation_id]
        assert expectation["expectedBounds"] == _bounds(measurement["macroBoundsPx"][macro_key])
        assert expectation["selector"] == {"testTag": expectation_id}
        assert expectation["tolerancePx"] == 4

    for expectation_id in exact_ids:
        expectation = expected_by_id[expectation_id]
        evidence = expectation["measurementEvidence"]
        assert expectation["boundKind"] == exact_bound_kind
        assert evidence["implementationIndependent"] is True
        if exact_bound_kind == "layout":
            assert evidence["sourceType"] == "exact-canonical-media-frame"
            assert evidence["authorityScope"] == "screen-specific"
        else:
            # Demoted: the exact crop coordinates stay pinned by the bounds check
            # above, but the layout-authority claim was withdrawn.
            assert evidence["sourceType"] == "canonical-diagnostic-region"
            assert "authorityScope" not in evidence, (
                "a diagnostic bound must not carry an authority scope"
            )
