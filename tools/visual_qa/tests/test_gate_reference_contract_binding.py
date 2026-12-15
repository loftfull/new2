"""The combined gate must refuse a reference that is not its contract's canonical image."""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.phase1_gate import evaluate_phase1_gate


def _png(path: Path) -> None:
    Image.fromarray(np.full((1480, 768, 3), 255, dtype=np.uint8)).save(path)


def _tree(path: Path) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
                "root": {
                    "type": "screen",
                    "bounds": [0, 0, 768, 1480],
                    "children": [
                        {
                            "type": "compose",
                            "testTag": "anchor",
                            "bounds": [28, 93, 744, 475],
                            "children": [],
                        }
                    ],
                },
            }
        ),
        encoding="utf-8",
    )


def _expectations(path: Path, canonical_reference: str) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": "material-detail",
                "uiTreeExpectations": [
                    {
                        "id": "anchor",
                        "selector": {"testTag": "anchor"},
                        "expectedBounds": [28, 93, 744, 475],
                        "tolerancePx": 4,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "exact-canonical-media-frame",
                            "canonicalReference": canonical_reference,
                            "measurementPath": "synthetic#anchor",
                            "method": "synthetic binding fixture",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def test_a_contract_naming_two_references_is_refused(tmp_path: Path) -> None:
    reference, actual = tmp_path / "material-detail-reference.png", tmp_path / "a.png"
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _png(reference)
    _png(actual)
    _tree(tree)
    _expectations(expectations, "synthetic/material-detail-reference.png")
    payload = json.loads(expectations.read_text(encoding="utf-8"))
    extra = json.loads(json.dumps(payload["uiTreeExpectations"][0]))
    extra["id"] = "anchor-2"
    extra["measurementEvidence"]["canonicalReference"] = "synthetic/saved-grid-reference.png"
    payload["uiTreeExpectations"].append(extra)
    expectations.write_text(json.dumps(payload), encoding="utf-8")

    with pytest.raises(ValueError, match="exactly one"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_every_shipped_contract_declares_exactly_one_reference() -> None:
    measurement = Path(__file__).resolve().parents[3] / "design/reference/measurement"
    for contract in sorted(measurement.glob("*-ui-tree.json")):
        payload = json.loads(contract.read_text(encoding="utf-8"))
        declared = {
            item["measurementEvidence"]["canonicalReference"]
            for item in payload["uiTreeExpectations"]
        }
        assert len(declared) == 1, f"{contract.name} declares {sorted(declared)}"


REPO = Path(__file__).resolve().parents[3]
MANIFEST = REPO / "design/reference/derived/materialization-manifest.json"
CANONICAL_DETAIL = "design/reference/derived/material-detail-reference.png"


def test_the_wrong_canonical_reference_is_refused_by_content(tmp_path: Path) -> None:
    import shutil

    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(REPO / "design/reference/derived/saved-grid-reference.png", reference)
    actual, tree, expectations = tmp_path / "a.png", tmp_path / "t.json", tmp_path / "e.json"
    _png(actual)
    _tree(tree)
    _expectations(expectations, CANONICAL_DETAIL)

    with pytest.raises(ValueError, match="content"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_the_declared_canonical_reference_is_accepted_by_content(tmp_path: Path) -> None:
    import shutil

    reference = tmp_path / "renamed.png"
    shutil.copyfile(REPO / CANONICAL_DETAIL, reference)
    actual, tree, expectations = tmp_path / "a.png", tmp_path / "t.json", tmp_path / "e.json"
    _png(actual)
    _tree(tree)
    _expectations(expectations, CANONICAL_DETAIL)

    _passed, payload = evaluate_phase1_gate(
        reference, actual, tree, expectations, tmp_path / "out"
    )
    assert payload["status"] in {"passed", "failed"}


def test_a_drifted_canonical_reference_is_refused(tmp_path: Path) -> None:
    import shutil

    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(REPO / CANONICAL_DETAIL, reference)
    data = bytearray(reference.read_bytes())
    data[-1] ^= 0xFF
    reference.write_bytes(bytes(data))
    actual, tree, expectations = tmp_path / "a.png", tmp_path / "t.json", tmp_path / "e.json"
    _png(actual)
    _tree(tree)
    _expectations(expectations, CANONICAL_DETAIL)

    with pytest.raises(ValueError, match="content"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_the_manifest_sha256_still_matches_every_derived_reference() -> None:
    import hashlib

    payload = json.loads(MANIFEST.read_text(encoding="utf-8"))
    entries = [item for item in payload["assets"] if item.get("kind") == "reference"]
    assert len(entries) == 5
    for entry in entries:
        blob = (REPO / entry["path"]).read_bytes()
        assert hashlib.sha256(blob).hexdigest() == entry["sha256"], entry["path"]


def _synthetic_case(tmp_path: Path, declared: str) -> tuple[Path, Path, Path, Path]:
    import shutil

    reference = tmp_path / Path(declared).name
    Image.fromarray(np.full((1480, 768, 3), 200, dtype=np.uint8)).save(reference)
    actual = tmp_path / "actual.png"
    shutil.copyfile(reference, actual)
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree)
    _expectations(expectations, declared)
    return reference, actual, tree, expectations


def test_an_unregistered_contract_cannot_certify(tmp_path: Path) -> None:
    reference, actual, tree, expectations = _synthetic_case(
        tmp_path, "nowhere/whatever-reference.png"
    )

    with pytest.raises(ValueError, match="not a registered canonical reference"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_a_missing_manifest_fails_closed(tmp_path: Path, monkeypatch) -> None:
    from tools.visual_qa import phase1_gate as module
    import shutil

    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(REPO / CANONICAL_DETAIL, reference)
    actual = tmp_path / "a.png"
    _png(actual)
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree)
    _expectations(expectations, CANONICAL_DETAIL)
    monkeypatch.setattr(module, "_REFERENCE_MANIFEST", tmp_path / "absent.json")

    with pytest.raises(ValueError, match="manifest"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_a_manifest_entry_without_a_sha256_fails_closed(tmp_path: Path, monkeypatch) -> None:
    from tools.visual_qa import phase1_gate as module
    import shutil

    reference = tmp_path / "material-detail-reference.png"
    shutil.copyfile(REPO / CANONICAL_DETAIL, reference)
    actual = tmp_path / "a.png"
    _png(actual)
    tree, expectations = tmp_path / "t.json", tmp_path / "e.json"
    _tree(tree)
    _expectations(expectations, CANONICAL_DETAIL)
    crippled = tmp_path / "manifest.json"
    crippled.write_text(
        json.dumps({"assets": [{"kind": "reference", "path": CANONICAL_DETAIL}]}),
        encoding="utf-8",
    )
    monkeypatch.setattr(module, "_REFERENCE_MANIFEST", crippled)

    with pytest.raises(ValueError, match="no sha256"):
        evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_the_real_workflow_pairings_survive_the_binding() -> None:
    import re
    from tools.visual_qa.phase1_gate import _require_matching_screen

    workflow = (REPO / ".github/workflows/android-foundation.yml").read_text(encoding="utf-8")
    block = re.search(r"PHASE1_VISUAL_SCREENS=\((.*?)\n\s*\)", workflow, re.DOTALL)
    assert block is not None

    rows = [
        line.strip().strip('"').split("|")
        for line in block.group(1).splitlines()
        if line.strip()
    ]
    assert len(rows) == 5

    for _screen_id, reference, _actual, _ui_tree, expectations in rows:
        _require_matching_screen(REPO / reference, REPO / expectations)
