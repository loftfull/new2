from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from tools.visual_qa.local_phase1 import protected_screen_specs, run_local_phase1


def _completed(returncode: int = 0, stdout: str = "", stderr: str = ""):
    return SimpleNamespace(returncode=returncode, stdout=stdout, stderr=stderr)


def test_local_runner_removes_stale_runtime_evidence_before_roborazzi(tmp_path: Path) -> None:
    for spec in protected_screen_specs():
        for relative in (spec.actual, spec.ui_tree, spec.capture_identity):
            path = tmp_path / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("stale", encoding="utf-8")
        for relative in (spec.reference, spec.expectations):
            path = tmp_path / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("canonical-fixture", encoding="utf-8")

    observed_before_record = []

    def fake_runner(argv, **kwargs):
        if ":app:recordRoborazziHarness" in argv:
            observed_before_record.extend(
                (tmp_path / relative).exists()
                for spec in protected_screen_specs()
                for relative in (spec.actual, spec.ui_tree, spec.capture_identity)
            )
            return _completed(1, stderr="record failed")
        return _completed()

    passed, payload = run_local_phase1(
        tmp_path,
        python_executable="PY",
        platform_name="nt",
        runner=fake_runner,
    )

    assert observed_before_record and not any(observed_before_record)
    assert passed is False
    assert all(item["passed"] is False for item in payload["screenGates"])
    assert all(item["attempted"] is False for item in payload["screenGates"])


def test_local_runner_fails_closed_if_stale_evidence_cannot_be_removed(
    tmp_path: Path, monkeypatch
) -> None:
    spec = protected_screen_specs()[0]
    stale = tmp_path / spec.actual
    stale.parent.mkdir(parents=True, exist_ok=True)
    stale.write_text("stale", encoding="utf-8")

    original_unlink = Path.unlink

    def blocked_unlink(self: Path, *args, **kwargs):
        if self == stale:
            raise PermissionError("locked by another process")
        return original_unlink(self, *args, **kwargs)

    monkeypatch.setattr(Path, "unlink", blocked_unlink)

    calls = []

    def fake_runner(argv, **kwargs):
        calls.append(list(argv))
        return _completed()

    passed, payload = run_local_phase1(
        tmp_path,
        python_executable="PY",
        platform_name="nt",
        runner=fake_runner,
    )

    assert passed is False
    cleanup = next(item for item in payload["stages"] if item["name"] == "clear-stale-capture-evidence")
    assert cleanup["passed"] is False
    assert "locked by another process" in cleanup["error"]
    assert not any(":app:recordRoborazziHarness" in argv for argv in calls)
