from pathlib import Path
import json


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"


def _bounds(rect: dict) -> list[int]:
    height = rect.get("height")
    bottom = rect.get("bottomY", rect["y"] + height if height is not None else None)
    return [rect["x"], rect["y"], rect["x"] + rect["width"], bottom]


def test_topics_contract_keeps_macro_regions_diagnostic_and_exact_media_authoritative():
    measurement = json.loads((MEASUREMENT / "topics-home.json").read_text(encoding="utf-8"))
    slices = json.loads((MEASUREMENT / "topics-media-slices.json").read_text(encoding="utf-8"))
    expectations = json.loads((MEASUREMENT / "topics-home-ui-tree.json").read_text(encoding="utf-8"))
    expected_by_id = {item["id"]: item for item in expectations["uiTreeExpectations"]}

    macro_mapping = {
        "home-share-banner": "shareBanner",
        "home-topic-grid": "topicGrid",
        "home-saved-grid": "savedGrid",
        "bottom-navigation": "bottomNavigation",
    }
    assert set(expected_by_id) == set(macro_mapping) | {"home-media-workspace"}

    for expectation_id, macro_key in macro_mapping.items():
        expectation = expected_by_id[expectation_id]
        assert expectation["expectedBounds"] == _bounds(measurement["macroBoundsPx"][macro_key])
        assert expectation["selector"] == {"testTag": expectation_id}
        assert expectation["tolerancePx"] == 4
        if expectation_id == "bottom-navigation":
            assert expectation["boundKind"] == "layout"
            assert expectation["measurementEvidence"]["authorityScope"] == "shared-cross-screen"
        else:
            assert expectation["boundKind"] == "diagnostic"

    workspace = next(item for item in slices["slices"] if item["resourceName"] == "home_workspace")
    exact = expected_by_id["home-media-workspace"]
    assert exact["expectedBounds"] == [
        workspace["xPx"],
        workspace["yPx"],
        workspace["xPx"] + workspace["widthPx"],
        workspace["yPx"] + workspace["heightPx"],
    ]
    # PR #29 demoted this anchor. The exact crop proves the visible photographic
    # region, but the tagged CanonicalMediaFrame Box is the first child of a card
    # whose 0.5dp border draws inward over that same uninset geometry, so the crop
    # rectangle is not proven to be the Compose layout box. The coordinates stay
    # pinned above - only the authority claim was withdrawn.
    assert exact["boundKind"] == "diagnostic"
    assert exact["measurementEvidence"]["sourceType"] == "canonical-diagnostic-region"
    assert "authorityScope" not in exact["measurementEvidence"], (
        "a diagnostic bound must not carry an authority scope"
    )
    assert "border" in exact["measurementEvidence"]["method"], (
        "the demotion reason - card border over uninset child geometry - must stay recorded"
    )
