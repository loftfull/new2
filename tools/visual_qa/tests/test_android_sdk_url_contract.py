"""The contract of the address of the Android command-line tools.

The build stopped working when a third-party action failed on the hosted
runner. The build now reads Google's own package list and names the
archive of the command-line tools itself, so that nothing has to remember
a build number and no action has to be trusted.

The list is a document that changes; the reading of it is ours. These
tests hold the reading to a shape that is known to work.
"""

from __future__ import annotations

from pathlib import Path
import sys

import pytest


REPO_ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(REPO_ROOT / "tools"))

from ci.android_sdk_url import command_line_tools_url  # noqa: E402


INDEX = """<?xml version="1.0" encoding="UTF-8"?>
<sdk:sdk-repository xmlns:sdk="http://schemas.android.com/sdk/android/repository/02">
  <remotePackage path="build-tools;36.0.0">
    <archives>
      <archive>
        <complete>
          <url>build-tools_r36-linux.zip</url>
        </complete>
        <host-os>linux</host-os>
      </archive>
    </archives>
  </remotePackage>
  <remotePackage path="cmdline-tools;latest">
    <archives>
      <archive>
        <complete>
          <url>commandlinetools-linux-11076708_latest.zip</url>
        </complete>
        <host-os>linux</host-os>
      </archive>
      <archive>
        <complete>
          <url>commandlinetools-win-11076708_latest.zip</url>
        </complete>
        <host-os>windows</host-os>
      </archive>
    </archives>
  </remotePackage>
</sdk:sdk-repository>
"""

WITHOUT_LINUX = INDEX.replace(
    """      <archive>
        <complete>
          <url>commandlinetools-linux-11076708_latest.zip</url>
        </complete>
        <host-os>linux</host-os>
      </archive>
""",
    "",
)


def _write(tmp_path: Path, text: str) -> Path:
    path = tmp_path / "repository2-3.xml"
    path.write_text(text, encoding="utf-8")
    return path


def test_the_archive_for_linux_is_named(tmp_path: Path) -> None:
    path = _write(tmp_path, INDEX)
    assert command_line_tools_url(str(path)) == "commandlinetools-linux-11076708_latest.zip"


def test_the_windows_archive_is_not_taken(tmp_path: Path) -> None:
    path = _write(tmp_path, INDEX)
    assert "win" not in command_line_tools_url(str(path))


def test_a_list_without_the_tools_is_refused(tmp_path: Path) -> None:
    path = _write(tmp_path, WITHOUT_LINUX)
    with pytest.raises(SystemExit):
        command_line_tools_url(str(path))


def test_the_workflow_reads_the_list_itself() -> None:
    workflow = (REPO_ROOT / ".github/workflows/recovery-android.yml").read_text(encoding="utf-8")
    assert "tools/ci/android_sdk_url.py" in workflow
    assert "https://dl.google.com/android/repository/repository2-3.xml" in workflow
    assert "android-actions/setup-android" not in workflow


def test_the_workflow_does_not_use_the_runner_context_too_early() -> None:
    """The context of the runner is not known before the job starts.

    GitHub refuses a workflow that asks for it in the environment of the
    job, and the whole run dies before the first step - which is how the
    build was lost once already.
    """
    workflow = (REPO_ROOT / ".github/workflows/recovery-android.yml").read_text(encoding="utf-8")
    job_environment = workflow.split("    env:")[1].split("    steps:")[0]
    assert "runner." not in job_environment


def test_the_apk_travels_home_from_the_build() -> None:
    """The distributable is what the build is for; it has to be kept."""
    workflow = (REPO_ROOT / ".github/workflows/recovery-android.yml").read_text(encoding="utf-8")
    assert "app/build/outputs/apk/debug/app-debug.apk" in workflow
    artifacts = workflow.split("upload-artifact")[1]
    assert "app/build/outputs/apk/debug/app-debug.apk" in artifacts
