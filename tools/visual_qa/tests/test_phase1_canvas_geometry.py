from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
PHASE1 = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"


def _source() -> str:
    return PHASE1.read_text(encoding="utf-8")


def test_search_canvas_boxes_keep_measured_geometry():
    source = _source()
    required = {
        "ChevronDownCanvasGlyph(modifier = Modifier.size(8.dp))": "Search sort chevron must remain in its 8dp measured box",
        "ListAddCanvasGlyph(modifier = Modifier.size(12.dp))": "Search list-add control must remain 12dp",
        "CloseCanvasGlyph(modifier = Modifier.size(19.dp))": "Search query close control must remain 19dp",
        "HistoryCanvasGlyph(modifier = Modifier.size(11.dp))": "Recent-query history glyph must remain 11dp",
        "OverflowCanvasGlyph(modifier = Modifier.align(Alignment.Bottom).padding(7.dp).size(15.dp))": "Search result overflow must keep its 15dp box and existing placement",
        "AuthorCommentCanvasGlyph(modifier = Modifier.size(9.dp))": "Search result author-comment indicator must remain 9dp",
    }
    missing = {token: reason for token, reason in required.items() if token not in source}
    assert not missing, f"Search deterministic Canvas geometry drifted: {missing}"


def test_material_detail_canvas_boxes_keep_measured_geometry():
    source = _source()
    required = {
        "OverflowCanvasGlyph(modifier = Modifier.size(22.dp))": "Material Detail top overflow must remain 22dp",
        "ReferenceMetadataGlyph.TOPIC -> TopicDotCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))": "topic metadata glyph must remain 19dp",
        "ReferenceMetadataGlyph.INSTAGRAM -> InstagramCameraCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))": "Instagram metadata glyph must remain 19dp",
        "ReferenceMetadataGlyph.IMAGE -> GenericImageCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))": "format metadata glyph must remain 19dp",
        "AuthorCommentCanvasGlyph(modifier = Modifier.size(18.dp))": "Material Detail author-comment icon must remain 18dp",
        "ChevronRightCanvasGlyph(color = InspiraColors.TextSecondary, modifier = Modifier.size(22.dp))": "Material Detail comment disclosure must remain 22dp",
        "ReferenceActionGlyph.OCR -> OcrCanvasGlyph(modifier = Modifier.size(18.dp))": "OCR action glyph must remain 18dp",
        "ReferenceActionGlyph.NOTE -> NoteCanvasGlyph(modifier = Modifier.size(18.dp))": "note action glyph must remain 18dp",
        "ReferenceActionGlyph.TOPIC -> TopicMoveCanvasGlyph(modifier = Modifier.size(18.dp))": "move-to-topic action glyph must remain 18dp",
        "ReferenceActionGlyph.SHARE -> ShareCanvasGlyph(modifier = Modifier.size(18.dp))": "share action glyph must remain 18dp",
    }
    missing = {token: reason for token, reason in required.items() if token not in source}
    assert not missing, f"Material Detail deterministic Canvas geometry drifted: {missing}"


def test_auxiliary_card_canvas_boxes_keep_existing_layout_geometry():
    # Exact canonical mini/search/related media crops already own their media-type
    # badge pixels, so a synthetic 10dp GenericImageCanvasGlyph would double-draw
    # the badge. test_secondary_media_production_wiring.py separately guards that
    # these exact-media helpers keep the synthetic badge absent.
    source = _source()
    required = {
        "ChevronRightCanvasGlyph(modifier = Modifier.size(20.dp))": "cluster-card disclosure must remain 20dp",
        "OcrCanvasGlyph(color = InspiraColors.TextSecondary, modifier = Modifier.size(10.dp))": "cluster-card count glyph must remain 10dp",
        "SavedHeartCanvasGlyph(modifier = Modifier.size(9.dp))": "mini/related saved-state glyph must remain 9dp",
        "ChevronRightCanvasGlyph(modifier = Modifier.size(22.dp))": "topic-result disclosure must remain 22dp",
        "OverflowCanvasGlyph(modifier = Modifier.size(9.dp))": "related-card overflow must remain 9dp",
    }
    missing = {token: reason for token, reason in required.items() if token not in source}
    assert not missing, f"Auxiliary card Canvas geometry drifted: {missing}"


def test_geometry_guard_does_not_reintroduce_font_icon_standins():
    source = _source()
    forbidden = ["×", "⌄", "≡+", "⋮", "●", "◎", "▣", "◉", "›", "▧", "▤", "◇", "⌯", "♥", "◷"]
    found = [glyph for glyph in forbidden if glyph in source]
    assert not found, f"font-dependent Phase-1 icon stand-ins returned while geometry was locked: {found}"
