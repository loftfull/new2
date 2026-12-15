from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from tools.visual_qa.local_phase1 import StageSpec, run_command_stage


def test_command_stage_prints_start_and_pass(capsys, tmp_path: Path) -> None:
    def fake_runner(argv, **kwargs):
        return SimpleNamespace(returncode=0, stdout="", stderr="")

    result = run_command_stage(
        StageSpec("example-stage", ("tool",)),
        repo_root=tmp_path,
        runner=fake_runner,
    )

    assert result.passed is True
    out = capsys.readouterr().out
    assert "START example-stage" in out
    assert "PASS example-stage" in out


def test_command_stage_prints_failure_and_last_error(capsys, tmp_path: Path) -> None:
    def fake_runner(argv, **kwargs):
        return SimpleNamespace(returncode=9, stdout="", stderr="specific failure")

    result = run_command_stage(
        StageSpec("broken-stage", ("tool",)),
        repo_root=tmp_path,
        runner=fake_runner,
    )

    assert result.passed is False
    out = capsys.readouterr().out
    assert "START broken-stage" in out
    assert "FAIL broken-stage" in out
    assert "specific failure" in out
