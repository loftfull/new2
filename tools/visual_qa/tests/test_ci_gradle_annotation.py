"""Guards for the diagnostic that carries a failed Gradle run into the checks.

The log of a failed step is only readable in the Actions web UI, and the web
UI asks for a sign-in. The checks of a pull request would show nothing but
the exit code of the step, which says nothing about the reason.

The guards below pin the shapes the helper has to recognise: the error of the
Kotlin compiler, the task that failed, the test that failed and the fallback
to the end of the output.
"""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[3]))

from tools.ci.annotate_gradle_failure import (  # noqa: E402
    annotations,
    causes,
)


FAILED_BUILD = """\
> Task :app:compileDebugKotlin FAILED
e: file:///home/runner/work/new2/new2/app/src/main/java/com/inspira/app/recovery/LibraryStore.kt:42:5 Unresolved reference: sourceName
FAILURE: Build failed with an exception.

* What went wrong:
Execution failed for task ':app:compileDebugKotlin'.
> Could not resolve all files for configuration ':app:debugRuntimeClasspath'.

BUILD FAILED in 1m 12s
"""


def test_the_error_of_the_compiler_is_read_out() -> None:
    """A compile error names the file and the line."""
    found = causes(FAILED_BUILD)
    assert any("Unresolved reference: sourceName" in line for line in found)
    assert any("LibraryStore.kt:42:5" in line for line in found)


def test_the_task_that_failed_is_read_out() -> None:
    """The task that failed is the first thing to look at."""
    found = causes(FAILED_BUILD)
    assert any("compileDebugKotlin" in line for line in found)


def test_the_reason_is_read_out() -> None:
    """The reason of the failure is what the build tells about it."""
    found = causes(FAILED_BUILD)
    assert any("Could not resolve" in line for line in found)


def test_a_line_is_only_reported_once() -> None:
    """The same cause twice is one cause."""
    text = FAILED_BUILD + "\n" + FAILED_BUILD
    found = causes(text)
    assert len(found) == len(set(found))


def test_the_failure_is_carried_into_the_annotations() -> None:
    """The annotation has to name the reason of the failure."""
    lines = annotations(FAILED_BUILD)
    assert lines[0].startswith("::error title=Gradle failed::")
    assert any("Unresolved reference" in line for line in lines)


def test_an_unknown_output_falls_back_to_its_end() -> None:
    """An exit code without a reason is still better than nothing."""
    lines = annotations("nothing recognisable here\nsecond line\n")
    assert len(lines) > 1
    assert any("second line" in line for line in lines)


def test_the_workflow_carries_the_failure_into_the_check() -> None:
    """The helper is only of use when the workflow calls it."""
    workflow = (
        Path(__file__).resolve().parents[3]
        / ".github/workflows/recovery-android.yml"
    ).read_text(encoding="utf-8")
    assert "tools/ci/annotate_gradle_failure.py" in workflow
    assert "build/visual-qa/roborazzi-harness.txt" in workflow
    assert "build/visual-qa/assemble-debug.txt" in workflow
