"""Guards for the diagnostic that carries a failed gate into the checks.

The log of a failed step is only readable in the Actions web UI, and the web
UI asks for a sign-in. Somebody who reads the checks of a pull request
therefore sees nothing but the exit code, unless the failure is copied into
the annotations of the check. The checks API returns those annotations, so
the failure can be read from the API alone.

The guards below pin the shapes the helper has to recognise: the short
summary of pytest, the environment of the run and the escape of a message.
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[3]))

from tools.ci.annotate_pytest_failure import (  # noqa: E402
    annotations,
    environment,
    failures,
    summary,
)


FAILED_RUN = """\
============================= test session starts ==============================
platform linux -- Python 3.13.1, pytest-9.2.0
collected 450 items
tools/visual_qa/tests/test_gate.py::test_the_reference_matches FAILED
tools/visual_qa/tests/test_gate.py::test_the_reference_matches ___________________
E       assert 0.99 > 1.0
=========================== short test summary info ============================
FAILED tools/visual_qa/tests/test_gate.py::test_the_reference_matches - assert 0.99 > 1.0
ERROR tools/visual_qa/tests/test_compare.py::test_a_comparison
================== 1 failed, 1 error, 448 passed, 2 skipped in 34.12s ===================
"""


def test_the_failed_tests_are_read_out_of_the_summary() -> None:
    """A failure that names no test cannot be acted on."""
    found = failures(FAILED_RUN)
    assert found == [
        "FAILED tools/visual_qa/tests/test_gate.py::test_the_reference_matches"
        " - assert 0.99 > 1.0",
        "ERROR tools/visual_qa/tests/test_compare.py::test_a_comparison",
    ]


def test_a_run_without_a_failure_names_no_test() -> None:
    """A passing run must not invent a failure."""
    assert failures("450 passed in 34.12s\n") == []


def test_the_summary_states_how_the_run_ended() -> None:
    """The headline of the annotation is the summary of the run."""
    assert "1 failed" in summary(FAILED_RUN)
    assert "1 failed" in summary("1 failed, 448 passed in 34.12s\n")


def test_the_environment_names_the_interpreter_and_the_packages() -> None:
    """A failure that only happens in CI is usually a version difference."""
    lines = environment()
    assert lines[0].startswith("python ")
    assert any(line.startswith("numpy ") for line in lines)
    assert any(line.startswith("pytest ") for line in lines)


def test_a_message_survives_the_workflow_command_syntax() -> None:
    """A newline would end the command and lose the rest of the message."""
    lines = annotations(FAILED_RUN)
    assert all("\n" not in line for line in lines)
    assert any("%0A" in line or line.count("\n") == 0 for line in lines)


def test_the_failure_is_carried_into_the_annotations() -> None:
    """The annotation has to name the test that failed."""
    lines = annotations(FAILED_RUN)
    assert any(line.startswith("::error title=Visual QA failed::") for line in lines)
    assert any("test_the_reference_matches" in line for line in lines)


def test_a_passing_run_produces_no_error_annotation() -> None:
    """The helper is only called when the run failed."""
    lines = annotations("450 passed in 34.12s\n")
    assert not any(line.startswith("::error") for line in lines)


def test_the_workflow_carries_the_failure_into_the_check() -> None:
    """The helper is only of use when the workflow calls it."""
    workflow = (
        Path(__file__).resolve().parents[3]
        / ".github/workflows/recovery-android.yml"
    ).read_text(encoding="utf-8")
    assert "tools/ci/annotate_pytest_failure.py" in workflow
    assert "build/visual-qa/pytest-output.txt" in workflow


def test_the_captured_output_ships_with_the_evidence() -> None:
    """The output of the run is part of the evidence of the build."""
    workflow = (
        Path(__file__).resolve().parents[3]
        / ".github/workflows/recovery-android.yml"
    ).read_text(encoding="utf-8")
    assert "build/visual-qa/pytest-output.txt" in workflow.split("upload-artifact")[-1]
