from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import json
import os
from pathlib import Path
import subprocess
import sys
from typing import Callable, Sequence


_OUTPUT_TAIL_LIMIT = 8000


@dataclass(frozen=True)
class ProtectedScreenSpec:
    screen_id: str
    reference: str
    actual: str
    ui_tree: str
    expectations: str
    capture_identity: str


@dataclass(frozen=True)
class StageSpec:
    name: str
    argv: tuple[str, ...]


@dataclass(frozen=True)
class StageResult:
    name: str
    attempted: bool
    passed: bool
    returncode: int | None
    stdout_tail: str = ""
    stderr_tail: str = ""
    error: str = ""


def _tail(value: str | None) -> str:
    return "" if not value else value[-_OUTPUT_TAIL_LIMIT:]


def _announce(message: str) -> None:
    print(f"[phase1] {message}", flush=True)


def protected_screen_specs() -> tuple[ProtectedScreenSpec, ...]:
    rows = (
        (
            "topics-home",
            "design/reference/derived/topics-home-reference.png",
            "app/build/outputs/roborazzi/actual/topics-home-actual.png",
            "app/build/outputs/roborazzi/actual/topics-home-actual.uitree.json",
            "design/reference/measurement/topics-home-ui-tree.json",
        ),
        (
            "saved-grid",
            "design/reference/derived/saved-grid-reference.png",
            "app/build/outputs/roborazzi/actual/saved-grid-actual.png",
            "app/build/outputs/roborazzi/actual/saved-grid-actual.uitree.json",
            "design/reference/measurement/saved-ui-tree.json",
        ),
        (
            "tags-library",
            "design/reference/derived/tags-library-reference.png",
            "app/build/outputs/roborazzi/actual/tags-library-actual.png",
            "app/build/outputs/roborazzi/actual/tags-library-actual.uitree.json",
            "design/reference/measurement/tags-ui-tree.json",
        ),
        (
            "search-results",
            "design/reference/derived/search-results-reference.png",
            "app/build/outputs/roborazzi/actual/search-results-actual.png",
            "app/build/outputs/roborazzi/actual/search-results-actual.uitree.json",
            "design/reference/measurement/search-ui-tree.json",
        ),
        (
            "material-detail",
            "design/reference/derived/material-detail-reference.png",
            "app/build/outputs/roborazzi/actual/material-detail-actual.png",
            "app/build/outputs/roborazzi/actual/material-detail-actual.uitree.json",
            "design/reference/measurement/material-detail-ui-tree.json",
        ),
    )
    return tuple(
        ProtectedScreenSpec(
            screen_id=screen_id,
            reference=reference,
            actual=actual,
            ui_tree=ui_tree,
            expectations=expectations,
            capture_identity=actual.removesuffix(".png") + ".capture.json",
        )
        for screen_id, reference, actual, ui_tree, expectations in rows
    )


def gradle_wrapper(platform_name: str | None = None) -> str:
    platform_name = os.name if platform_name is None else platform_name
    return "gradlew.bat" if platform_name == "nt" else "./gradlew"


def build_stage_plan(
    repo_root: Path,
    python_executable: str | None = None,
    platform_name: str | None = None,
) -> tuple[StageSpec, ...]:
    del repo_root
    py = python_executable or sys.executable
    gradle = gradle_wrapper(platform_name)
    return (
        StageSpec("visual-qa-tests", (py, "-m", "pytest", "tools/visual_qa/tests", "-q")),
        StageSpec(
            "canonical-checkout",
            (
                py,
                "-m",
                "tools.visual_qa.verify_canonical_checkout",
                "--repo-root",
                ".",
                "--evidence",
                "build/visual-qa/canonical-checkout.json",
            ),
        ),
        StageSpec(
            "android-media-resources",
            (
                py,
                "-m",
                "tools.visual_qa.verify_android_media_resources",
                "--evidence",
                "build/visual-qa/android-media-resources.json",
            ),
        ),
        StageSpec("android-unit-tests", (gradle, "--no-daemon", ":app:testHarnessUnitTest")),
        StageSpec(
            "roborazzi-record",
            (gradle, "--no-daemon", ":app:recordRoborazziHarness", "-Proborazzi.dumpUiTree=true"),
        ),
        StageSpec("lint-debug", (gradle, "--no-daemon", ":app:lintDebug")),
        StageSpec("assemble-debug", (gradle, "--no-daemon", ":app:assembleDebug")),
        StageSpec(
            "verify-apk",
            (
                py,
                "tools/verify_recovery_apk.py",
                "app/build/outputs/apk/debug/app-debug.apk",
            ),
        ),
    )


def _execution_argv(stage: StageSpec, repo_root: Path) -> list[str]:
    argv = list(stage.argv)
    if argv and argv[0].lower().endswith((".bat", ".cmd")):
        executable = Path(argv[0])
        if not executable.is_absolute():
            argv[0] = str((repo_root / executable).resolve())
    return argv


