"""Turn a failed Gradle run into GitHub Actions annotations.

The log of a failed step is only readable in the Actions web UI, and the web
UI asks for a sign-in. Somebody who reads the checks of a pull request would
see nothing but the exit code of the step, which says nothing about the
reason.

This script reads the captured output of a Gradle run and prints the parts
that explain the failure as workflow commands. The checks API returns those
annotations, so the failure of a pull request can be read from the API alone.

Run it directly::

    python tools/ci/annotate_gradle_failure.py build/visual-qa/gradle.txt
"""

from __future__ import annotations

import argparse
import re
from pathlib import Path


# The lines that name a cause. Gradle writes many kinds of failure, and each
# of them leaves one of these marks.
PATTERNS = (
    # The Kotlin compiler writes every error of a file on a line of its own.
    re.compile(r"^e: .+$"),
    # Gradle names the task that failed and what went wrong.
    re.compile(r"^Execution failed for task '.+'$"),
    re.compile(r"^> Task .+ FAILED$"),
    re.compile(r"^FAILURE: Build failed with an exception\.?$"),
    # A test of the harness reports itself like this.
    re.compile(r"^\S+ > \S+ FAILED$"),
    # The reasons Gradle and the test runner give.
    re.compile(r"^\s*>?\s*(?:A problem occurred|Caused by|Execution failed|Could not|Cannot|Unable to|Unsupported|incompatible|expected|actual|No tests found)\b.*$"),
    re.compile(r"^\s*\d+ (?:tests? )?(?:failed|error|errors)\b.*$"),
)

# The part of the message that explains the failure has to stay readable in
# the checks view of a pull request.
LIMIT = 900
MAX_ANNOTATIONS = 10


def _escape(message: str) -> str:
    """Escape a message so that it survives the workflow command syntax."""
    return message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def causes(text: str) -> list[str]:
    """The lines of the output that name a cause, in the order they appeared."""
    found: list[str] = []
    seen: set[str] = set()
    for line in text.splitlines():
        stripped = line.rstrip()
        if not stripped or not any(pattern.search(stripped) for pattern in PATTERNS):
            continue
        trimmed = stripped.strip()
        if trimmed in seen:
            continue
        seen.add(trimmed)
        found.append(trimmed)
    return found


def annotations(text: str) -> list[str]:
    """The workflow commands that carry the failure into the checks API."""
    lines = ["::error title=Gradle failed::the build did not finish"]
    for cause in causes(text)[:MAX_ANNOTATIONS]:
        lines.append(f"::error::{_escape(cause[:LIMIT])}")
    if len(lines) == 1:
        # Nothing was recognised: the end of the output is still better than
        # an exit code.
        tail = [line.strip() for line in text.splitlines() if line.strip()][-5:]
        for line in tail:
            lines.append(f"::error::{_escape(line[:LIMIT])}")
    return lines


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Print the failure of a Gradle run as workflow commands."
    )
    parser.add_argument("output", type=Path, help="The captured output of the run.")
    args = parser.parse_args()
    text = args.output.read_text(encoding="utf-8", errors="replace")
    for line in annotations(text):
        print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
