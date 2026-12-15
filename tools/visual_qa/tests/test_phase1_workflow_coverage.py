from pathlib import Path

import yaml


ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / ".github/workflows/android-foundation.yml"


PROTECTED_PHASE1_GATES = {
    "topics-home": (
        "design/reference/derived/topics-home-reference.png",
        "app/build/outputs/roborazzi/actual/topics-home-actual.png",
        "app/build/outputs/roborazzi/actual/topics-home-actual.uitree.json",
        "design/reference/measurement/topics-home-ui-tree.json",
    ),
    "saved-grid": (
        "design/reference/derived/saved-grid-reference.png",
        "app/build/outputs/roborazzi/actual/saved-grid-actual.png",
        "app/build/outputs/roborazzi/actual/saved-grid-actual.uitree.json",
        "design/reference/measurement/saved-ui-tree.json",
    ),
    "tags-library": (
        "design/reference/derived/tags-library-reference.png",
        "app/build/outputs/roborazzi/actual/tags-library-actual.png",
        "app/build/outputs/roborazzi/actual/tags-library-actual.uitree.json",
        "design/reference/measurement/tags-ui-tree.json",
    ),
    "search-results": (
        "design/reference/derived/search-results-reference.png",
        "app/build/outputs/roborazzi/actual/search-results-actual.png",
        "app/build/outputs/roborazzi/actual/search-results-actual.uitree.json",
        "design/reference/measurement/search-ui-tree.json",
    ),
    "material-detail": (
        "design/reference/derived/material-detail-reference.png",
        "app/build/outputs/roborazzi/actual/material-detail-actual.png",
        "app/build/outputs/roborazzi/actual/material-detail-actual.uitree.json",
        "design/reference/measurement/material-detail-ui-tree.json",
    ),
}


def test_android_workflow_gates_every_protected_phase1_capture():
    workflow = WORKFLOW.read_text(encoding="utf-8")

    for screen_id, paths in PROTECTED_PHASE1_GATES.items():
        assert screen_id in workflow, f"workflow does not gate {screen_id}"
        for path in paths:
            assert path in workflow, f"{screen_id} gate is missing required input {path}"


def test_android_workflow_uses_one_fail_closed_loop_for_all_phase1_gates():
    workflow = WORKFLOW.read_text(encoding="utf-8")

    assert "set -euo pipefail" in workflow
    assert "PHASE1_VISUAL_SCREENS=(" in workflow
    assert 'for spec in "${PHASE1_VISUAL_SCREENS[@]}"; do' in workflow
    assert "python -m tools.visual_qa.phase1_gate" in workflow
    assert "|| true" not in workflow


def test_android_workflow_collects_available_screen_evidence_before_final_failure():
    """One blocked screen must not prevent diagnostic gate output for later P0 screens."""
    workflow = WORKFLOW.read_text(encoding="utf-8")

    assert "PHASE1_GATE_FAILURE=0" in workflow
    assert "SCREEN_INPUT_FAILURE=0" in workflow
    assert 'if ! python -m tools.visual_qa.phase1_gate' in workflow
    assert "PHASE1_GATE_FAILURE=1" in workflow
    assert 'if [[ "$PHASE1_GATE_FAILURE" -ne 0 ]]; then' in workflow
    assert "exit 2" in workflow


def test_roborazzi_record_failure_cannot_suppress_available_gate_diagnostics():
    """A partial record failure must preserve later gate/diff evidence, yet still fail closed."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    capture_start = workflow.index("- name: Capture deterministic ACTUAL + UI trees")
    gate_start = workflow.index("- name: Require and gate all protected Phase-1 visual evidence")
    capture_block = workflow[capture_start:gate_start]
    gate_block = workflow[gate_start:]

    assert "id: roborazzi-record" in capture_block
    assert "continue-on-error: true" in capture_block
    assert '${{ steps.roborazzi-record.outcome }}' in gate_block
    assert 'if [[ "${{ steps.roborazzi-record.outcome }}" != "success" ]]; then' in gate_block
    assert "PHASE1_GATE_FAILURE=1" in gate_block
    assert "exit 2" in gate_block


def test_visual_rejection_cannot_suppress_lint_or_apk_evidence_and_still_fails_closed():
    """Expected provenance/raster rejection must not discard later lint/APK build evidence."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    gate_start = workflow.index("- name: Require and gate all protected Phase-1 visual evidence")
    lint_start = workflow.index("- name: Lint")
    assemble_start = workflow.index("- name: Assemble debug APK")
    enforce_start = workflow.index("- name: Enforce protected visual acceptance")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")

    gate_block = workflow[gate_start:lint_start]
    enforce_block = workflow[enforce_start:upload_start]

    assert gate_start < lint_start < assemble_start < enforce_start < upload_start
    assert "id: phase1-visual-gate" in gate_block
    assert "continue-on-error: true" in gate_block
    assert '${{ steps.phase1-visual-gate.outcome }}' in enforce_block
    assert '${{ steps.roborazzi-record.outcome }}' in enforce_block
    assert "exit 2" in enforce_block


