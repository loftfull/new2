from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"
BOOKMARK = ROOT / "app/src/main/java/com/inspira/app/ui/ProductBookmarkGlyph.kt"


def _top_bar(source: str) -> str:
    start = source.index("Row(", source.index("fun MaterialDrivenDetailContent"))
    end = source.index("Spacer(Modifier.height(8.dp))", start)
    return source[start:end]


def test_material_driven_detail_top_bar_uses_exact_canonical_canvas_chrome() -> None:
    """Non-workspace Detail must use the accepted Detail top-bar glyph geometry."""
    source = SOURCE.read_text(encoding="utf-8")
    top_bar = _top_bar(source)

    assert 'text = "‹"' not in top_bar
    assert 'text = "●"' not in top_bar
    assert "ProductBackGlyph(" in top_bar
    assert ".size(20.dp)" in top_bar
    assert "Spacer(Modifier.size(13.dp))" in top_bar
    assert "ProductBookmarkGlyph(" in top_bar
    assert "filled = true" in top_bar
    assert ".size(18.dp)" in top_bar
    assert "Spacer(Modifier.size(14.dp))" in top_bar
    assert "OverflowCanvasGlyph(" in top_bar
    assert ".size(22.dp)" in top_bar


def test_material_driven_detail_top_bar_keeps_title_and_no_fake_click_actions() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    top_bar = _top_bar(source)

    assert 'text = "Детали публикации"' in top_bar
    assert ".clickable" not in top_bar


def test_product_bookmark_glyph_supports_filled_detail_variant_without_changing_default() -> None:
    source = BOOKMARK.read_text(encoding="utf-8")

    assert "filled: Boolean = false" in source
    assert "if (filled) InspiraColors.Accent else" in source
    assert "if (filled)" in source
    assert "Fill" in source
    assert "Stroke(1.4.dp.toPx())" in source
