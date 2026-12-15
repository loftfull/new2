#!/usr/bin/env python3
"""Cheap static checks that catch the usual first-build failures.

This repository has never compiled: hosted Actions has never been given a
runner, and the Android toolchain (android.jar, aapt2, r8, androidx.compose)
lives only on Google Maven, which no CI here can reach. So the first real
`assembleDebug` will be a debugging session.

These checks shrink it. They do NOT typecheck - only a real compiler does that.
They verify the things that break a build for boring, findable reasons:

  1. every R.<kind>.<name> a Kotlin file references exists under res/
  2. every "@kind/name" the manifest references exists under res/
  3. every project-internal import resolves to a declaration in the tree
  4. call shapes match declarations (tools/preflight/calls.py)
  5. project symbols used in a file are reachable from it (reach.py)
  6. `when` expressions over project enums are exhaustive (whens.py)
  7. the Windows launcher scripts are structurally sound (batch_lint.py)

Run: python3 tools/preflight/check.py
Exit code is non-zero when something is missing.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "app/src/main/res"
SRC = ROOT / "app/src/main/java"
MANIFEST = ROOT / "app/src/main/AndroidManifest.xml"

# AGP generates these at build time; they are not declared in the tree.
GENERATED = {"com.inspira.app.R"}

DECL = re.compile(
    r"^\s*(?:@\w+\s+)*"
    r"(?:public |internal |private |open |abstract |sealed |data |value |enum |annotation )*"
    r"(?:class|interface|object|fun|val|var|typealias)\s+([A-Za-z_]\w*)",
    re.M,
)


def resources() -> dict[str, set[str]]:
    have: dict[str, set[str]] = {}
    for folder in sorted(RES.glob("*")):
        if not folder.is_dir():
            continue
        kind = folder.name.split("-")[0]
        have.setdefault(kind, set()).update(f.stem for f in folder.iterdir())
    values = RES / "values"
    if values.is_dir():
        for f in values.glob("*.xml"):
            text = f.read_text(encoding="utf-8")
            for kind, pattern in (
                ("color", r'<color name="([^"]+)"'),
                ("string", r'<string name="([^"]+)"'),
                ("style", r'<style name="([^"]+)"'),
                ("dimen", r'<dimen name="([^"]+)"'),
            ):
                have.setdefault(kind, set()).update(re.findall(pattern, text))
    return have


def main() -> int:
    have = resources()
    sources = sorted(SRC.rglob("*.kt"))
    missing: list[tuple[str, str]] = []

    for f in sources:
        text = f.read_text(encoding="utf-8")
        where = f.relative_to(ROOT).as_posix()
        for kind, name in re.findall(r"\bR\.(\w+)\.(\w+)", text):
            if name not in have.get(kind, set()):
                missing.append((f"R.{kind}.{name}", where))

    manifest = MANIFEST.read_text(encoding="utf-8")
    for kind, name in re.findall(r'"@(\w+)/(\w+)"', manifest):
        if name not in have.get(kind, set()):
            missing.append((f"@{kind}/{name}", MANIFEST.relative_to(ROOT).as_posix()))

    declared: set[str] = set()
    for f in sources:
        declared.update(DECL.findall(f.read_text(encoding="utf-8")))

    unresolved: list[tuple[str, str]] = []
    for f in sources:
        text = f.read_text(encoding="utf-8")
        where = f.relative_to(ROOT).as_posix()
        for imported in re.findall(r"^import (com\.inspira\.app\.[\w.]+)", text, re.M):
            if imported in GENERATED:
                continue
            leaf = imported.rsplit(".", 1)[1]
            if leaf != "*" and leaf not in declared:
                unresolved.append((imported, where))

    print(f"kotlin files        {len(sources)}")
    print(f"top-level names     {len(declared)}")
    for kind in sorted(have):
        print(f"res/{kind:<15} {len(have[kind])}")
    print()

    if missing:
        print("MISSING RESOURCES")
        for ref, where in missing:
            print(f"  {ref:<40} <- {where}")
    if unresolved:
        print("UNRESOLVED PROJECT IMPORTS")
        for ref, where in unresolved:
            print(f"  {ref:<40} <- {where}")
    if missing or unresolved:
        return 1

    print("every resource reference and project import resolves")
    print()
    import calls
    import reach
    import whens
    failed = calls.main([str(SRC)]) != 0
    sys.argv = [sys.argv[0], str(SRC)]
    failed = (reach.main() != 0) or failed
    failed = (whens.main() != 0) or failed
    import batch_lint
    print()
    sys.argv = [sys.argv[0]]
    failed = (batch_lint.main() != 0) or failed
    if failed:
        return 1

    print("NOTE: this is not a typecheck. Only assembleDebug proves the build.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
