from __future__ import annotations

import json
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
MEASUREMENT = ROOT / "design/reference/measurement"

SECONDARY_CONTRACTS = (
    "tags-media-slices.json",
    "search-media-slices.json",
    "material-detail-media-slices.json",
)


def _source() -> str:
    return SOURCE.read_text(encoding="utf-8")


def _contract(name: str) -> dict:
    return json.loads((MEASUREMENT / name).read_text(encoding="utf-8"))


def _slice(contract_name: str, resource_name: str) -> dict:
    return next(
        item
        for item in _contract(contract_name)["slices"]
        if item["resourceName"] == resource_name
    )


def _dp_literal(px: int) -> str:
    """Return the canonical xhdpi source literal for an exact pixel dimension."""
    if px % 2 == 0:
        return f"{px // 2}.dp"
    return f"{px / 2:.1f}f.dp"


def _context(source: str, token: str, radius: int = 220) -> str:
    index = source.index(token)
    return source[max(0, index - radius) : index + len(token) + radius]


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def test_every_secondary_canonical_media_resource_is_referenced_by_production() -> None:
    """Persisting exact PNGs is not enough: production must actually render them."""
    source = _source()
    missing: list[str] = []
    for contract_name in SECONDARY_CONTRACTS:
        for item in _contract(contract_name)["slices"]:
            resource = item["resourceName"]
            if f"R.drawable.{resource}" not in source:
                missing.append(resource)
    assert not missing, f"canonical media persisted but not wired into production: {missing}"


def test_exact_secondary_media_path_is_lossless_and_badge_owned_by_crop() -> None:
    source = _source()
    assert "painterResource(drawableResId)" in source
    assert "ContentScale.FillBounds" in source
    assert "mediaColor: Color" not in source
    assert "Temporary deterministic media surface" not in source
    assert 'Text("1/4"' not in source

    # Exact crops already include their visible media-type badge pixels. The
    # reusable exact-media card paths must therefore contain no synthetic badge.
    for helper in ("ReferenceMiniCard", "ReferenceSearchPost", "ReferenceRelatedCard"):
        assert "GenericImageCanvasGlyph" not in _function_body(source, helper)


def test_tags_media_row_geometry_is_derived_from_locked_contract() -> None:
    source = _source()
    contract = _contract("tags-media-slices.json")
    slices = contract["slices"]
    first = slices[0]
    gap_px = slices[1]["xPx"] - (first["xPx"] + first["widthPx"])
    span_px = slices[-1]["xPx"] + slices[-1]["widthPx"] - first["xPx"]

    row = _context(source, '.testTag("tags-material-row")', radius=850)
    assert f"Arrangement.spacedBy({_dp_literal(gap_px)})" in row
    assert f".width({_dp_literal(span_px)})" in row

    for item in slices:
        resource = item["resourceName"]
        call = _context(source, f"R.drawable.{resource}", radius=190)
        assert _dp_literal(item["widthPx"]) in call
        assert _dp_literal(item["heightPx"]) in call


def test_search_media_uses_locked_native_geometry_without_invented_offset() -> None:
    source = _source()
    contract = _contract("search-media-slices.json")
    for item in contract["slices"]:
        call = _context(source, f"R.drawable.{item['resourceName']}", radius=210)
        assert _dp_literal(item["widthPx"]) in call
        assert _dp_literal(item["heightPx"]) in call

    body = _function_body(source, "ReferenceSearchPost")
    # The native crop is wider/taller than the old placeholder. Both the row
    # and image are driven by the same media height so the exact crop cannot be
    # silently clipped by the former 82/111dp row constants.
    assert body.count(".height(mediaHeight)") >= 2
    assert ".width(mediaWidth)" in body
    assert not re.search(r"\.offset\s*\(", body)


def test_material_detail_media_uses_corrected_locked_geometry() -> None:
    source = _source()
    contract = _contract("material-detail-media-slices.json")
    for item in contract["slices"]:
        context = _context(source, f"R.drawable.{item['resourceName']}", radius=260)
        assert _dp_literal(item["heightPx"]) in context

    hero = _slice("material-detail-media-slices.json", "detail_workspace_hero")
    assert hero["xPx"] == 28
    assert hero["yPx"] == 93
    assert hero["widthPx"] == 716
    assert hero["heightPx"] == 382
