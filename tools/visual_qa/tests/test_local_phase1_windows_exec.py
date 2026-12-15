from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from tools.visual_qa.local_phase1 import StageSpec, run_command_stage


def test_windows_batch_executable_is_resolved_against_repo_root(tmp_path: Path) -> None:
    wrapper = tmp_path / "gradlew.bat"
    wrapper.write_text("@echo off\r\n", encoding="utf-8")
    calls = []

    def fake_runner(argv, **kwargs):
        calls.append((argv, kwargs))
        return SimpleNamespace(returncode=0, stdout="", stderr="")

    result = run_command_stage(
        StageSpec("gradle", ("gradlew.bat", "--no-daemon", ":app:testDebugUnitTest")),
        repo_root=tmp_path,
        runner=fake_runner,
    )

    assert result.passed is True
    assert calls[0][0][0] == str(wrapper.resolve())
    assert calls[0][1]["cwd"] == tmp_path
    assert calls[0][1]["shell"] is False
