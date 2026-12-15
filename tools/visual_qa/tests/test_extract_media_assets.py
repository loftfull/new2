from hashlib import sha256
import io
import json
from pathlib import Path
import zipfile

from PIL import Image
import pytest

from tools.visual_qa.extract_media_assets import extract_contract


def _png_bytes(image: Image.Image) -> bytes:
    out = io.BytesIO()
    image.convert("RGB").save(out, format="PNG", optimize=True)
    return out.getvalue()


def test_extract_contract_writes_hash_verified_lossless_slice(tmp_path: Path):
    source = Image.new("RGB", (8, 8), "white")
    for x in range(2, 6):
        for y in range(3, 7):
            source.putpixel((x, y), (x * 20, y * 20, 40))

    source_bytes = _png_bytes(source)
    archive_path = tmp_path / "refs.zip"
    with zipfile.ZipFile(archive_path, "w") as archive:
        archive.writestr("refs/canonical.png", source_bytes)

    app = source.crop((1, 1, 7, 7))
    expected_slice = app.crop((1, 2, 5, 6))
    expected_bytes = _png_bytes(expected_slice)
    expected_sha = sha256(expected_bytes).hexdigest()

    contract = {
        "schemaVersion": 1,
        "screenId": "test",
        "sourceReference": {
            "fileName": "canonical.png",
            "sha256": sha256(source_bytes).hexdigest(),
            "appCrop": {"xPx": 1, "yPx": 1, "widthPx": 6, "heightPx": 6},
        },
        "slices": [{
            "materialId": "fixture",
            "resourceName": "fixture_media",
            "xPx": 1,
            "yPx": 2,
            "widthPx": 4,
            "heightPx": 4,
            "derivedPngSha256": expected_sha,
        }],
    }
    contract_path = tmp_path / "contract.json"
    contract_path.write_text(json.dumps(contract), encoding="utf-8")

    evidence = extract_contract(archive_path, contract_path, tmp_path / "out")

    output = tmp_path / "out/fixture_media.png"
    assert output.read_bytes() == expected_bytes
    assert evidence == [{
        "screenId": "test",
        "materialId": "fixture",
        "resourceName": "fixture_media",
        "widthPx": 4,
        "heightPx": 4,
        "sha256": expected_sha,
        "path": str(output),
    }]


def test_extract_contract_fails_closed_on_canonical_source_hash_drift(tmp_path: Path):
    source_bytes = _png_bytes(Image.new("RGB", (4, 4), "white"))
    archive_path = tmp_path / "refs.zip"
    with zipfile.ZipFile(archive_path, "w") as archive:
        archive.writestr("canonical.png", source_bytes)

    contract = {
        "schemaVersion": 1,
        "screenId": "test",
        "sourceReference": {
            "fileName": "canonical.png",
            "sha256": "0" * 64,
            "appCrop": {"xPx": 0, "yPx": 0, "widthPx": 4, "heightPx": 4},
        },
        "slices": [{
            "materialId": "fixture",
            "resourceName": "fixture_media",
            "xPx": 0,
            "yPx": 0,
            "widthPx": 2,
            "heightPx": 2,
            "derivedPngSha256": "0" * 64,
        }],
    }
    contract_path = tmp_path / "contract.json"
    contract_path.write_text(json.dumps(contract), encoding="utf-8")

    with pytest.raises(ValueError, match="canonical source hash mismatch"):
        extract_contract(archive_path, contract_path, tmp_path / "out")
