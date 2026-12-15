from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
CAPTURE_TEST_FILES = (
    "CanonicalHomeActualCaptureTest.kt",
    "CanonicalSavedActualCaptureTest.kt",
    "CanonicalPhase1RemainingScreensCaptureTest.kt",
)
LOCKED_CONFIG = '@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")'


def test_capture_tests_publish_explicit_protected_screen_identity():
    expected = {
        "CanonicalHomeActualCaptureTest.kt": (
            'screenId = "topics"',
            'actualFileName = "topics-home-actual.png"',
        ),
        "CanonicalSavedActualCaptureTest.kt": (
            'screenId = "saved"',
            'actualFileName = "saved-grid-actual.png"',
        ),
        "CanonicalPhase1RemainingScreensCaptureTest.kt": (
            'screenId = "tags"',
            'actualFileName = "tags-library-actual.png"',
            'screenId = "search"',
            'actualFileName = "search-results-actual.png"',
            'screenId = "material-detail"',
            'actualFileName = "material-detail-actual.png"',
        ),
    }
    root = REPO / "app/src/test/java/com/inspira/app"
    for filename, fragments in expected.items():
        text = (root / filename).read_text(encoding="utf-8")
        assert "CaptureIdentityEvidence.prepare(" in text
        assert ".publishIfComplete()" in text
        for fragment in fragments:
            assert fragment in text


def test_every_protected_capture_test_declares_the_exact_locked_robolectric_profile():
    root = REPO / "app/src/test/java/com/inspira/app"
    for filename in CAPTURE_TEST_FILES:
        text = (root / filename).read_text(encoding="utf-8")
        assert LOCKED_CONFIG in text, filename


def test_capture_test_id_is_derived_from_the_running_junit_method_not_a_literal_claim():
    root = REPO / "app/src/test/java/com/inspira/app"
    for filename in CAPTURE_TEST_FILES:
        text = (root / filename).read_text(encoding="utf-8")
        assert "import org.junit.rules.TestName" in text
        assert "val testName = TestName()" in text
        assert "testName.methodName" in text
        assert 'captureTestId = "com.inspira.app.' not in text


def test_capture_identity_helper_binds_exact_actual_and_ui_tree_bytes():
    text = (REPO / "app/src/test/java/com/inspira/app/CaptureIdentityEvidence.kt").read_text(
        encoding="utf-8"
    )
    for token in (
        "schemaVersion",
        "screenId",
        "profileId",
        "sdk",
        "widthDp",
        "heightDp",
        "densityDpi",
        "runtimeQualifiers",
        "actualPath",
        "actualSha256",
        "uiTreePath",
        "uiTreeSha256",
        "captureTestId",
        'MessageDigest.getInstance("SHA-256")',
    ):
        assert token in text


def test_capture_identity_helper_reads_and_rejects_wrong_runtime_profile_before_capture():
    text = (REPO / "app/src/test/java/com/inspira/app/CaptureIdentityEvidence.kt").read_text(
        encoding="utf-8"
    )
    assert "RuntimeEnvironment.getApplication().resources" in text
    assert "RuntimeEnvironment.getApiLevel()" in text
    assert "RuntimeEnvironment.getQualifiers()" in text
    assert "configuration.screenWidthDp" in text
    assert "configuration.screenHeightDp" in text
    assert "displayMetrics.densityDpi" in text
    assert "EXPECTED_SDK = 35" in text
    assert "EXPECTED_WIDTH_DP = 384" in text
    assert "EXPECTED_HEIGHT_DP = 740" in text
    assert "EXPECTED_DENSITY_DPI = 320" in text
    for qualifier in ("w384dp", "h740dp", "xhdpi"):
        assert qualifier in text


def test_stale_capture_tuple_cleanup_fails_closed_if_deletion_is_impossible():
    text = (REPO / "app/src/test/java/com/inspira/app/CaptureIdentityEvidence.kt").read_text(
        encoding="utf-8"
    )
    assert "deleteIfPresentOrFail(sidecarFile)" in text
    assert "deleteIfPresentOrFail(uiTreeFile)" in text
    assert "deleteIfPresentOrFail(actualFile)" in text
    assert "check(file.delete())" in text


def test_workflow_requires_capture_identity_sidecar_for_every_protected_screen():
    workflow = (REPO / ".github/workflows/android-foundation.yml").read_text(encoding="utf-8")
    assert 'CAPTURE_IDENTITY="${ACTUAL%.png}.capture.json"' in workflow
    assert 'for path in "$REFERENCE" "$ACTUAL" "$UI_TREE" "$EXPECTATIONS" "$CAPTURE_IDENTITY"' in workflow
    assert '--capture-identity "$CAPTURE_IDENTITY"' in workflow


def test_capture_output_location_is_pinned_to_roborazzi_context_output_dir():
    gradle = (REPO / "app/build.gradle.kts").read_text(encoding="utf-8")
    properties = (REPO / "gradle.properties").read_text(encoding="utf-8")
    assert 'outputDir.set(layout.buildDirectory.dir("outputs/roborazzi/actual"))' in gradle
    assert "roborazzi.record.filePathStrategy=relativePathFromRoborazziContextOutputDirectory" in properties
