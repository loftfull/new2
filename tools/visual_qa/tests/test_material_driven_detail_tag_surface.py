from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
DETAIL = ROOT / "app/src/main/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"
TOKENS = ROOT / "app/src/main/java/com/inspira/app/ui/InspiraDesignTokens.kt"


def test_non_workspace_detail_uses_canonical_tag_pill_surface_without_changing_shared_token() -> None:
    detail = DETAIL.read_text(encoding="utf-8")
    tokens = TOKENS.read_text(encoding="utf-8")

    tags_start = detail.index("material.tags.forEach")
    tags_end = detail.index("material.authorComment?.let", tags_start)
    tags = detail[tags_start:tags_end]

    assert ".background(Color(0xFFF1F4FC), RoundedCornerShape(12.dp))" in tags
    assert ".padding(horizontal = 9.dp, vertical = 4.dp)" in tags
    assert "fontSize = 10.5.sp" in tags
    assert "color = InspiraColors.TextSecondary" in tags

    # Do not globally retune Home/Saved tag surfaces to fix Detail parity.
    assert "val TagSurface = Color(0xFFF2F5FD)" in tokens
