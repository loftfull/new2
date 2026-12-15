from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
TOKENS = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraDesignTokens.kt"
TYPOGRAPHY_ROOT = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraTypographyRoot.kt"
MAIN_ACTIVITY = ROOT / "app/src/main/java/com/inspira/app/MainActivity.kt"
RECOVERY_THEME = ROOT / "app/src/main/java/com/inspira/app/recovery/RecoveryTheme.kt"
INSPIRA_APP = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
MEDIA_BINDING = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalMediaBinding.kt"
MEDIA_FRAME = ROOT / "app/src/test/java/com/inspira/app/ui/CanonicalMediaFrame.kt"
CAPTURE_TESTS = [
    ROOT / "app/src/test/java/com/inspira/app/CanonicalHomeActualCaptureTest.kt",
    ROOT / "app/src/test/java/com/inspira/app/CanonicalSavedActualCaptureTest.kt",
    ROOT / "app/src/test/java/com/inspira/app/CanonicalPhase1RemainingScreensCaptureTest.kt",
]


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def test_typography_family_is_explicitly_locked_at_production_and_capture_roots() -> None:
    tokens = _read(TOKENS)
    root = _read(TYPOGRAPHY_ROOT)
    main_activity = _read(MAIN_ACTIVITY)
    recovery_theme = _read(RECOVERY_THEME)

    assert "object InspiraTypography" in tokens
    assert "FontFamily.SansSerif" in tokens
    # InspiraTypographyScope is declared alongside the tokens it provides; the
    # root file is where it must be *applied*. Asserting the declaration against
    # the root file could never hold and silently disabled this guard.
    assert "fun InspiraTypographyScope" in tokens
    # The scope must actually install the family, not just wrap the content.
    assert "ProvideTextStyle" in tokens
    assert "InspiraTypography.BaseStyle" in tokens
    assert "fun InspiraRoot" in root
    assert "InspiraTypographyScope {" in root

    # PRODUCTION invariant. Production ships com.inspira.app.recovery; the
    # fidelity harness lives in the test source set and is not reachable from
    # MainActivity. The guard must follow the production root, otherwise it
    # protects a screen the user never sees.
    assert "setContent {" in main_activity
    assert "RecoveryApp(" in main_activity
    assert "InspiraRoot(" not in main_activity

    # Production must lock the font family explicitly, exactly like the
    # fidelity harness does. An implicit family makes text metrics - and
    # therefore row heights and truncation - device dependent.
    assert "object HubFont" in recovery_theme
    assert "FontFamily.SansSerif" in recovery_theme
    assert "typography = RecoveryTypography" in recovery_theme

    # Capture roots keep the exact no-arg form, since Robolectric renders no
    # system bars.
    for capture_path in CAPTURE_TESTS:
        capture = _read(capture_path)
        assert "InspiraRoot" in capture
        assert "setContent { InspiraRoot() }" in capture


def test_captures_have_no_alternate_standalone_reference_entrypoint() -> None:
    root = _read(TYPOGRAPHY_ROOT)

    # Protected ACTUAL captures must enter through InspiraRoot. The former
    # typography-only standalone harness could bypass production navigation and
    # create a false-positive screenshot path, so it must stay deleted.
    assert "TypographyLockedPhase1ReferenceHarness" not in root
    for capture_path in CAPTURE_TESTS:
        capture = _read(capture_path)
        assert "Phase1ReferenceHarness" not in capture
        assert "TypographyLockedPhase1ReferenceHarness" not in capture


def test_canonical_media_renderer_is_ratio_driven_and_badge_ownership_aware() -> None:
    media_binding = _read(MEDIA_BINDING)
    media_frame = _read(MEDIA_FRAME)

    assert "fun Modifier.canonicalMediaGeometry" in media_binding
    assert "binding.aspectRatio" in media_binding
    assert "aspectRatio(ratio)" in media_binding
    assert ".canonicalMediaGeometry(binding)" in media_frame
    assert "binding.drawableResId?.let" in media_frame
    assert "ContentScale.FillBounds" in media_frame
    assert "if (binding.drawSyntheticMediaTypeBadge)" in media_frame
    assert "MediaTypeCanvasGlyph" in media_frame


def test_production_saved_card_uses_canonical_ratio_media_frame() -> None:
    app = _read(INSPIRA_APP)
    saved_card = app.split("private fun SavedCard(", 1)[1].split(
        "\n@Composable\nprivate fun TagRow", 1
    )[0]

    assert "CanonicalMediaFrame(" in saved_card
    assert "material = material" in saved_card
    assert "binding = mediaBinding" in saved_card
    assert ".height(InspiraSize.SavedMediaHeight)" not in saved_card
    assert "if (mediaBinding.drawSyntheticMediaTypeBadge)" not in saved_card
    assert "when (material.id.value)" not in saved_card
