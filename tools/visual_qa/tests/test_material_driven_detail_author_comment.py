from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def test_author_comment_uses_canonical_noninteractive_shell() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    body = _function_body(source, "MaterialDrivenAuthorComment")

    assert "Row(" in body
    assert ".fillMaxWidth()" in body
    assert ".background(Color(0xFFF0F3FF), RoundedCornerShape(10.dp))" in body
    assert ".padding(12.dp)" in body
    assert "verticalAlignment = Alignment.Top" in body
    assert "AuthorCommentCanvasGlyph(modifier = Modifier.size(18.dp))" in body
    assert "Column(Modifier.padding(start = 9.dp).weight(1f))" in body
    assert 'text = "Комментарий автора"' in body
    assert "fontSize = 13.sp" in body
    assert "fontWeight = FontWeight.SemiBold" in body
    assert "Spacer(Modifier.height(3.dp))" in body
    assert "fontSize = 11.5.sp" in body
    assert "lineHeight = 14.sp" in body
    assert "ChevronRightCanvasGlyph(" in body
    assert "color = InspiraColors.TextSecondary" in body
    assert "modifier = Modifier.size(22.dp)" in body
    assert ".clickable" not in body


def test_material_driven_detail_calls_author_comment_helper_only_when_comment_exists() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    detail_start = source.index("fun MaterialDrivenDetailContent(")
    helper_start = source.index("private fun MaterialDrivenAuthorComment(")
    detail = source[detail_start:helper_start]

    assert "material.authorComment?.let { comment ->" in detail
    comment_block = detail.split("material.authorComment?.let { comment ->", 1)[1].split("}", 1)[0]
    assert "Spacer(Modifier.height(8.dp))" in comment_block
    assert "MaterialDrivenAuthorComment(comment)" in comment_block
    assert "AuthorCommentCanvasGlyph" not in detail
    assert "ChevronRightCanvasGlyph" not in detail
