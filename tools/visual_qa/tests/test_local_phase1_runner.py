from __future__ import annotations

import json
from pathlib import Path
from types import SimpleNamespace

import pytest

from tools.visual_qa.local_phase1 import (
    StageSpec,
    build_stage_plan,
    gradle_wrapper,
    protected_screen_specs,
    run_command_stage,
    run_local_phase1,
    run_phase1_gate_stage,
)


ROOT = Path(__file__).resolve().parents[3]


def test_gradle_wrapper_is_native_on_windows_and_posix() -> None:
    assert gradle_wrapper("nt") == "gradlew.bat"
    assert gradle_wrapper("posix") == "./gradlew"


def test_protected_screen_specs_are_exactly_the_workflow_contract() -> None:
    specs = protected_screen_specs()
    assert [item.screen_id for item in specs] == [
        "topics-home",
        "saved-grid",
        "tags-library",
        "search-results",
        "material-detail",
    ]
    assert [item.reference for item in specs] == [
        "design/reference/derived/topics-home-reference.png",
        "design/reference/derived/saved-grid-reference.png",
        "design/reference/derived/tags-library-reference.png",
        "design/reference/derived/search-results-reference.png",
        "design/reference/derived/material-detail-reference.png",
    ]
    assert [item.actual for item in specs] == [
        "app/build/outputs/roborazzi/actual/topics-home-actual.png",
        "app/build/outputs/roborazzi/actual/saved-grid-actual.png",
        "app/build/outputs/roborazzi/actual/tags-library-actual.png",
        "app/build/outputs/roborazzi/actual/search-results-actual.png",
        "app/build/outputs/roborazzi/actual/material-detail-actual.png",
    ]
    assert all(item.capture_identity == item.actual.removesuffix(".png") + ".capture.json" for item in specs)

    workflow = (ROOT / ".github/workflows/android-foundation.yml").read_text(encoding="utf-8")
    for item in specs:
        row = "|".join(
            [item.screen_id, item.reference, item.actual, item.ui_tree, item.expectations]
        )
        assert row in workflow


def test_stage_plan_matches_ci_order_and_never_installs_dependencies() -> None:
    stages = build_stage_plan(ROOT, python_executable="PY", platform_name="nt")
    assert [stage.name for stage in stages] == [
        "visual-qa-tests",
        "canonical-checkout",
        "android-media-resources",
        "android-unit-tests",
        "roborazzi-record",
        "lint-debug",
        "assemble-debug",
        "verify-apk",
    ]
    assert stages[0].argv == (
        "PY",
        "-m",
        "pytest",
        "tools/visual_qa/tests",
        "-q",
    )
    assert stages[1].argv[:4] == ("PY", "-m", "tools.visual_qa.verify_canonical_checkout", "--repo-root")
    assert stages[2].argv[:3] == ("PY", "-m", "tools.visual_qa.verify_android_media_resources")
    assert stages[3].argv == ("gradlew.bat", "--no-daemon", ":app:testHarnessUnitTest")
    assert stages[4].argv == (
        "gradlew.bat",
        "--no-daemon",
        ":app:recordRoborazziHarness",
        "-Proborazzi.dumpUiTree=true",
    )
    assert stages[5].argv == ("gradlew.bat", "--no-daemon", ":app:lintDebug")
    assert stages[6].argv == ("gradlew.bat", "--no-daemon", ":app:assembleDebug")
    # The APK is checked the same way as in CI: the product media is in it,
    # the reference media of the harness is not.
    assert stages[7].argv == (
        "PY",
        "tools/verify_recovery_apk.py",
        "app/build/outputs/apk/debug/app-debug.apk",
    )
    rendered = " ".join(token for stage in stages for token in stage.argv)
    assert "pip install" not in rendered
    assert "sdkmanager" not in rendered


def _completed(returncode: int = 0, stdout: str = "", stderr: str = ""):
    return SimpleNamespace(returncode=returncode, stdout=stdout, stderr=stderr)


def test_command_stage_preserves_nonzero_exit_and_output_without_shell() -> None:
    calls = []

    def fake_runner(argv, **kwargs):
        calls.append((argv, kwargs))
        return _completed(7, "out", "boom")

    stage = StageSpec("example", ("tool", "--flag"))
    result = run_command_stage(stage, repo_root=ROOT, runner=fake_runner)

    assert result.passed is False
    assert result.returncode == 7
    assert result.stdout_tail == "out"
    assert result.stderr_tail == "boom"
    assert calls[0][0] == ["tool", "--flag"]
    assert calls[0][1]["cwd"] == ROOT
    assert calls[0][1]["shell"] is False


