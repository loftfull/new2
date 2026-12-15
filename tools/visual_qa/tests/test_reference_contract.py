import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]

P0_MEASUREMENTS = {
    "topics": "topics-home.json",
    "saved": "saved-grid.json",
    "tags": "tags-library.json",
    "search": "search-results.json",
    "material-detail": "material-detail.json",
}

DERIVED_REFERENCE_SHA256 = {
    "topics": "1d3437a053380d0cd18876e10d5e9d3eb8a72a0096e97f62ae0f23df87ba5118",
    "saved": "9e73bf01919c283ff8fe09cf3b24426ea22d29437c8195d0d24163a797971e89",
    "tags": "10226bf374b49e6de6b214403e9a2a7f502a69777997b34a575d701050bae649",
    "search": "be611493d56c1084b1c56ef904756266fe9dcff69d7848c6048f29d8d701b4df",
    "material-detail": "5990b5c7fd2240b3403813d76377d2661f1fef3b8440e7ebf40a3d0e30bfa59c",
}

EXPECTED_CROP = {"xPx": 87, "yPx": 100, "widthPx": 768, "heightPx": 1480}
EXPECTED_QUALIFIERS = "w384dp-h740dp-xhdpi"


def _load(relative: str):
    return json.loads((ROOT / relative).read_text(encoding="utf-8"))


def test_phase1_measurements_are_pinned_to_immutable_canonical_manifest():
    manifest = _load("design/reference/canonical-reference-manifest.json")
    canonical_by_id = {item["screenId"]: item for item in manifest["references"]}

    for screen_id, measurement_file in P0_MEASUREMENTS.items():
        measurement = _load(f"design/reference/measurement/{measurement_file}")
        canonical = canonical_by_id[screen_id]

        assert measurement["screenId"] == screen_id
        assert measurement["source"]["fileName"] == canonical["fileName"]
        assert measurement["source"]["sha256"] == canonical["sha256"]
        assert measurement["source"]["widthPx"] == canonical["widthPx"]
        assert measurement["source"]["heightPx"] == canonical["heightPx"]
        assert measurement["derivedReferenceSha256"] == DERIVED_REFERENCE_SHA256[screen_id]
        assert canonical["immutable"] is True


def test_phase1_crops_match_the_locked_robolectric_capture_profile():
    for measurement_file in P0_MEASUREMENTS.values():
        measurement = _load(f"design/reference/measurement/{measurement_file}")
        profile = measurement["lockedRobolectricProfile"]

        assert measurement["crop"] == EXPECTED_CROP
        assert profile["expectedRootWidthPx"] == EXPECTED_CROP["widthPx"]
        assert profile["expectedRootHeightPx"] == EXPECTED_CROP["heightPx"]
        assert profile["qualifiers"] == EXPECTED_QUALIFIERS
        assert profile["sdk"] == 35
        assert measurement["masks"] == []


def test_phase1_measurements_protect_the_canonical_bottom_navigation_band():
    for measurement_file in P0_MEASUREMENTS.values():
        measurement = _load(f"design/reference/measurement/{measurement_file}")
        bottom_nav = measurement["macroBoundsPx"]["bottomNavigation"]

        assert bottom_nav == {"x": 0, "y": 1392, "width": 768, "height": 88}


def _assert_media_slice_contract(screen_id: str, contract_file: str, expected_ids: list[str]):
    manifest = _load("design/reference/canonical-reference-manifest.json")
    slices = _load(f"design/reference/measurement/{contract_file}")
    canonical = next(item for item in manifest["references"] if item["screenId"] == screen_id)

    assert slices["screenId"] == screen_id
    assert slices["sourceReference"]["fileName"] == canonical["fileName"]
    assert slices["sourceReference"]["sha256"] == canonical["sha256"]
    assert slices["sourceReference"]["appCrop"] == EXPECTED_CROP
    assert [item["materialId"] for item in slices["slices"]] == expected_ids
    assert len({item["derivedPngSha256"] for item in slices["slices"]}) == len(expected_ids)

    for item in slices["slices"]:
        assert item["xPx"] >= 0
        assert item["yPx"] >= 0
        assert item["widthPx"] > 0
        assert item["heightPx"] > 0
        assert item["xPx"] + item["widthPx"] <= EXPECTED_CROP["widthPx"]
        assert item["yPx"] + item["heightPx"] <= EXPECTED_CROP["heightPx"]


def test_home_media_slices_are_pinned_to_the_topics_reference_and_crop():
    _assert_media_slice_contract(
        "topics",
        "topics-media-slices.json",
        ["workspace", "good-design", "morning", "mountains", "small-steps", "sketches"],
    )


def test_saved_media_slices_are_pinned_to_the_saved_reference_and_crop():
    _assert_media_slice_contract(
        "saved",
        "saved-media-slices.json",
        ["workspace", "good-design", "morning-coffee", "mountains", "sketches", "pasta"],
    )
