from pathlib import Path
import json


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/main/java/com/inspira/app/ui/InspiraApp.kt"
FRAME = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalMediaFrame.kt"
EXPECTATIONS = ROOT / "design/reference/measurement/topics-home-ui-tree.json"


def test_home_geometry_tags_exist_in_production_compose_sources():
    app = APP.read_text(encoding="utf-8")
    frame = FRAME.read_text(encoding="utf-8")
    combined = app + "\n" + frame
    expected = json.loads(EXPECTATIONS.read_text(encoding="utf-8"))
    tags = [item["selector"]["testTag"] for item in expected["uiTreeExpectations"]]

    assert "import androidx.compose.ui.platform.testTag" in app
    assert "import androidx.compose.ui.platform.testTag" in frame
    for tag in tags:
        assert f'.testTag("{tag}")' in combined, f"missing production UI-tree tag: {tag}"


def test_home_saved_grid_tag_is_scoped_to_home_surface():
    """Home and Saved must carry distinct grid tags, bound per surface."""
    source = APP.read_text(encoding="utf-8")
    normalized = " ".join(source.split())

    assert 'CanonicalMediaSurface.HOME -> Modifier.testTag("home-saved-grid")' in normalized
    assert 'CanonicalMediaSurface.SAVED -> Modifier.testTag("saved-material-grid")' in normalized
    assert '.testTag("home-saved-grid")' in source
    assert '.testTag("saved-material-grid")' in source
    assert source.count('.testTag("home-saved-grid")') == 1
    assert source.count('.testTag("saved-material-grid")') == 1


def test_home_workspace_layout_authority_tag_is_owned_by_shared_exact_media_renderer():
    frame = FRAME.read_text(encoding="utf-8")
    assert '"home_workspace" -> Modifier.testTag("home-media-workspace")' in frame
    assert ".then(mediaEvidenceModifier)" in frame
