from hashlib import sha256
from pathlib import Path

import numpy as np
from PIL import Image
import pytest

from tools.visual_qa.reference import ReferenceCropSpec, prepare_reference


def _png(path: Path, width: int = 10, height: int = 12) -> str:
    arr = np.zeros((height, width, 3), dtype=np.uint8)
    arr[..., 0] = np.arange(width, dtype=np.uint8)[None, :]
    Image.fromarray(arr, "RGB").save(path)
    return sha256(path.read_bytes()).hexdigest()


def test_prepare_reference_verifies_hash_and_crops_exact_pixels(tmp_path: Path):
    source = tmp_path / "source.png"
    source_sha = _png(source)
    out = tmp_path / "derived.png"
    spec = ReferenceCropSpec(
        screen_id="topics",
        source_sha256=source_sha,
        source_width_px=10,
        source_height_px=12,
        crop_x_px=2,
        crop_y_px=3,
        crop_width_px=5,
        crop_height_px=4,
    )

    metadata = prepare_reference(source, out, spec)

    assert Image.open(out).size == (5, 4)
    assert metadata["sourceSha256"] == source_sha
    assert metadata["derivedWidthPx"] == 5
    assert metadata["derivedHeightPx"] == 4
    assert np.asarray(Image.open(out))[0, 0, 0] == 2


def test_prepare_reference_rejects_wrong_source_hash(tmp_path: Path):
    source = tmp_path / "source.png"
    _png(source)
    spec = ReferenceCropSpec(
        screen_id="topics",
        source_sha256="0" * 64,
        source_width_px=10,
        source_height_px=12,
        crop_x_px=0,
        crop_y_px=0,
        crop_width_px=10,
        crop_height_px=12,
    )

    with pytest.raises(ValueError, match="hash mismatch"):
        prepare_reference(source, tmp_path / "derived.png", spec)


def test_prepared_reference_metadata_measures_the_written_file(tmp_path):
    from PIL import Image as _Image

    from tools.visual_qa.reference import (
        ReferenceCropSpec,
        prepare_reference,
        sha256_file,
    )

    source = tmp_path / "source.png"
    _Image.new("RGB", (941, 1672), (255, 255, 255)).save(source)

    spec = ReferenceCropSpec(
        screen_id="topics",
        source_sha256=sha256_file(source),
        source_width_px=941,
        source_height_px=1672,
        crop_x_px=87,
        crop_y_px=100,
        crop_width_px=768,
        crop_height_px=1480,
    )
    output = tmp_path / "prepared.png"
    metadata = prepare_reference(source, output, spec)

    assert (metadata["derivedWidthPx"], metadata["derivedHeightPx"]) == (768, 1480)
    with _Image.open(output) as written:
        assert written.size == (metadata["derivedWidthPx"], metadata["derivedHeightPx"])
    assert metadata["derivedReferenceSha256"] == sha256_file(output)
