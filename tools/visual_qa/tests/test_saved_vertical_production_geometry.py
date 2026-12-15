from __future__ import annotations

import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/InspiraApp.kt"
MEASUREMENT = ROOT / "design/reference/measurement/saved-grid.json"
XHDPI = 2.0
CONTROL_HEIGHT_DP = 28.0


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def _dp_literal(value: float) -> str:
    return f"{int(value)}.dp" if value.is_integer() else f"{value:.1f}f.dp"


def _between(source: str, start_marker: str, end_marker: str) -> str:
    start = source.index(start_marker)
    end = source.index(end_marker, start + len(start_marker))
    return source[start:end]


def test_saved_fixed_control_bands_use_the_measured_vertical_intervals() -> None:
    """Keep Saved's fixed-height lower header stack aligned to the canonical grid.

    This intentionally starts at filterChipsBand rather than titleBand. The title
    row contains font-driven intrinsic height, so its interval is reserved for
    the first real ACTUAL/UI-tree. By contrast, the filter controls and result
    toolbar are both pinned to 28dp by production primitives, making the two
    lower intervals independently provable from the measured xhdpi contract.

    The source assertion deliberately follows composable call order instead of
    requiring the obsolete zero-argument forms SavedFilterRow()/
    SavedResultToolbar(). Their interactive parameters are product behavior and
    must not invalidate this geometry-only contract.
    """
    source = SOURCE.read_text(encoding="utf-8")
    bounds = json.loads(MEASUREMENT.read_text(encoding="utf-8"))["macroBoundsPx"]

    filter_top_px = bounds["filterChipsBand"]["y"]
    result_top_px = bounds["resultSortBand"]["y"]
    grid_top_px = bounds["materialGrid"]["y"]

    filter_to_result_dp = (result_top_px - filter_top_px) / XHDPI
    result_to_grid_dp = (grid_top_px - result_top_px) / XHDPI
    filter_to_grid_dp = (grid_top_px - filter_top_px) / XHDPI

    assert (filter_to_result_dp, result_to_grid_dp, filter_to_grid_dp) == (37.0, 33.0, 70.0)

    filter_to_result_spacer_dp = filter_to_result_dp - CONTROL_HEIGHT_DP
    result_to_grid_spacer_dp = result_to_grid_dp - CONTROL_HEIGHT_DP
    assert (filter_to_result_spacer_dp, result_to_grid_spacer_dp) == (9.0, 5.0)
    assert CONTROL_HEIGHT_DP + filter_to_result_spacer_dp + CONTROL_HEIGHT_DP + result_to_grid_spacer_dp == filter_to_grid_dp

    saved = _function_body(source, "CanonicalSavedScreen")
    filter_to_result = _between(saved, "SavedFilterRow(", "SavedResultToolbar(")
    result_to_grid = _between(saved, "SavedResultToolbar(", "SavedGrid(")

    assert f"Spacer(Modifier.height({_dp_literal(filter_to_result_spacer_dp)}))" in filter_to_result
    assert f"Spacer(Modifier.height({_dp_literal(result_to_grid_spacer_dp)}))" in result_to_grid

    # There must be no extra fixed-height vertical spacer inserted between the
    # two canonical control bands or between the toolbar and material grid.
    assert filter_to_result.count("Spacer(Modifier.height(") == 1
    assert result_to_grid.count("Spacer(Modifier.height(") == 1

    # Pin the premise that makes the relative interval proof deterministic.
    filter_chip = _function_body(source, "SavedFilterChip")
    result_toolbar = _function_body(source, "SavedResultToolbar")
    view_toggle = _function_body(source, "SavedViewToggle")
    assert ".height(28.dp)" in filter_chip
    assert ".height(28.dp)" in result_toolbar
    assert ".size(28.dp)" in view_toggle


def test_saved_title_to_filter_spacing_remains_unmodified_until_runtime_evidence() -> None:
    """Do not infer the font-driven title-band height before a real UI tree exists."""
    source = SOURCE.read_text(encoding="utf-8")
    saved = _function_body(source, "CanonicalSavedScreen")

    title_to_filter = _between(saved, '.testTag("saved-title-band")', "SavedFilterRow(")
    assert "Spacer(Modifier.height(13.dp))" in title_to_filter
    assert title_to_filter.count("Spacer(Modifier.height(") == 1
