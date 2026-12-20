from __future__ import annotations

import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
MEASUREMENT = ROOT / "design/reference/measurement"


def _load(name: str) -> dict:
    return json.loads((MEASUREMENT / name).read_text(encoding="utf-8"))


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def _dp_literal(px: int) -> str:
    value = px / 2.0
    return f"{int(value)}.dp" if value.is_integer() else f"{value:.1f}f.dp"


def test_saved_root_exposes_the_exact_grid_width_without_moving_header_bands() -> None:
    """Saved is the one P0 screen whose material grid is wider than its headers.

    The canonical header bands are x=28..744 while the material grid is
    x=24..745. The Saved screen therefore needs a wider root content lane for
    the grid plus a local inset for header controls; changing the shared Home
    inset would be a regression.
    """
    source = SOURCE.read_text(encoding="utf-8")
    contract = _load("saved-grid.json")["macroBoundsPx"]
    root_width_px = _load("capture-profile.json")["robolectric"]["expectedContentWidthPx"]

    grid = contract["materialGrid"]
    grid_left = grid["x"]
    grid_right = grid["x"] + grid["width"]
    title = contract["titleBand"]
    title_left = title["x"]
    title_right = title["x"] + title["width"]

    assert (grid_left, grid_right) == (24, 745)
    assert (title_left, title_right) == (28, 744)

    saved = _function_body(source, "CanonicalSavedScreen")
    assert f"start = {_dp_literal(grid_left)}" in saved
    assert f"end = {_dp_literal(root_width_px - grid_right)}" in saved
    assert "SavedHeaderBand" in saved

    # Header-band local insets are the exact delta between the two canonical
    # lanes: +2dp from grid start and +0.5dp before the grid's right edge.
    helper = _function_body(source, "SavedHeaderBand")
    assert f"start = {_dp_literal(title_left - grid_left)}" in helper
    assert f"end = {_dp_literal(grid_right - title_right)}" in helper


def test_saved_grid_horizontal_gap_is_derived_from_exact_media_slices() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    slices = _load("saved-media-slices.json")["slices"]
    top = [item for item in slices if item["yPx"] == min(s["yPx"] for s in slices)]
    top = sorted(top, key=lambda item: item["xPx"])
    gap_px = top[1]["xPx"] - (top[0]["xPx"] + top[0]["widthPx"])

    assert gap_px == 20
    grid = _function_body(source, "SavedGrid")
    assert "CanonicalMediaSurface.SAVED -> 10.dp" in grid
    assert "CanonicalMediaSurface.HOME -> InspiraSpacing.CardGap" in grid
    assert "horizontalArrangement = Arrangement.spacedBy(horizontalGap)" in grid


def test_home_geometry_tokens_are_not_changed_to_fix_saved() -> None:
    tokens = (ROOT / "app/src/test/java/com/inspira/app/ui/InspiraDesignTokens.kt").read_text(encoding="utf-8")
    assert "val ScreenHorizontal = 14.dp" in tokens
    assert "val CardGap = 5.dp" in tokens
