from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SEARCH = ROOT / "app/src/main/java/com/inspira/app/ui/ProductSearchScreenContent.kt"
CANONICAL = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
TOKENS = ROOT / "app/src/main/java/com/inspira/app/ui/InspiraDesignTokens.kt"


def _product_material_result(source: str) -> str:
    start = source.index("private fun ProductMaterialResult(")
    end = source.find("\n@Composable", start + 1)
    return source[start:] if end == -1 else source[start:end]


def _reference_tiny_pill(source: str) -> str:
    start = source.index("private fun ReferenceTinyPill(")
    end = source.find("\n@Composable", start + 1)
    return source[start:] if end == -1 else source[start:end]


def test_search_post_tag_pills_match_reference_tiny_pill_tokens() -> None:
    canonical = _reference_tiny_pill(CANONICAL.read_text(encoding="utf-8"))
    assert "fontSize = 8.5.sp" in canonical
    assert ".background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp))" in canonical
    assert ".padding(horizontal = 4.dp, vertical = 2.dp)" in canonical

    body = _product_material_result(SEARCH.read_text(encoding="utf-8"))
    start = body.index("material.tags.take(3).forEach { tag ->")
    end = body.index("Spacer(Modifier.height(4.dp))", start)
    tag_block = body[start:end]
    assert "fontSize = 8.5.sp" in tag_block
    assert ".background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp))" in tag_block
    assert ".padding(horizontal = 4.dp, vertical = 2.dp)" in tag_block


def test_search_post_tag_fix_does_not_mutate_shared_tag_surface() -> None:
    tokens = TOKENS.read_text(encoding="utf-8")
    assert "val TagSurface = Color(0xFFF2F5FD)" in tokens
