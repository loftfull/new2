"""Turn a failed pytest run into GitHub Actions annotations.

The log of a failed step is only readable in the Actions web UI, and the web
UI asks for a sign-in. Somebody who reads the checks of a pull request would
therefore see "Process completed with exit code 1" and nothing else: no test
name, no reason, not even the version of the interpreter that produced the
failure.

The script reads the captured output of the run and prints it as workflow
commands. The checks API returns those annotations, so the failure of a
pull request can be read from the API alone.

Run it directly::

    python tools/ci/annotate_pytest_failure.py build/visual-qa/pytest-output.txt
"""

from __future__ import annotations

import argparse
import platform
import re
import sys
from pathlib import Path


# The short summary of pytest lists one line per failed or errored test:
#   FAILED tools/visual_qa/tests/test_gate.py::test_a_reference - AssertionError
#   ERROR tools/visual_qa/tests/test_gate.py::test_a_reference
FAILURE = re.compile(r"^(FAILED|ERROR)\s+(\S+)(.*)$")
# The last line of the run states how many tests failed and how many passed.
# pytest surrounds it with a row of "=" characters.
SUMMARY = re.compile(r"^(?:=+\s*)?(\d+ (?:failed|passed|error|skipped).*)$", re.MULTILINE)
# The environment the run happened in. A difference between the machine the
# failure was written for and the machine it was seen on is the most common
# reason for a failure that cannot be reproduced.
PACKAGES = ("numpy", "Pillow", "scikit-image", "pytest", "PyYAML")

# A workflow command message has to stay short enough to be readable in the
# checks view of a pull request.
LIMIT = 900
MAX_ANNOTATIONS = 10


def _escape(message: str) -> str:
    """Escape a message so that it survives the workflow command syntax."""
    return message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def failures(text: str) -> list[str]:
    """The names of the tests that failed or errored, in the order they ran."""
    found: list[str] = []
    for line in text.splitlines():
        match = FAILURE.match(line.strip())
        if match is None:
            continue
        kind, node, rest = match.groups()
        reason = rest.strip(" -")
        found.append(f"{kind} {node}" + (f" - {reason}" if reason else ""))
    return found


def summary(text: str) -> str:
    """The line that states how the run ended."""
    matches = SUMMARY.findall(text)
    return matches[-1].strip() if matches else ""


def environment() -> list[str]:
    """The interpreter and the packages the run used.

    A failure that only happens in CI is usually a difference between the
    machine the check was written for and the machine it runs on. The
    versions of the packages that carry the comparison are therefore part of
    the report.
    """
    lines = [f"python {sys.version.split()[0]} on {platform.platform()}"]
    for name in PACKAGES:
        try:
            module = __import__(name)
        except ImportError:
            continue
        version = getattr(module, "__version__", None)
        if version:
            lines.append(f"{name} {version}")
    return lines


def annotations(text: str) -> list[str]:
    """The workflow commands that carry the failure into the checks API."""
    lines: list[str] = []
    headline = summary(text)
    broken = failures(text)
    if broken or re.search(r"\d+ (?:failed|error)", headline):
        title = headline or "the pytest run did not report a summary"
        lines.append(f"::error title=Visual QA failed::{_escape(title)}")
    for line in environment():
        lines.append(f"::notice title=Environment::{_escape(line)}")
    for failure in broken[:MAX_ANNOTATIONS]:
        lines.append(f"::error::{_escape(failure[:LIMIT])}")
    return lines


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Print the failure of a pytest run as workflow commands."
    )
    parser.add_argument("output", type=Path, help="The captured output of the run.")
    args = parser.parse_args()
    text = args.output.read_text(encoding="utf-8", errors="replace")
    for line in annotations(text):
        print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
