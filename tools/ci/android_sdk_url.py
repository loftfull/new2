"""The address of the Android command-line tools for Linux.

The build reads the package list that Google publishes and names the
archive of the command-line tools. Nothing has to remember a build
number: the list says which archive is current, and the build follows it.

This replaces a third-party action that stopped working on the hosted
runner, and it replaces a hard-coded address that would have gone stale
the next time Google cut a release.
"""

from __future__ import annotations

import sys
import xml.etree.ElementTree as ET


PACKAGE = "cmdline-tools;latest"
HOST = "linux"


def command_line_tools_url(path: str) -> str:
    """The archive of the command-line tools for Linux."""
    tree = ET.parse(path)
    for package in tree.iter("remotePackage"):
        if package.get("path") != PACKAGE:
            continue
        for archive in package.iter("archive"):
            host = archive.find("host-os")
            if host is None or host.text != HOST:
                continue
            url = archive.find("complete/url")
            if url is not None and url.text:
                return url.text
    raise SystemExit(f"the command-line tools for {HOST} are not in the repository index")


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print("usage: android_sdk_url.py <repository index>", file=sys.stderr)
        return 2
    print(command_line_tools_url(argv[1]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
