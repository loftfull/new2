"""Classification of the image resources that ride along in the APK.

The historical fidelity harness renders with deterministic slices of the
immutable accepted reference. Those slices used to live in
``app/src/main/res/drawable-nodpi`` and were therefore packaged into every
APK even though the shipped application shows only a part of them.
``AGENTS.md`` requires "no fixtures in runtime", so the debt has to be
visible instead of silent - and the move to ``app/src/harness/res`` has to
stay done.

This module classifies every image resource of every Android source set by
*who asks for it*:

``production``
    the shipped application references it - real product material;
``harness``
    the historical harness in ``app/src/test`` references it, either
    statically (``R.drawable.name``) or dynamically (the name reaches
    ``Resources.getIdentifier`` through the canonical media contract);
``tooling``
    only the visual-QA tooling and the reference manifests reference it;
``unused``
    nobody references it - dead weight.

The report also answers the second question: *where does the file live?* A
resource that only the harness needs must not sit in ``app/src/main/res``,
because that source set is packaged into every APK. The check fails when it
does, so the move cannot silently be undone.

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
ANDROID_SOURCES = "app/src"
RESOURCES = "app/src/main/res"
MANIFEST = "app/src/main/AndroidManifest.xml"
TOOLING = "tools"
REFERENCES = "design/reference"

# The source set that every distributable APK contains.
SHIPPED_SOURCE_SET = "main"

IMAGE_SUFFIXES = (".png", ".webp", ".jpg", ".jpeg", ".gif")
DRAWABLE_REFERENCE = re.compile(r"R\.drawable\.([A-Za-z0-9_]+)")
XML_REFERENCE = re.compile(r"@drawable/([A-Za-z0-9_]+)")


@dataclass
class ResourceClass:
    """One class of image resources."""

    name: str
    files: list[str] = field(default_factory=list)
    bytes: int = 0
    source_sets: list[str] = field(default_factory=list)

    @property
    def shipped(self) -> bool:
        """True when the file sits in a source set that every APK contains."""
        return SHIPPED_SOURCE_SET in self.source_sets

    def to_dict(self) -> dict:
        return {
            "name": self.name,
            "files": sorted(self.files),
            "bytes": self.bytes,
            "sourceSets": sorted(self.source_sets),
            "shipped": self.shipped,
        }


@dataclass
class ResourceReport:
    """The outcome of one classification run."""

    production: list[ResourceClass] = field(default_factory=list)
    harness: list[ResourceClass] = field(default_factory=list)
    tooling: list[ResourceClass] = field(default_factory=list)
    unused: list[ResourceClass] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        """No dead weight and no harness media in a distributable APK."""
        return not self.unused and not self.shipped_debt

    @property
    def shipped_debt(self) -> list[ResourceClass]:
        """Non-production resources that still ride along in every APK."""
        return [
            item
            for group in (self.harness, self.tooling)
            for item in group
            if item.shipped
        ]

    def to_dict(self) -> dict:
        return {
            "ok": self.ok,
            "production": [item.to_dict() for item in self.production],
            "harness": [item.to_dict() for item in self.harness],
            "tooling": [item.to_dict() for item in self.tooling],
            "unused": [item.to_dict() for item in self.unused],
            "harnessBytes": sum(item.bytes for item in self.harness),
            "toolingBytes": sum(item.bytes for item in self.tooling),
            "shippedBytes": sum(item.bytes for item in self.production),
            "shippedDebt": [item.name for item in self.shipped_debt],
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


def _harness_reference(name: str, harness_text: str) -> bool:
    """Does the harness ask for the resource with this name?

    The harness reaches some media dynamically: the canonical media contract
    keeps the *name* of the derivative and resolves it through
    ``Resources.getIdentifier``. A name that appears as a string literal in
    the harness is therefore a request just like ``R.drawable.name``.
    """
    if name in DRAWABLE_REFERENCE.findall(harness_text):
        return True
    return f'"{name}"' in harness_text or f"'{name}'" in harness_text


def _collect(root: Path) -> dict[str, ResourceClass]:
    """Collect every image resource of every Android source set."""
    sources = root / ANDROID_SOURCES
    buckets: dict[str, ResourceClass] = {}
    if not sources.is_dir():
        return buckets

    for source_set in sorted(path for path in sources.iterdir() if path.is_dir()):
        resources = source_set / "res"
        if not resources.is_dir():
            continue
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
            if source_set.name not in bucket.source_sets:
                bucket.source_sets.append(source_set.name)

    return buckets


def classify(root: Path) -> ResourceReport:
    """Classify every image resource of the repository at ``root``."""
    report = ResourceReport()

    production = set(DRAWABLE_REFERENCE.findall(_read_kotlin(root, PRODUCTION)))
    production |= set(XML_REFERENCE.findall(_production_xml(root)))
    harness_text = _read_kotlin(root, TESTS)
    tooling_text = "\n".join(
        [
            _read_text_files(root, TOOLING, (".py", ".md", ".json", ".txt")),
            _read_text_files(root, REFERENCES, (".json", ".md")),
        ]
    )

    for name, bucket in _collect(root).items():
        if name in production:
            report.production.append(bucket)
        elif _harness_reference(name, harness_text):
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
        f"resource classification: production {len(report.production)} "
        f"({payload['shippedBytes'] / 1024:.0f} KB in the APK), "
        f"harness {len(report.harness)} ({payload['harnessBytes'] / 1024:.0f} KB), "
        f"tooling {len(report.tooling)} ({payload['toolingBytes'] / 1024:.0f} KB), "
        f"unused {len(report.unused)}"
    )
    for item in report.unused:
        print(f"  unused resource: {item.name}")
    for item in report.shipped_debt:
        print(f"  shipped harness media: {item.name} ({item.files[0]})")
    if not report.ok:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
