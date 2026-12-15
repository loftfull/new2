from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SEARCH = ROOT / "app/src/main/java/com/inspira/app/ui/ProductSearchScreenContent.kt"
CHROME = ROOT / "app/src/main/java/com/inspira/app/ui/SearchPostCanonicalChrome.kt"
CANONICAL = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"


def _function(source: str, marker: str) -> str:
    start = source.index(marker)
    end = source.find("\n@Composable", start + len(marker))
    return source[start:] if end == -1 else source[start:end]


def test_reference_search_post_owns_exact_vertical_shell() -> None:
    source = CANONICAL.read_text(encoding="utf-8")
    body = _function(source, "private fun ReferenceSearchPost(")

    assert ".height(mediaHeight)" in body
    assert "Column(Modifier.padding(7.dp).weight(1f))" in body
    assert "Spacer(Modifier.weight(1f))" in body
    assert "Spacer(Modifier.height(3.dp))" not in body
    assert "Spacer(Modifier.height(5.dp))" not in body
    assert "OverflowCanvasGlyph(" in body
    assert ".align(Alignment.Bottom)" in body
    assert ".padding(7.dp).size(15.dp)" in body


def test_product_search_matches_exact_shell_only_when_search_contract_exists() -> None:
    source = SEARCH.read_text(encoding="utf-8")
    body = _function(source, "private fun ProductMaterialResult(")

    assert "val canonicalSearchRowHeight = SearchCanonicalMediaContract.slice(material.id.value)?.let { slice ->" in body
    assert "spec.mediaWidth / slice.aspectRatio" in body
    assert "if (canonicalSearchRowHeight != null) Modifier.height(canonicalSearchRowHeight) else Modifier" in body

    title_pos = body.index("SearchPostCanonicalTitleRow(material.title)")
    meta_pos = body.index('text = if (material.kind == MaterialKind.VIDEO) "Видео · Instagram" else "Фото · Instagram"')
    assert "Spacer(Modifier.height(3.dp))" not in body[title_pos:meta_pos]

    tags_pos = body.index("material.tags.take(3).forEach { tag ->")
    pre_tags = body[meta_pos:tags_pos]
    assert "Spacer(Modifier.height(5.dp))" not in pre_tags

    assert "if (canonicalSearchRowHeight != null) {" in body
    assert "Spacer(Modifier.weight(1f))" in body
    assert "Spacer(Modifier.height(4.dp))" in body, "fallback materials must retain bounded fixed spacing"
    assert "SearchPostCanonicalSavedFooter(material.title)" in body
    assert "SearchPostCanonicalOverflow(material.title)" in body


def test_saved_footer_no_longer_owns_overflow_and_overflow_is_bottom_aligned() -> None:
    source = CHROME.read_text(encoding="utf-8")
    footer = _function(source, "internal fun SearchPostCanonicalSavedFooter(")
    overflow = _function(source, "internal fun RowScope.SearchPostCanonicalOverflow(")

    assert "SavedHeartCanvasGlyph(" in footer
    assert 'text = "Сохранено"' in footer
    assert "OverflowCanvasGlyph(" not in footer
    assert "Spacer(Modifier.weight(1f))" not in footer
    assert ".fillMaxWidth()" not in footer

    assert "OverflowCanvasGlyph(" in overflow
    assert ".align(Alignment.Bottom)" in overflow
    assert ".padding(7.dp)" in overflow
    assert ".size(spec.overflowSize)" in overflow
    assert 'contentDescription = "Меню результата: $title"' in overflow
