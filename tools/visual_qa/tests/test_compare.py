from pathlib import Path

import numpy as np
from PIL import Image

from tools.visual_qa.compare import RectMask, compare_images


def _save(path: Path, array: np.ndarray) -> None:
    Image.fromarray(array.astype(np.uint8), "RGB").save(path)


def test_identical_images_have_perfect_metrics(tmp_path: Path):
    ref = np.full((40, 30, 3), 255, dtype=np.uint8)
    a = tmp_path / "ref.png"
    b = tmp_path / "actual.png"
    _save(a, ref)
    _save(b, ref)

    result = compare_images(a, b)

    assert result.ssim == 1.0
    assert result.changed_pixel_ratio == 0.0
    assert result.max_abs_channel_delta == 0


def test_changed_region_reduces_similarity_and_counts_changed_pixels(tmp_path: Path):
    ref = np.full((40, 30, 3), 255, dtype=np.uint8)
    actual = ref.copy()
    actual[10:20, 5:15] = 0
    a = tmp_path / "ref.png"
    b = tmp_path / "actual.png"
    _save(a, ref)
    _save(b, actual)

    result = compare_images(a, b, pixel_delta_threshold=8)

    assert result.ssim < 1.0
    assert 0.08 < result.changed_pixel_ratio < 0.09
    assert result.max_abs_channel_delta == 255


def test_masked_region_is_excluded_from_metrics(tmp_path: Path):
    ref = np.full((40, 30, 3), 255, dtype=np.uint8)
    actual = ref.copy()
    actual[0:8, :] = 0
    a = tmp_path / "ref.png"
    b = tmp_path / "actual.png"
    _save(a, ref)
    _save(b, actual)

    result = compare_images(a, b, masks=[RectMask(x=0, y=0, width=30, height=8)])

    assert result.ssim == 1.0
    assert result.changed_pixel_ratio == 0.0


def test_size_mismatch_fails_without_explicit_normalization(tmp_path: Path):
    a = tmp_path / "ref.png"
    b = tmp_path / "actual.png"
    _save(a, np.full((40, 30, 3), 255, dtype=np.uint8))
    _save(b, np.full((41, 30, 3), 255, dtype=np.uint8))

    try:
        compare_images(a, b)
    except ValueError as exc:
        assert "same dimensions" in str(exc)
    else:
        raise AssertionError("expected ValueError")
