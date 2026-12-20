from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
PHASE1 = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
MEDIA_FRAME = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalMediaFrame.kt"


def _source() -> str:
    return APP.read_text(encoding="utf-8")


def _phase1_source() -> str:
    return PHASE1.read_text(encoding="utf-8")


def _media_frame_source() -> str:
    return MEDIA_FRAME.read_text(encoding="utf-8")


def _normalized(source: str) -> str:
    """Strip all whitespace so geometry guards survive reformatting.

    These guards exist to lock *geometry and wiring*, not source formatting.
    Matching raw substrings made them fail on pure re-indentation, which is how
    the media-badge guards silently stopped guarding after the renderer moved.
    """
    return "".join(source.split())



def _call_body(source: str, name: str) -> str:
    """The argument text of the first `name(...)` call, brace/paren balanced.

    Lets a guard assert what a call *contains* without pinning how its modifier
    chain is written, so adding behaviour to a control does not read as drift.
    """
    start = source.index(f"{name}(") + len(name) + 1
    depth, i = 1, start
    while depth and i < len(source):
        if source[i] == "(":
            depth += 1
        elif source[i] == ")":
            depth -= 1
        i += 1
    return source[start:i - 1]

def _missing(source: str, required: dict[str, str]) -> dict[str, str]:
    haystack = _normalized(source)
    return {
        token: reason
        for token, reason in required.items()
        if _normalized(token) not in haystack
    }


def test_protected_home_saved_controls_do_not_use_font_dependent_unicode_glyphs():
    source = _source()
    forbidden = {
        '"▣"': "image/media badge must be Canvas geometry",
        '"▶"': "video badge must be Canvas geometry",
        '"▤"': "carousel filter must be Canvas geometry",
        '"◯"': "comment/filter fallback must be Canvas geometry",
        '"◎"': "Instagram camera must be Canvas geometry",
        '"×"': "share banner close icon must be Canvas geometry",
        '"♥"': "saved state heart must be Canvas geometry",
        '"⋮"': "overflow icon must be Canvas geometry",
        '"◉  Комментарий автора:': "author comment indicator must not be a font glyph",
        'Сначала новое  ⌄': "sort chevron must be Canvas geometry",
    }
    found = {token: reason for token, reason in forbidden.items() if token in source}
    assert not found, f"font-dependent protected glyphs remain in InspiraApp.kt: {found}"


def test_protected_controls_keep_the_deterministic_canvas_wiring():
    source = _source()
    required = {
        "SavedFilterCanvasGlyph(": "Saved filter icon wiring",
        "InstagramCameraCanvasGlyph(": "share-banner Instagram wiring",
        "CloseCanvasGlyph(": "share-banner close wiring",
        "ChevronDownCanvasGlyph(": "result-sort chevron wiring",
        "AuthorCommentCanvasGlyph(": "author-comment indicator wiring",
        "SavedHeartCanvasGlyph(": "saved-heart wiring",
        "OverflowCanvasGlyph(": "overflow wiring",
    }
    missing = _missing(source, required)
    assert not missing, f"deterministic Canvas wiring was removed from InspiraApp.kt: {missing}"

    # The Home/Saved media-type badge moved into the shared production media
    # renderer in da9cce6; guard it where it now lives, not where it used to.
    media_frame_required = {
        "MediaTypeCanvasGlyph(": "Saved/Home media-type badge wiring",
    }
    missing_media = _missing(_media_frame_source(), media_frame_required)
    assert not missing_media, (
        f"deterministic Canvas wiring was removed from CanonicalMediaFrame.kt: {missing_media}"
    )


def test_glyph_wiring_preserves_locked_icon_boxes_and_media_badge_ownership():
    source = _source()
    required_geometry = {
        "SavedFilterCanvasGlyph(\n                label = label,\n                modifier = Modifier.size(10.dp)": "Saved filter icon box must remain 10dp",
        "ChevronDownCanvasGlyph(modifier = Modifier.size(9.dp))": "sort chevron box must remain 9dp",
        "InstagramCameraCanvasGlyph(modifier = Modifier.size(24.dp))": "Instagram glyph box must remain 24dp",
        "AuthorCommentCanvasGlyph(modifier = Modifier.size(10.dp))": "author-comment icon box must remain 10dp",
        "SavedHeartCanvasGlyph(modifier = Modifier.size(17.dp))": "saved-heart icon box must remain 17dp",
        "OverflowCanvasGlyph(modifier = Modifier.size(16.dp))": "overflow icon box must remain 16dp",
        "CanonicalMediaBinder.resolve(surface, material.id.value)": "badge ownership must remain delegated to CanonicalMediaBinder",
        "surface = CanonicalMediaSurface.HOME": "Home cards must keep Home media ownership semantics",
        "surface = CanonicalMediaSurface.SAVED": "Saved cards must keep Saved media ownership semantics",
    }
    missing = _missing(source, required_geometry)
    assert not missing, f"protected glyph geometry/badge ownership drifted: {missing}"

    # The close glyph's box must stay 18dp, but its modifier chain legitimately
    # grew when the share hint became dismissible (.clickable + .semantics).
    # Assert the size inside the call rather than pinning the whole one-line
    # form, which pinned the chain and not the geometry.
    assert ".size(18.dp)" in _call_body(source, "CloseCanvasGlyph"), (
        "close glyph box must remain 18dp"
    )

    # Badge geometry and its conditionality now live in CanonicalMediaFrame.kt.
    media_frame_geometry = {
        "MediaTypeCanvasGlyph(\n    kind = material.kind,\n    modifier = Modifier.size(10.dp)":
            "media glyph must remain 10dp inside the existing badge box",
        "if (binding.drawSyntheticMediaTypeBadge) {":
            "synthetic media badge must remain conditional",
        ".size(22.dp)": "media badge box must remain 22dp",
        ".padding(6.dp)": "media badge inset must remain 6dp",
    }
    missing_media = _missing(_media_frame_source(), media_frame_geometry)
    assert not missing_media, (
        f"canonical media badge geometry/ownership drifted: {missing_media}"
    )


