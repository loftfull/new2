import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
FRAME = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalMediaFrame.kt"
EXPECTATIONS = ROOT / "design/reference/measurement/saved-ui-tree.json"


def _function_body(source: str, signature: str, next_signature: str) -> str:
    start = source.index(signature)
    end = source.index(next_signature, start)
    return source[start:end]


def test_every_saved_expectation_selector_is_present_in_production_source():
    app = APP.read_text(encoding="utf-8")
    frame = FRAME.read_text(encoding="utf-8")
    combined = app + "\n" + frame
    contract = json.loads(EXPECTATIONS.read_text(encoding="utf-8"))
    tags = [item["selector"]["testTag"] for item in contract["uiTreeExpectations"]]

    assert "import androidx.compose.ui.platform.testTag" in app
    assert "import androidx.compose.ui.platform.testTag" in frame
    for tag in tags:
        assert f'.testTag("{tag}")' in combined, f"missing Saved production UI-tree tag: {tag}"


def test_saved_macro_tags_are_attached_to_the_intended_production_regions():
    source = APP.read_text(encoding="utf-8")

    saved_screen = _function_body(
        source,
        "private fun CanonicalSavedScreen",
        "private fun SavedFilterRow",
    )
    filter_row = _function_body(
        source,
        "private fun SavedFilterRow",
        "private fun SavedFilterChip",
    )
    result_toolbar = _function_body(
        source,
        "private fun SavedResultToolbar",
        "private fun SavedViewToggle",
    )
    saved_grid = _function_body(
        source,
        "private fun SavedGrid",
        "private fun SavedCard",
    )
    bottom_nav = _function_body(
        source,
        "private fun InspiraBottomNavigation",
        "private fun BottomNavigationGlyph",
    )

    assert '.testTag("saved-title-band")' in saved_screen
    assert '.testTag("saved-filter-chips-band")' in filter_row
    assert '.testTag("saved-result-sort-band")' in result_toolbar
    assert 'CanonicalMediaSurface.SAVED -> Modifier.testTag("saved-material-grid")' in saved_grid
    assert 'CanonicalMediaSurface.HOME -> Modifier.testTag("home-saved-grid")' in saved_grid
    assert '.testTag("bottom-navigation")' in bottom_nav


def test_saved_workspace_layout_authority_tag_is_owned_by_shared_exact_media_renderer():
    frame = FRAME.read_text(encoding="utf-8")
    assert '"saved_workspace" -> Modifier.testTag("saved-media-workspace")' in frame
    assert ".then(mediaEvidenceModifier)" in frame


def test_saved_only_macro_tags_do_not_leak_into_home_screen_body():
    source = APP.read_text(encoding="utf-8")
    home_screen = _function_body(
        source,
        "private fun CanonicalHomeScreen",
        "private fun CanonicalSavedScreen",
    )

    for tag in (
        "saved-title-band",
        "saved-filter-chips-band",
        "saved-result-sort-band",
        "saved-material-grid",
    ):
        assert f'.testTag("{tag}")' not in home_screen
