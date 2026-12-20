"""Production reachability analysis for the Recovery Android application.

The repository historically carried two parallel applications: a designed
"fidelity harness" (``com.inspira.app.ui`` + ``data`` + ``domain``) and the
shipped Recovery application (``com.inspira.app.recovery``). The harness was
never reachable from ``MainActivity``, yet it lived in the production source
set, so it was compiled into every APK and it carried the mock catalogue that
``AGENTS.md`` forbids at runtime ("no fixtures in runtime").

This module turns that class of drift into a measurable, repeatable number:

* which packages the shipped application can actually reach,
* which files in ``app/src/main`` are therefore unreachable,
* which mock/fixture declarations still sit in the production source set,
* which unit tests only exercise unreachable packages.

It is deliberately a static, dependency-free analyzer: it must run on a
repository checkout with no JDK, no Android SDK and no network access, so it
can be used both in CI and on a developer machine.
"""

from __future__ import annotations

import argparse
import json
import re
from dataclasses import dataclass, field
from pathlib import Path


PACKAGE_PATTERN = re.compile(r"^\s*package\s+([A-Za-z0-9_.]+)", re.MULTILINE)
IMPORT_PATTERN = re.compile(r"^\s*import\s+([A-Za-z0-9_.]+)(?:\s+as\s+\w+)?", re.MULTILINE)
DECLARATION_PATTERN = re.compile(
    r"^\s*(?:internal\s+|public\s+|private\s+|abstract\s+|open\s+|sealed\s+|data\s+|value\s+)*"
    r"(?:class|object|interface)\s+([A-Za-z0-9_]+)",
    re.MULTILINE,
)

#: Declarations whose name marks them as mock content rather than product code.
FIXTURE_NAME_MARKERS = ("Fixture", "Fixtures", "Demo", "Mock", "Sample", "Stub", "Fake")

#: The application package that owns the shipped entry point.
PRODUCTION_ROOT_PACKAGE = "com.inspira.app"

#: The module that renders the shipped catalogue.
PRODUCTION_RUNTIME_PACKAGE = "com.inspira.app.recovery"


class ReachabilityError(ValueError):
    """Raised when the repository layout cannot be analyzed."""


@dataclass(frozen=True)
class KotlinFile:
    """A single Kotlin source file with the facts the analyzer needs."""

    path: Path
    package: str
    imports: tuple[str, ...]
    lines: int
    declarations: tuple[str, ...] = ()

    @property
    def imported_packages(self) -> set[str]:
        packages: set[str] = set()
        for imported in self.imports:
            parts = imported.split(".")
            # A wildcard import names a package; a named import names a symbol
            # and therefore its enclosing package.
            if parts and parts[-1] == "*":
                packages.add(".".join(parts[:-1]))
            elif len(parts) > 1:
                packages.add(".".join(parts[:-1]))
        return packages


@dataclass
class ReachabilityReport:
    """The measured result of one analysis run."""

    root: Path
    main_packages: dict[str, list[str]] = field(default_factory=dict)
    test_packages: dict[str, list[str]] = field(default_factory=dict)
    reachable_packages: set[str] = field(default_factory=set)
    unreachable_main_files: list[str] = field(default_factory=list)
    unreachable_test_files: list[str] = field(default_factory=list)
    production_fixtures: list[str] = field(default_factory=list)
    unreachable_main_lines: int = 0
    total_main_lines: int = 0
    total_test_lines: int = 0
    entry_package: str = PRODUCTION_ROOT_PACKAGE

    def to_dict(self) -> dict:
        return {
            "entryPackage": self.entry_package,
            "reachablePackages": sorted(self.reachable_packages),
            "mainPackages": {k: sorted(v) for k, v in sorted(self.main_packages.items())},
            "unreachableMainFiles": sorted(self.unreachable_main_files),
            "unreachableMainLines": self.unreachable_main_lines,
            "totalMainLines": self.total_main_lines,
            "unreachableTestFiles": sorted(self.unreachable_test_files),
            "productionFixtures": sorted(self.production_fixtures),
            "totalTestLines": self.total_test_lines,
        }


