import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
FRAME = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalMediaFrame.kt"
REMAINING = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
MEASUREMENTS = ROOT / "design/reference/measurement"


def _contract_tags(name: str) -> list[str]:
    contract = json.loads((MEASUREMENTS / name).read_text(encoding="utf-8"))
    return [item["selector"]["testTag"] for item in contract["uiTreeExpectations"]]


def _body(source: str, start_marker: str, end_marker: str) -> str:
    start = source.index(start_marker)
    end = source.index(end_marker, start)
    return source[start:end]


def test_non_home_phase1_expectation_selectors_are_wired_in_production_sources():
    app = APP.read_text(encoding="utf-8")
    frame = FRAME.read_text(encoding="utf-8")
    remaining = REMAINING.read_text(encoding="utf-8")
    combined = app + "\n" + frame + "\n" + remaining

    assert "import androidx.compose.ui.platform.testTag" in remaining
    assert "import androidx.compose.ui.platform.testTag" in frame
    for contract_name in (
        "saved-ui-tree.json",
        "tags-ui-tree.json",
        "search-ui-tree.json",
        "material-detail-ui-tree.json",
    ):
        for tag in _contract_tags(contract_name):
            assert f'.testTag("{tag}")' in combined, f"missing production UI-tree tag: {tag}"


def test_tags_contract_tags_are_scoped_to_tags_screen():
    source = REMAINING.read_text(encoding="utf-8")
    body = _body(source, "fun CanonicalTagsScreenContent", "fun CanonicalSearchScreenContent")
    for tag in _contract_tags("tags-ui-tree.json"):
        if tag != "bottom-navigation":
            assert f'.testTag("{tag}")' in body


def test_search_contract_tags_are_scoped_to_search_screen():
    source = REMAINING.read_text(encoding="utf-8")
    body = _body(source, "fun CanonicalSearchScreenContent", "fun CanonicalMaterialDetailScreenContent")
    for tag in _contract_tags("search-ui-tree.json"):
        if tag != "bottom-navigation":
            assert f'.testTag("{tag}")' in body


def test_material_detail_contract_tags_are_scoped_to_detail_screen():
    source = REMAINING.read_text(encoding="utf-8")
    body = _body(source, "fun CanonicalMaterialDetailScreenContent", "private fun ReferenceSearchField")
    for tag in _contract_tags("material-detail-ui-tree.json"):
        if tag != "bottom-navigation":
            assert f'.testTag("{tag}")' in body


def test_saved_exact_media_tag_is_owned_by_shared_media_renderer():
    frame = FRAME.read_text(encoding="utf-8")
    assert '"saved_workspace" -> Modifier.testTag("saved-media-workspace")' in frame


def test_shared_bottom_navigation_tag_remains_owned_by_production_app_shell():
    app = APP.read_text(encoding="utf-8")
    nav = _body(app, "private fun InspiraBottomNavigation", "private fun BottomNavigationGlyph")
    assert '.testTag("bottom-navigation")' in nav
