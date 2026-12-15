from __future__ import annotations

from io import BytesIO
import json
from pathlib import Path

from PIL import Image

from tools.visual_qa.canonical_identity import PROTECTED_REFERENCE_SCREEN_IDS
from tools.visual_qa.materialize_canonical_assets import (
    DEFAULT_SCREEN_CONTRACT_NAMES,
    _asset_record,
)


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
MANIFEST = ROOT / "design/reference/derived/materialization-manifest.json"


def test_materializer_reference_record_persists_explicit_screen_identity() -> None:
    out = BytesIO()
    Image.new("RGB", (2, 2), (1, 2, 3)).save(out, format="PNG")
    record = _asset_record(
        "reference",
        Path("design/reference/derived/topics-home-reference.png"),
        out.getvalue(),
        screen_id="topics",
    )
    assert record["screenId"] == "topics"


def test_every_persisted_reference_record_binds_the_measurement_screen_id() -> None:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    references = {
        item["path"]: item
        for item in manifest["assets"]
        if item.get("kind") == "reference"
    }
    assert len(references) == 5
    for contract_name in DEFAULT_SCREEN_CONTRACT_NAMES:
        contract = json.loads((MEASUREMENT / contract_name).read_text(encoding="utf-8"))
        reference_path = f"design/reference/derived/{Path(contract_name).stem}-reference.png"
        record = references[reference_path]
        assert isinstance(contract.get("screenId"), str) and contract["screenId"].strip()
        assert record.get("screenId") == contract["screenId"], reference_path


def test_reference_manifest_paths_bind_exact_protected_screen_ids() -> None:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    actual = {
        item["path"]: item.get("screenId")
        for item in manifest["assets"]
        if item.get("kind") == "reference"
    }
    expected = {
        f"design/reference/derived/{Path(contract_name).stem}-reference.png": screen_id
        for contract_name, screen_id in PROTECTED_REFERENCE_SCREEN_IDS.items()
    }
    assert actual == expected