def test_command_stage_turns_missing_executable_into_structured_failure() -> None:
    def missing(*args, **kwargs):
        raise FileNotFoundError("missing-tool")

    result = run_command_stage(
        StageSpec("missing", ("missing-tool",)), repo_root=ROOT, runner=missing
    )

    assert result.passed is False
    assert result.returncode is None
    assert "missing-tool" in result.error


def test_phase1_gate_stage_refuses_missing_evidence_without_invoking_python(tmp_path: Path) -> None:
    spec = protected_screen_specs()[0]
    invoked = False

    def should_not_run(*args, **kwargs):
        nonlocal invoked
        invoked = True
        return _completed()

    result = run_phase1_gate_stage(
        spec,
        repo_root=tmp_path,
        python_executable="PY",
        runner=should_not_run,
    )

    assert result.passed is False
    assert result.returncode is None
    assert "missing required evidence" in result.error.lower()
    assert invoked is False


def test_phase1_gate_stage_invokes_existing_gate_with_all_five_inputs(tmp_path: Path) -> None:
    spec = protected_screen_specs()[0]
    for relative in (
        spec.reference,
        spec.actual,
        spec.ui_tree,
        spec.expectations,
        spec.capture_identity,
    ):
        target = tmp_path / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text("fixture", encoding="utf-8")

    calls = []

    def fake_runner(argv, **kwargs):
        calls.append(argv)
        return _completed()

    result = run_phase1_gate_stage(
        spec,
        repo_root=tmp_path,
        python_executable="PY",
        runner=fake_runner,
    )

    assert result.passed is True
    argv = calls[0]
    assert argv[:3] == ["PY", "-m", "tools.visual_qa.phase1_gate"]
    assert ["--reference", spec.reference] == argv[3:5]
    assert "--actual" in argv and spec.actual in argv
    assert "--ui-tree" in argv and spec.ui_tree in argv
    assert "--expectations" in argv and spec.expectations in argv
    assert "--capture-identity" in argv and spec.capture_identity in argv


def test_local_runner_continues_after_failed_stage_and_failure_cannot_be_hidden(tmp_path: Path) -> None:
    # The fake creates capture evidence when the record stage runs, so all five
    # screen gates can still be attempted even though the first Python QA stage fails.
    calls: list[list[str]] = []

    def fake_runner(argv, **kwargs):
        calls.append(list(argv))
        if list(argv[:4]) == ["PY", "-m", "pytest", "tools/visual_qa/tests"]:
            return _completed(1, stderr="unit fail")
        if ":app:recordRoborazziHarness" in argv:
            for spec in protected_screen_specs():
                for relative in (
                    spec.reference,
                    spec.actual,
                    spec.ui_tree,
                    spec.expectations,
                    spec.capture_identity,
                ):
                    target = tmp_path / relative
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_text("fixture", encoding="utf-8")
        return _completed()

    passed, payload = run_local_phase1(
        tmp_path,
        python_executable="PY",
        platform_name="nt",
        runner=fake_runner,
    )

    assert passed is False
    assert payload["passed"] is False
    by_name = {item["name"]: item for item in payload["stages"]}
    assert by_name["visual-qa-tests"]["passed"] is False
    assert by_name["assemble-debug"]["passed"] is True
    assert len(payload["screenGates"]) == 5
    assert all(item["attempted"] is True for item in payload["screenGates"])
    assert (tmp_path / "build/visual-qa/local-phase1.json").is_file()


def test_report_is_deterministic_and_marks_missing_capture_evidence_as_failure(tmp_path: Path) -> None:
    def fake_runner(argv, **kwargs):
        return _completed()

    passed, payload = run_local_phase1(
        tmp_path,
        python_executable="PY",
        platform_name="posix",
        runner=fake_runner,
    )

    assert passed is False
    assert payload["schemaVersion"] == 1
    assert payload["passed"] is False
    assert [item["screenId"] for item in payload["screenGates"]] == [
        "topics-home",
        "saved-grid",
        "tags-library",
        "search-results",
        "material-detail",
    ]
    assert all(item["passed"] is False for item in payload["screenGates"])
    written = json.loads(
        (tmp_path / "build/visual-qa/local-phase1.json").read_text(encoding="utf-8")
    )
    assert written == payload


def test_windows_entrypoint_delegates_instead_of_reimplementing_validation() -> None:
    wrapper = (ROOT / "verify-phase1.cmd").read_text(encoding="utf-8")
    assert "tools.visual_qa.local_phase1" in wrapper
    assert "phase1_gate" not in wrapper
    assert "gradlew" not in wrapper.lower()
    assert "pytest" not in wrapper.lower()