def test_glyph_pass_did_not_change_protected_copy_or_navigation_surface():
    source = _source()
    required_copy = {
        'Text(selectedSort.labelRu, color = InspiraColors.TextPrimary, fontSize = 10.5.sp)': "result-sort copy",
        '"Комментарий автора:\\n$it"': "author-comment copy",
        '"  Сохранено"': "saved footer copy",
        '"Сохранение через Поделиться в Instagram"': "share-banner title copy",
        "InspiraDestination.entries.forEach": "canonical four-destination navigation remains enum-driven",
    }
    missing = {token: reason for token, reason in required_copy.items() if token not in source}
    assert not missing, f"protected copy/navigation surface drifted during glyph wiring: {missing}"

    # The sort label itself moved out of the composable when the control became
    # functional: the Text above now renders selectedSort.labelRu. Guarding only
    # the styling would quietly drop the copy guard, so follow the string to
    # where it now lives instead of ceasing to protect it.
    sort_labels = (
        ROOT / "app/src/test/java/com/inspira/app/data/SavedLibraryFilter.kt"
    ).read_text(encoding="utf-8")
    assert 'NEWEST_FIRST("Сначала новое")' in sort_labels, "result-sort copy"


def test_phase1_measured_shells_do_not_render_audited_icons_as_font_glyphs():
    source = _phase1_source()
    forbidden = ["×", "⌄", "≡+", "⋮", "●", "◎", "▣", "◉", "›", "▧", "▤", "◇", "⌯", "♥", "◷"]
    found = [glyph for glyph in forbidden if glyph in source]
    assert not found, f"audited font-dependent glyphs remain in measured Phase-1 source: {found}"


def test_phase1_measured_shells_keep_deterministic_auxiliary_canvas_wiring():
    source = _phase1_source()
    required = {
        "ChevronDownCanvasGlyph(": "Search result sort chevron",
        "ListAddCanvasGlyph(": "Search list-add control",
        "CloseCanvasGlyph(": "Search query close control",
        "HistoryCanvasGlyph(": "recent-search history icon",
        "OverflowCanvasGlyph(": "Material Detail/Search overflow controls",
        "TopicDotCanvasGlyph(": "Material Detail topic metadata",
        "InstagramCameraCanvasGlyph(": "Material Detail Instagram metadata",
        "GenericImageCanvasGlyph(": "media placeholder/format geometry",
        "AuthorCommentCanvasGlyph(": "author comment indicator",
        "ChevronRightCanvasGlyph(": "detail/list disclosure chevron",
        "OcrCanvasGlyph(": "OCR/action geometry",
        "NoteCanvasGlyph(": "note action geometry",
        "TopicMoveCanvasGlyph(": "move-to-topic action geometry",
        "ShareCanvasGlyph(": "share action geometry",
        "SavedHeartCanvasGlyph(": "saved-state geometry",
    }
    missing = _missing(source, required)
    assert not missing, f"deterministic Phase-1 Canvas wiring drifted: {missing}"


def test_exactly_one_bottom_navigation_implementation_exists():
    """The canonical four-destination bar must have a single implementation.

    A second, unreferenced navigation implementation lived in
    CanonicalPhase1RemainingScreens.kt (ReferenceBottomNavigation /
    ReferenceNavGlyph) with its own 44dp bar and 19dp glyphs. Nothing called
    it, so it could drift away from the production bar unnoticed while still
    looking authoritative. Production ACTUAL captures go through InspiraRoot.
    """
    app = _source()
    phase1 = _phase1_source()

    assert "InspiraDestination.entries.forEach" in app
    assert "InspiraDestination.entries.forEach" not in phase1, (
        "a second bottom-navigation implementation has reappeared in the "
        "Phase-1 screens file"
    )

    for symbol in (
        "Phase1ReferenceHarness",
        "Phase1ReferenceScreen",
        "ReferenceBottomNavigation",
        "ReferenceNavGlyph",
    ):
        assert symbol not in phase1, f"removed dead capture harness symbol returned: {symbol}"
