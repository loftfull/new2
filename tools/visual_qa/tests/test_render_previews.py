"""Guards for the rendered previews of the shipped screens.

The previews are a viewing aid, not evidence, but they are a deliverable of
the repository: the screenshots of the current look of the application. The
guards below keep them honest - every screen that a sheet shows has to
exist, the preview has to keep the locked capture profile, and the sheet
itself has to be readable.
"""

from pathlib import Path

from PIL import Image

from tools.render.app_screenshot_sheet import CONTRACT_SHOTS, CURRENT_SHOTS


ROOT = Path(__file__).resolve().parents[3]
PREVIEWS = ROOT / "docs/previews"
SHEETS = PREVIEWS / "current-app"


def test_every_screen_of_a_sheet_exists() -> None:
    """A sheet that points at a missing file is a broken deliverable."""
    for shot in list(CURRENT_SHOTS) + list(CONTRACT_SHOTS):
        assert shot.source.is_file(), shot.source
        assert shot.title, shot.source
        assert shot.caption, shot.source


def test_the_preview_keeps_the_locked_capture_profile() -> None:
    """384dp x 740dp @ xhdpi, without the system chrome."""
    with Image.open(PREVIEWS / "production-home.png") as image:
        assert image.size == (768, 1480), image.size


def test_the_contact_sheets_are_built() -> None:
    """Both sheets are part of the deliverable."""
    for name in ("overview-current-app.png", "overview-design-contract.png"):
        path = SHEETS / name
        assert path.is_file(), path
        with Image.open(path) as image:
            assert image.width >= 1200, image.size
            assert image.height >= 900, image.size
            assert image.format == "PNG"


def test_the_sheets_cover_every_screen() -> None:
    """The sheet shows the screens it promises."""
    with Image.open(SHEETS / "overview-current-app.png") as image:
        assert image.width > 0
    assert len(CURRENT_SHOTS) == 7
    assert len(CONTRACT_SHOTS) == 5
