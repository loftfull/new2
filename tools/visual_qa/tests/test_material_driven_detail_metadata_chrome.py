from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def test_material_driven_detail_metadata_uses_canonical_compact_icon_cards() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    body = _function_body(source, "DetailMetadataCell")

    assert "icon: MaterialDrivenMetadataIcon" in body
    assert "Row(" in body
    assert ".height(40.dp)" in body
    assert ".clip(RoundedCornerShape(9.dp))" in body
    assert ".border(0.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))" in body
    assert ".padding(horizontal = 9.dp)" in body
    assert "verticalAlignment = Alignment.CenterVertically" in body
    assert "modifier = Modifier.size(19.dp)" in body
    assert "fontSize = 9.5.sp" in body
    assert "fontSize = 10.5.sp" in body


def test_metadata_cards_use_truthful_deterministic_glyphs() -> None:
    source = SOURCE.read_text(encoding="utf-8")

    assert "enum class MaterialDrivenMetadataIcon" in source
    assert "MaterialDrivenMetadataIcon.TOPIC" in source
    assert "MaterialDrivenMetadataIcon.INSTAGRAM" in source
    assert "MaterialDrivenMetadataIcon.IMAGE" in source
    assert "MaterialDrivenMetadataIcon.VIDEO" in source
    assert "TopicDotCanvasGlyph(" in source
    assert "InstagramCameraCanvasGlyph(" in source
    assert "GenericImageCanvasGlyph(" in source
    assert "MediaTypeCanvasGlyph(" in source
    assert "Color(0xFFE73570)" in source


def test_metadata_call_sites_keep_three_equal_weight_cells() -> None:
    source = SOURCE.read_text(encoding="utf-8")

    assert "val formatIcon = if (material.kind == MaterialKind.VIDEO)" in source
    assert "MaterialDrivenMetadataIcon.VIDEO" in source
    assert "MaterialDrivenMetadataIcon.IMAGE" in source
    assert "DetailMetadataCell(MaterialDrivenMetadataIcon.TOPIC, \"Тема:\", topic, Modifier.weight(1f))" in source
    assert "DetailMetadataCell(MaterialDrivenMetadataIcon.INSTAGRAM, \"Источник:\", \"Instagram\", Modifier.weight(1f))" in source
    assert "DetailMetadataCell(formatIcon, \"Формат:\", format, Modifier.weight(1f))" in source