def run_command_stage(
    stage: StageSpec,
    *,
    repo_root: Path,
    runner: Callable = subprocess.run,
) -> StageResult:
    _announce(f"START {stage.name}")
    try:
        completed = runner(
            _execution_argv(stage, repo_root),
            cwd=repo_root,
            shell=False,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        _announce(f"FAIL {stage.name}: {exc}")
        return StageResult(stage.name, True, False, None, error=str(exc))

    result = StageResult(
        name=stage.name,
        attempted=True,
        passed=completed.returncode == 0,
        returncode=int(completed.returncode),
        stdout_tail=_tail(getattr(completed, "stdout", "")),
        stderr_tail=_tail(getattr(completed, "stderr", "")),
    )
    if result.passed:
        _announce(f"PASS {stage.name}")
    else:
        detail = result.stderr_tail.strip().splitlines()
        last_error = detail[-1] if detail else f"exit {result.returncode}"
        _announce(f"FAIL {stage.name}: {last_error}")
    return result


def _missing_runtime_evidence(spec: ProtectedScreenSpec, repo_root: Path) -> list[str]:
    required = (spec.reference, spec.actual, spec.ui_tree, spec.expectations, spec.capture_identity)
    return [relative for relative in required if not (repo_root / relative).is_file()]


def run_phase1_gate_stage(
    spec: ProtectedScreenSpec,
    *,
    repo_root: Path,
    python_executable: str,
    runner: Callable = subprocess.run,
) -> StageResult:
    name = f"phase1-gate:{spec.screen_id}"
    missing = _missing_runtime_evidence(spec, repo_root)
    if missing:
        error = "missing required evidence: " + ", ".join(missing)
        _announce(f"FAIL {name}: {error}")
        return StageResult(name, False, False, None, error=error)
    return run_command_stage(
        StageSpec(
            name,
            (
                python_executable,
                "-m",
                "tools.visual_qa.phase1_gate",
                "--reference",
                spec.reference,
                "--actual",
                spec.actual,
                "--ui-tree",
                spec.ui_tree,
                "--expectations",
                spec.expectations,
                "--capture-identity",
                spec.capture_identity,
                "--output-dir",
                f"build/visual-qa/{spec.screen_id}",
            ),
        ),
        repo_root=repo_root,
        runner=runner,
    )


def _clear_stale_capture_evidence(repo_root: Path) -> StageResult:
    name = "clear-stale-capture-evidence"
    _announce(f"START {name}")
    targets = (
        repo_root / relative
        for spec in protected_screen_specs()
        for relative in (spec.actual, spec.ui_tree, spec.capture_identity)
    )
    try:
        for target in targets:
            target.unlink(missing_ok=True)
    except OSError as exc:
        _announce(f"FAIL {name}: {exc}")
        return StageResult(name, True, False, None, error=str(exc))
    _announce(f"PASS {name}")
    return StageResult(name, True, True, 0)


def _skipped_stage(name: str, reason: str) -> StageResult:
    _announce(f"FAIL {name}: {reason}")
    return StageResult(name, False, False, None, error=reason)


def _screen_payload(spec: ProtectedScreenSpec, result: StageResult) -> dict:
    payload = asdict(result)
    payload["screenId"] = spec.screen_id
    return payload


def _write_report(repo_root: Path, payload: dict) -> None:
    output = repo_root / "build/visual-qa/local-phase1.json"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def run_local_phase1(
    repo_root: Path,
    *,
    python_executable: str | None = None,
    platform_name: str | None = None,
    runner: Callable = subprocess.run,
) -> tuple[bool, dict]:
    repo_root = Path(repo_root).resolve()
    py = python_executable or sys.executable
    plan = build_stage_plan(repo_root, python_executable=py, platform_name=platform_name)
    by_name = {stage.name: stage for stage in plan}
    stage_results: list[StageResult] = []

    for name in (
        "visual-qa-tests",
        "canonical-checkout",
        "android-media-resources",
        "android-unit-tests",
    ):
        stage_results.append(run_command_stage(by_name[name], repo_root=repo_root, runner=runner))

    cleanup = _clear_stale_capture_evidence(repo_root)
    stage_results.append(cleanup)
    if cleanup.passed:
        record = run_command_stage(by_name["roborazzi-record"], repo_root=repo_root, runner=runner)
    else:
        record = _skipped_stage(
            "roborazzi-record", "stale capture evidence cleanup failed; recording is unsafe"
        )
    stage_results.append(record)

    screen_results: list[tuple[ProtectedScreenSpec, StageResult]] = []
    for spec in protected_screen_specs():
        if cleanup.passed:
            result = run_phase1_gate_stage(spec, repo_root=repo_root, python_executable=py, runner=runner)
        else:
            result = _skipped_stage(
                f"phase1-gate:{spec.screen_id}",
                "stale capture evidence cleanup failed; gate is unsafe",
            )
        screen_results.append((spec, result))

    for name in ("lint-debug", "assemble-debug"):
        stage_results.append(run_command_stage(by_name[name], repo_root=repo_root, runner=runner))

    passed = all(item.passed for item in stage_results) and all(
        result.passed for _, result in screen_results
    )
    payload = {
        "schemaVersion": 1,
        "passed": passed,
        "stages": [asdict(item) for item in stage_results],
        "screenGates": [_screen_payload(spec, result) for spec, result in screen_results],
    }
    _write_report(repo_root, payload)
    _announce("COMPLETE PASS" if passed else "COMPLETE FAIL")
    return passed, payload


def _parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run the complete local INSTA Phase-1 verification pipeline."
    )
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[2])
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = _parse_args(argv)
    passed, payload = run_local_phase1(args.repo_root)
    print(json.dumps(payload, ensure_ascii=False, indent=2))
    return 0 if passed else 2


if __name__ == "__main__":
    raise SystemExit(main())