def test_preflight_failures_cannot_suppress_android_runtime_evidence_and_still_fail_closed():
    """Python/canonical/media preflight failures must preserve later Android evidence, then fail closed."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    qa_start = workflow.index("- name: Visual QA unit tests")
    canonical_start = workflow.index("- name: Verify persisted canonical Git checkout")
    media_start = workflow.index("- name: Verify exact canonical Android media resources")
    unit_start = workflow.index("- name: Android unit tests")
    enforce_start = workflow.index("- name: Enforce protected visual acceptance")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")

    qa_block = workflow[qa_start:canonical_start]
    canonical_block = workflow[canonical_start:media_start]
    media_block = workflow[media_start:unit_start]
    enforce_block = workflow[enforce_start:upload_start]

    assert "id: visual-qa-tests" in qa_block
    assert "continue-on-error: true" in qa_block
    assert "id: canonical-checkout" in canonical_block
    assert "continue-on-error: true" in canonical_block
    assert "id: android-media-resources" in media_block
    assert "continue-on-error: true" in media_block
    assert '${{ steps.visual-qa-tests.outcome }}' in enforce_block
    assert '${{ steps.canonical-checkout.outcome }}' in enforce_block
    assert '${{ steps.android-media-resources.outcome }}' in enforce_block
    assert "exit 2" in enforce_block


def test_android_unit_test_failure_cannot_suppress_visual_lint_or_apk_evidence_and_still_fails_closed():
    """A failing JVM test run must not erase the rest of the first useful Android evidence pass."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    unit_start = workflow.index("- name: Android unit tests")
    capture_start = workflow.index("- name: Capture deterministic ACTUAL + UI trees")
    enforce_start = workflow.index("- name: Enforce protected visual acceptance")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")

    unit_block = workflow[unit_start:capture_start]
    enforce_block = workflow[enforce_start:upload_start]
    upload_block = workflow[upload_start:]

    assert "id: android-unit-tests" in unit_block
    assert "continue-on-error: true" in unit_block
    assert '${{ steps.android-unit-tests.outcome }}' in enforce_block
    assert "exit 2" in enforce_block
    assert "app/build/test-results/testHarnessUnitTest/**" in upload_block
    assert "app/build/reports/tests/testHarnessUnitTest/**" in upload_block


def test_lint_failure_cannot_suppress_apk_evidence_and_still_fails_closed():
    """Rare Android compute must attempt both lint and APK, then reassert either failure."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    lint_start = workflow.index("- name: Lint")
    assemble_start = workflow.index("- name: Assemble debug APK")
    enforce_start = workflow.index("- name: Enforce protected visual acceptance")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")

    lint_block = workflow[lint_start:assemble_start]
    assemble_block = workflow[assemble_start:enforce_start]
    enforce_block = workflow[enforce_start:upload_start]

    assert "id: lint-debug" in lint_block
    assert "continue-on-error: true" in lint_block
    assert "id: assemble-debug" in assemble_block
    assert "continue-on-error: true" in assemble_block
    assert '${{ steps.lint-debug.outcome }}' in enforce_block
    assert '${{ steps.assemble-debug.outcome }}' in enforce_block
    assert "exit 2" in enforce_block


def test_post_gate_lint_and_apk_outputs_are_preserved_as_artifacts_when_produced():
    """A useful executable run must retain the downstream build products even if visual acceptance rejects."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")
    upload_block = workflow[upload_start:]

    assert "if: always()" in upload_block
    assert "app/build/reports/lint-results-debug.*" in upload_block
    assert "app/build/outputs/apk/debug/**" in upload_block


def test_visual_evidence_upload_cannot_silently_succeed_with_no_files():
    """A run must not look complete if the promised evidence bundle is empty."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    upload_start = workflow.index("- name: Upload Roborazzi + visual-gate evidence")
    upload_block = workflow[upload_start:]

    assert "if: always()" in upload_block
    assert "if-no-files-found: error" in upload_block
    assert "if-no-files-found: warn" not in upload_block


def test_android_workflow_keeps_roborazzi_ui_tree_dump_enabled():
    workflow = WORKFLOW.read_text(encoding="utf-8")

    assert "-Proborazzi.dumpUiTree=true" in workflow


def test_every_workflow_is_valid_yaml() -> None:
    """A broken workflow would silently stop the whole verification."""
    directory = ROOT / ".github/workflows"
    workflows = sorted(directory.glob("*.yml")) + sorted(directory.glob("*.yaml"))
    assert workflows, "no workflow found"
    for workflow in workflows:
        payload = yaml.safe_load(workflow.read_text(encoding="utf-8"))
        assert isinstance(payload, dict), workflow.name
        assert "jobs" in payload, workflow.name
