"""The contract of the states of the import pipeline.

The state of a material is stored in the database as a string, so it was
spelled out wherever it was compared. A misspelled comparison was
invisible: the compiler accepts a string against a string, and the
material silently stayed in a state the screen did not know.

The vocabulary is typed now, in `ImportState`. The stored values did not
change, so every material of every archive keeps its state.
"""

from __future__ import annotations

import re
from pathlib import Path

RECOVERY = Path(__file__).resolve().parents[3] / "app/src/main/java/com/inspira/app/recovery"
IMPORT_STATE = RECOVERY / "ImportState.kt"

STATES = ("QUEUED", "PROCESSING", "READY", "PARTIAL", "CANCELLED", "FAILED", "ERROR")


def _source(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def test_the_vocabulary_is_declared_once() -> None:
    source = _source(IMPORT_STATE)
    assert "internal enum class ImportState" in source
    for value in STATES:
        assert f'"{value}"' in source, value


def test_the_stored_values_did_not_change() -> None:
    """A material of an old archive keeps its state."""
    source = _source(IMPORT_STATE)
    for value in STATES:
        assert f'{value}("' not in source  # the value is a parameter, not a name
    pairs = [
        ("Queued", "QUEUED"),
        ("Processing", "PROCESSING"),
        ("Ready", "READY"),
        ("Partial", "PARTIAL"),
        ("Cancelled", "CANCELLED"),
        ("Failed", "FAILED"),
        ("Error", "ERROR"),
    ]
    for name, value in pairs:
        assert f'{name}("{value}")' in source, name


def test_no_production_file_spells_a_state_out() -> None:
    """A state outside the enumeration is a state that can drift."""
    offenders = []
    for path in sorted(RECOVERY.glob("*.kt")):
        if path.name == "ImportState.kt":
            continue
        text = _source(path)
        for value in STATES:
            if f'"{value}"' in text:
                offenders.append(f"{path.name}: {value}")
    assert not offenders, offenders


def test_the_screens_compare_typed_states() -> None:
    for name in ("RecoveryCatalog.kt", "RecoveryDetail.kt", "ReelsViewer.kt", "LibraryManagement.kt"):
        text = _source(RECOVERY / name)
        assert "ImportState." in text, name
        assert ".state ==" not in text, name
        assert ".state in setOf" not in text, name


def test_the_entry_knows_its_typed_state() -> None:
    store = _source(RECOVERY / "LibraryStore.kt")
    assert "val importState get() = ImportState.of(state)" in store
    assert "importState in setOf(ImportState.Queued, ImportState.Processing)" in store


def test_the_raw_state_is_read_in_one_place_only() -> None:
    """The stored value is read once, and the rest of the code reads a type."""
    offenders = []
    for path in sorted(RECOVERY.glob("*.kt")):
        if path.name in ("ImportState.kt", "LibraryStore.kt"):
            continue
        for line in _source(path).splitlines():
            if re.search(r"\.state\b", line) and '"state"' not in line:
                offenders.append(f"{path.name}: {line.strip()}")
    assert not offenders, offenders


def test_the_entry_knows_its_typed_state_after_a_change() -> None:
    """The state is read from the record, not remembered from the beginning.

    The record of a material is mutated in place while it is imported, so a
    state that was remembered would go stale.
    """
    store = _source(RECOVERY / "LibraryStore.kt")
    assert "val importState get() = ImportState.of(state)" in store


def test_an_unknown_state_resolves_to_nothing() -> None:
    """An old archive with a state nobody wrote is not a crash."""
    source = _source(IMPORT_STATE)
    assert "fun of(value: String?): ImportState? = entries.firstOrNull { it.value == value }" in source
