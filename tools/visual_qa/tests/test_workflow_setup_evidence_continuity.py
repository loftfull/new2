from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / ".github/workflows/android-foundation.yml"


def test_setup_failures_cannot_suppress_independent_python_or_android_evidence():
    """Environment bootstrap failures must preserve independent evidence, then fail closed."""
    workflow = WORKFLOW.read_text(encoding="utf-8")

    python_setup_start = workflow.index("- uses: actions/setup-python@v6")
    deps_start = workflow.index("- name: Install visual QA dependencies")
    qa_start = workflow.index("- name: Visual QA unit tests")
    canonical_start = workflow.index("- name: Verify persisted canonical Git checkout")
    media_start = workflow.index("- name: Verify exact canonical Android media resources")
    java_setup_start = workflow.index("- uses: actions/setup-java@v5")
    android_setup_start = workflow.index("- uses: android-actions/setup-android@v3")
    sdk_start = workflow.index("- name: Install Android SDK 37")
    unit_start = workflow.index("- name: Android unit tests")
    enforce_start = workflow.index("- name: Enforce protected visual acceptance")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")

    assert (
        python_setup_start
        < deps_start
        < qa_start
        < canonical_start
        < media_start
        < java_setup_start
        < android_setup_start
        < sdk_start
        < unit_start
    )

    python_setup_block = workflow[python_setup_start:deps_start]
    deps_block = workflow[deps_start:qa_start]
    java_setup_block = workflow[java_setup_start:android_setup_start]
    android_setup_block = workflow[android_setup_start:sdk_start]
    sdk_block = workflow[sdk_start:unit_start]
    enforce_block = workflow[enforce_start:upload_start]

    assert "id: setup-python" in python_setup_block
    assert "continue-on-error: true" in python_setup_block
    assert "id: visual-qa-dependencies" in deps_block
    assert "continue-on-error: true" in deps_block
    assert "id: setup-java" in java_setup_block
    assert "continue-on-error: true" in java_setup_block
    assert "id: setup-android" in android_setup_block
    assert "continue-on-error: true" in android_setup_block
    assert "id: install-android-sdk" in sdk_block
    assert "continue-on-error: true" in sdk_block

    assert '${{ steps.setup-python.outcome }}' in enforce_block
    assert '${{ steps.visual-qa-dependencies.outcome }}' in enforce_block
    assert '${{ steps.setup-java.outcome }}' in enforce_block
    assert '${{ steps.setup-android.outcome }}' in enforce_block
    assert '${{ steps.install-android-sdk.outcome }}' in enforce_block
    assert "exit 2" in enforce_block
