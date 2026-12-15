"""Classification of the image resources that ship inside the APK.

The historical fidelity harness renders with deterministic slices of the
immutable accepted reference. Those slices live in
``app/src/main/res/drawable-nodpi`` and are therefore packaged into every APK
even though the shipped application shows only a part of them.
`AGENTS.md` requires "no fixtures in runtime", so the debt has to be visible
instead of silent.

This module classifies every shipped image resource by *who asks for it*:

``production``
    the shipped application references it - real product material;
``harness``
    only the historical harness in ``app/src/test`` references it;
``tooling``
    only the visual-QA tooling and the reference manifests reference it, for
    example as a byte-pinned slice of the accepted reference;
``unused``
    nobody references it - dead weight.

The report prints the byte size of every class, so the decision to move the
harness media out of the APK can be taken with a number in front of it.

Run it directly::

    python -m tools.audit.resource_audit --repo-root .
"""

from __future__ import annotations

import argparse
import json
import re
from dataclasses import dataclass, field
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
PRODUCTION = "app/src/main/java"
TESTS = "app/src/test/java"
RESOURCES = "app/src/main/res"
MANIFEST = "app/src/main/AndroidManifest.xml"
TOOLING = "tools"
REFERENCES = "design/reference"

IMAGE_SUFFIXES = (".png", ".webp", ".jpg", ".jpeg", ".gif")
DRAWABLE_REFERENCE = re.compile(r"R\.drawable\.([A-Za-z0-9_]+)")
XML_REFERENCE = re.compile(r"@drawable/([A-Za-z0-9_]+)")


@dataclass
class ResourceClass:
    """One class of shipped image resources."""

    name: str
    files: list[str] = field(default_factory=list)
    bytes: int = 0

    def to_dict(self) -> dict:
        return {"name": self.name, "files": sorted(self.files), "bytes": self.bytes}


@dataclass
class ResourceReport:
    """The outcome of one classification run."""

    production: list[ResourceClass] = field(default_factory=list)
    harness: list[ResourceClass] = field(default_factory=list)
    tooling: list[ResourceClass] = field(default_factory=list)
    unused: list[ResourceClass] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not self.unused

    def to_dict(self) -> dict:
        return {
            "ok": self.ok,
            "production": [item.to_dict() for item in self.production],
            "harness": [item.to_dict() for item in self.harness],
            "tooling": [item.to_dict() for item in self.tooling],
            "unused": [item.to_dict() for item in self.unused],
            "harnessBytes": sum(item.bytes for item in self.harness),
            "toolingBytes": sum(item.bytes for item in self.tooling),
        }


def _read_kotlin(root: Path, relative: str) -> str:
    directory = root / relative
    if not directory.is_dir():
        return ""
    return "\n".join(path.read_text(encoding="utf-8") for path in sorted(directory.rglob("*.kt")))


def _read_text_files(root: Path, relative: str, suffixes: tuple[str, ...]) -> str:
    directory = root / relative
    if not directory.is_dir():
        return ""
    chunks = []
    for path in sorted(directory.rglob("*")):
        if path.is_file() and path.suffix.lower() in suffixes:
            try:
                chunks.append(path.read_text(encoding="utf-8"))
            except UnicodeDecodeError:
                continue
    return "\n".join(chunks)


def _production_xml(root: Path) -> str:
    chunks = []
    manifest = root / MANIFEST
    if manifest.is_file():
        chunks.append(manifest.read_text(encoding="utf-8"))
    chunks.append(_read_text_files(root, RESOURCES, (".xml",)))
    return "\n".join(chunks)


def classify(root: Path) -> ResourceReport:
    """Classify every shipped image resource of the repository at ``root``."""
    report = ResourceReport()

    production = set(DRAWABLE_REFERENCE.findall(_read_kotlin(root, PRODUCTION)))
    production |= set(XML_REFERENCE.findall(_production_xml(root)))
    harness = set(DRAWABLE_REFERENCE.findall(_read_kotlin(root, TESTS)))
    tooling_text = "\n".join(
        [
            _read_text_files(root, TOOLING, (".py", ".md", ".json", ".txt")),
            _read_text_files(root, REFERENCES, (".json", ".md")),
        ]
    )

    resources = root / RESOURCES
    if not resources.is_dir():
        return report

    buckets: dict[str, ResourceClass] = {}
    for path in sorted(resources.rglob("*")):
        if not path.is_file() or path.suffix.lower() not in IMAGE_SUFFIXES:
            continue
        if "drawable" not in path.parent.name:
            continue
        name = path.stem
        bucket = buckets.get(name)
        if bucket is None:
            bucket = buckets[name] = ResourceClass(name=name)
        bucket.files.append(path.relative_to(root).as_posix())
        bucket.bytes += path.stat().st_size

    for name, bucket in buckets.items():
        if name in production:
            report.production.append(bucket)
        elif name in harness:
            report.harness.append(bucket)
        elif name in tooling_text:
            report.tooling.append(bucket)
        else:
            report.unused.append(bucket)

    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path.cwd())
    parser.add_argument("--evidence", type=Path, default=None)
    args = parser.parse_args()

    report = classify(args.repo_root.resolve())
    payload = report.to_dict()

    if args.evidence is not None:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(
            json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    print(
        f"resource classification: production {len(report.production)}, "
        f"harness {len(report.harness)} ({payload['harnessBytes'] / 1024:.0f} KB), "
        f"tooling {len(report.tooling)} ({payload['toolingBytes'] / 1024:.0f} KB), "
        f"unused {len(report.unused)}"
    )
    if report.unused:
        for item in report.unused:
            print(f"  unused resource: {item.name}")
        raise SystemExit(1)


if __name__ == "__main__":
    main()