def _kotlin_files(directory: Path) -> list[Path]:
    if not directory.is_dir():
        return []
    return sorted(directory.rglob("*.kt"))


def parse_kotlin_file(path: Path) -> KotlinFile:
    """Parse the package, imports and top-level declarations of one Kotlin file."""
    text = path.read_text(encoding="utf-8")
    package_match = PACKAGE_PATTERN.search(text)
    if package_match is None:
        raise ReachabilityError(f"{path} has no package declaration")
    imports = tuple(dict.fromkeys(IMPORT_PATTERN.findall(text)))
    declarations = tuple(dict.fromkeys(DECLARATION_PATTERN.findall(text)))
    return KotlinFile(
        path=path,
        package=package_match.group(1),
        imports=imports,
        lines=len(text.splitlines()),
        declarations=declarations,
    )


def parse_source_set(directory: Path) -> list[KotlinFile]:
    """Parse every Kotlin file under ``directory``."""
    return [parse_kotlin_file(path) for path in _kotlin_files(directory)]


def build_package_graph(files: list[KotlinFile]) -> dict[str, set[str]]:
    """Map each package to the packages it imports.

    Kotlin resolves same-package references without an import, so the graph is
    package granular: any import from package ``A`` makes the imported package
    reachable once ``A`` itself is reachable.
    """
    graph: dict[str, set[str]] = {}
    for source in files:
        targets = graph.setdefault(source.package, set())
        for package in source.imported_packages:
            if package:
                targets.add(package)
    return graph


def reachable_packages(graph: dict[str, set[str]], entry: str) -> set[str]:
    """Return every package reachable from ``entry``."""
    seen: set[str] = set()
    queue = [entry]
    while queue:
        current = queue.pop()
        if current in seen:
            continue
        seen.add(current)
        queue.extend(graph.get(current, set()) - seen)
    return seen


def is_fixture_declaration(name: str) -> bool:
    """Whether a top-level declaration name marks mock content."""
    return any(marker in name for marker in FIXTURE_NAME_MARKERS)


def analyze(root: Path) -> ReachabilityReport:
    """Analyze the repository at ``root`` and return a reachability report."""
    main_dir = root / "app/src/main/java"
    test_dir = root / "app/src/test/java"
    if not main_dir.is_dir():
        raise ReachabilityError(f"missing production source set: {main_dir}")

    main_files = parse_source_set(main_dir)
    test_files = parse_source_set(test_dir)
    if not main_files:
        raise ReachabilityError(f"no production Kotlin files under {main_dir}")

    # The production graph must be built from production sources only. Including
    # the test source set would let a test import mark a package as reachable
    # and would hide exactly the drift this analyzer exists to measure.
    graph = build_package_graph(main_files)
    reachable = reachable_packages(graph, PRODUCTION_ROOT_PACKAGE)

    report = ReachabilityReport(root=root, reachable_packages=reachable)
    for source in main_files:
        report.main_packages.setdefault(source.package, []).append(str(source.path))
        report.total_main_lines += source.lines
        if source.package not in reachable:
            report.unreachable_main_files.append(str(source.path))
            report.unreachable_main_lines += source.lines
        for declaration in source.declarations:
            if is_fixture_declaration(declaration):
                report.production_fixtures.append(f"{source.path}:{declaration}")

    for source in test_files:
        report.test_packages.setdefault(source.package, []).append(str(source.path))
        report.total_test_lines += source.lines
        if source.package not in reachable:
            report.unreachable_test_files.append(str(source.path))

    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path.cwd())
    parser.add_argument("--evidence", type=Path, default=None)
    args = parser.parse_args()

    try:
        report = analyze(args.repo_root.resolve())
    except ReachabilityError as error:
        parser.exit(1, f"{error}\n")

    payload = report.to_dict()
    if args.evidence is not None:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(
            json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    print(
        f"production reachability: {len(report.reachable_packages)} reachable packages, "
        f"{len(report.unreachable_main_files)} unreachable production files "
        f"({report.unreachable_main_lines} lines), "
        f"{len(report.production_fixtures)} production fixtures"
    )


if __name__ == "__main__":
    main()
