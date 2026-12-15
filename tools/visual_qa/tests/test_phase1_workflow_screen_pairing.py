"""Each workflow row must pair a reference with ITS OWN screen's expectations.

`PHASE1_VISUAL_SCREENS` is a hand-maintained shell array of five rows shaped
`SCREEN_ID|REFERENCE|ACTUAL|UI_TREE|EXPECTATIONS` - 25 fields where one wrong
path silently gates a screen against another screen's contract.

The existing coverage test cannot catch that. It asserts only that each screen
id and each path appears *somewhere* in the workflow text, so a row pairing the
Saved reference with the Topics expectations still contains every required
substring and passes. It also compares the workflow against a hard-coded copy of
the same data, which is a copy-consistency check rather than a correctness one:
if both copies were edited together, or the copy was written from the workflow,
a wrong pairing agrees with itself.

This checks each row against the contracts instead - the actual source of truth.
Every expectation in a screen contract declares `measurementEvidence
.canonicalReference`, which names that screen's derived reference PNG, so a row
is self-consistent only when the reference it passes is the one its own
expectations file declares.
"""

from __future__ import annotations

import json
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / ".github/workflows/android-foundation.yml"

FIELDS = ("screen_id", "reference", "actual", "ui_tree", "expectations")


def _rows(workflow_text: str) -> list[dict[str, str]]:
    block = re.search(
        r"PHASE1_VISUAL_SCREENS=\((.*?)\n\s*\)", workflow_text, re.DOTALL
    )
    assert block is not None, "PHASE1_VISUAL_SCREENS array not found in the workflow"
    rows = []
    for line in block.group(1).splitlines():
        line = line.strip().strip('"')
        if not line:
            continue
        parts = line.split("|")
        assert len(parts) == len(FIELDS), f"malformed screen row: {line}"
        rows.append(dict(zip(FIELDS, parts)))
    return rows


def _declared_reference(expectations_path: Path) -> str:
    payload = json.loads(expectations_path.read_text(encoding="utf-8"))
    declared = {
        item["measurementEvidence"]["canonicalReference"]
        for item in payload["uiTreeExpectations"]
        if isinstance(item.get("measurementEvidence"), dict)
        and item["measurementEvidence"].get("canonicalReference")
    }
    assert len(declared) == 1, (
        f"{expectations_path.name} declares {len(declared)} canonical references; "
        "one screen contract must name exactly one"
    )
    return next(iter(declared))


def test_every_workflow_row_pairs_a_reference_with_its_own_contract() -> None:
    rows = _rows(WORKFLOW.read_text(encoding="utf-8"))
    assert len(rows) == 5, f"expected five protected screens, found {len(rows)}"

    for row in rows:
        expectations = ROOT / row["expectations"]
        assert expectations.is_file(), f"missing contract {row['expectations']}"
        declared = _declared_reference(expectations)
        assert row["reference"] == declared, (
            f"workflow row {row['screen_id']!r} gates {row['reference']} against "
            f"{row['expectations']}, whose expectations declare {declared}. "
            "The reference and the contract belong to different screens."
        )


def test_every_workflow_row_keeps_actual_and_ui_tree_on_the_same_capture() -> None:
    """The ACTUAL and its UI tree must come from one capture, not two screens."""
    for row in _rows(WORKFLOW.read_text(encoding="utf-8")):
        actual_stem = Path(row["actual"]).name.removesuffix(".png")
        tree_stem = Path(row["ui_tree"]).name.removesuffix(".uitree.json")
        assert actual_stem == tree_stem, (
            f"workflow row {row['screen_id']!r} pairs ACTUAL {actual_stem} with "
            f"UI tree {tree_stem}; both must come from the same capture"
        )
        assert actual_stem.startswith(row["screen_id"]), (
            f"workflow row {row['screen_id']!r} captures {actual_stem}"
        )


def test_the_five_contracts_are_each_gated_exactly_once() -> None:
    rows = _rows(WORKFLOW.read_text(encoding="utf-8"))
    for field in ("reference", "expectations", "actual", "ui_tree", "screen_id"):
        values = [row[field] for row in rows]
        assert len(set(values)) == len(values), (
            f"duplicate {field} across workflow rows: {values}"
        )
