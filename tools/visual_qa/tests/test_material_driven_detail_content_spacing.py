from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/test/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"


def _between(source: str, start_marker: str, end_marker: str) -> str:
    start = source.index(start_marker)
    end = source.index(end_marker, start + len(start_marker))
    return source[start:end]


def test_title_to_metadata_spacing_matches_accepted_detail_reference() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    interval = _between(
        source,
        "text = material.title",
        "DetailMetadataCell(MaterialDrivenMetadataIcon.TOPIC",
    )

    assert "Spacer(Modifier.height(7.dp))" in interval
    assert interval.count("Spacer(Modifier.height(") == 1


def test_metadata_to_tags_spacing_matches_accepted_detail_reference() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    interval = _between(
        source,
        'DetailMetadataCell(formatIcon, "Формат:", format, Modifier.weight(1f))',
        "material.tags.forEach",
    )

    assert "Spacer(Modifier.height(7.dp))" in interval
    assert interval.count("Spacer(Modifier.height(") == 1
