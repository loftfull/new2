"""Guards that keep the shipped application's capabilities complete and honest.

``docs/CODEBASE_ANALYSIS.md`` describes an application with five sections, a
settings drawer and an end-to-end import pipeline. Describing it in prose is
not a guarantee: a section can lose its handler, a settings row can be added
without being reachable, a pipeline stage can be deleted while the
documentation keeps promising it.

The audit module below turns the inventory into a contract. These tests keep
the contract honest in both directions:

* every declared capability must still be implemented in the source;
* every settings row and bottom-navigation destination in the code must be
  part of the declared inventory.

The ratchet is zero for undeclared surfaces, so a new feature cannot be added
without also documenting it in the inventory.
"""

from pathlib import Path

import pytest

from tools.audit.app_audit import (
    Capability,
    audit,
    capabilities,
)


ROOT = Path(__file__).resolve().parents[3]


def _report():
    report = audit(ROOT)
    assert report.ok, report.to_dict()
    return report


def test_every_declared_capability_is_implemented() -> None:
    """No declared section, setting or pipeline stage may be missing."""
    report = _report()
    assert not report.missing_files
    assert not report.missing_symbols


def test_no_undocumented_settings_row() -> None:
    """A settings row that is not in the inventory is an undocumented surface."""
    report = _report()
    assert not report.undeclared_settings


def test_no_undocumented_bottom_navigation_destination() -> None:
    """A destination that is not in the inventory is an undocumented surface."""
    report = _report()
    assert not report.undeclared_sections


def test_inventory_covers_every_recovery_source_file() -> None:
    """The audit must look at the whole runtime, not at a hand-picked subset.

    A capability inventory that ignores half of the production package can
    report "everything is implemented" while a third of the application is
    never checked. Every production file has to belong to at least one
    capability, otherwise it is silently unaudited.
    """
    report = _report()
    audited = {capability.file for capability in report.capabilities}
    runtime = ROOT / "app/src/main/java/com/inspira/app/recovery"

    uncovered = sorted(
        path.relative_to(ROOT).as_posix()
        for path in runtime.glob("*.kt")
        if path.relative_to(ROOT).as_posix() not in audited
    )
    assert not uncovered, (
        "production files outside the capability inventory: "
        + ", ".join(uncovered)
    )


def test_inventory_is_grouped_by_kind() -> None:
    """The inventory has to stay readable as four separate questions."""
    report = _report()
    groups = {capability.group for capability in report.capabilities}
    assert groups == {"section", "settings", "pipeline", "runtime"}


def test_capability_ids_are_unique() -> None:
    """Two capabilities with one id would make the report ambiguous."""
    ids = [capability.id for capability in capabilities()]
    assert len(ids) == len(set(ids))


def test_audit_is_deterministic() -> None:
    """Running the audit twice must produce the same verdict."""
    first = audit(ROOT).to_dict()
    second = audit(ROOT).to_dict()
    assert first == second


def test_audit_reports_a_broken_repository() -> None:
    """The audit must fail loudly when an implementation disappears."""
    broken = ROOT / "app/src/main/java/com/inspira/app/recovery/LibraryStore.kt"
    assert broken.is_file()

    original = broken.read_text(encoding="utf-8")
    try:
        broken.write_text(original.replace("fun importArchive(", "fun renamedArchive("), encoding="utf-8")
        report = audit(ROOT)
        assert not report.ok
        assert any("importArchive" in symbol for symbol in report.missing_symbols)
    finally:
        broken.write_text(original, encoding="utf-8")


def test_audit_detects_a_missing_implementation_file(tmp_path: Path) -> None:
    """A capability pointing at a file that does not exist must be reported."""
    report = audit(tmp_path)
    assert not report.ok
    assert report.missing_files
