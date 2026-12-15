from pathlib import Path

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.compare import RectMask
from tools.visual_qa.gate import GateThresholds, evaluate_gate, mismatch_regions


def _save(path: Path, array: np.ndarray) -> None:
    Image.fromarray(array.astype(np.uint8), "RGB").save(path)


def test_gate_writes_evidence_and_passes_identical_images(tmp_path: Path):
    ref = np.full((40, 30, 3), 240, dtype=np.uint8)
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, ref)

    passed, payload = evaluate_gate(reference, actual, tmp_path / "out")

    assert passed is True
    assert payload["metrics"]["ssim"] == 1.0
    assert payload["mismatchRegions"] == []
    assert (tmp_path / "out" / "metrics.json").exists()
    assert (tmp_path / "out" / "overlay.png").exists()
    assert (tmp_path / "out" / "diff-heatmap.png").exists()


def test_gate_fails_material_change_and_reports_largest_region(tmp_path: Path):
    ref = np.full((40, 30, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[10:30, 5:25] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    passed, payload = evaluate_gate(
        reference,
        actual,
        tmp_path / "out",
        thresholds=GateThresholds(min_ssim=0.99, max_changed_pixel_ratio=0.01),
    )

    assert passed is False
    assert payload["metrics"]["changed_pixel_ratio"] > 0.01
    assert payload["mismatchRegions"][0] == {
        "x": 5,
        "y": 10,
        "width": 20,
        "height": 20,
        "pixel_area": 400,
        "max_abs_channel_delta": 255,
        "extent": 1.0,
        "significant": False,
    }
    assert payload["significantMismatchRegions"] == []


def test_mismatch_regions_ignore_explicit_masks(tmp_path: Path):
    ref = np.full((50, 50, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[2:12, 2:12] = 0
    actual_arr[30:45, 25:45] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    regions = mismatch_regions(
        reference,
        actual,
        masks=[RectMask(x=0, y=0, width=15, height=15)],
    )

    assert len(regions) == 1
    assert regions[0].x == 25
    assert regions[0].y == 30
    assert regions[0].width == 20
    assert regions[0].height == 15
    assert regions[0].pixel_area == 300


def test_displaced_component_fails_gate_even_when_global_metrics_pass(tmp_path: Path):
    ref = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[100:150, 100:140] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    passed, payload = evaluate_gate(reference, actual, tmp_path / "out")

    assert payload["metrics"]["ssim"] >= payload["thresholds"]["min_ssim"]
    assert payload["metrics"]["changed_pixel_ratio"] <= payload["thresholds"]["max_changed_pixel_ratio"]
    assert passed is False
    assert len(payload["significantMismatchRegions"]) == 1
    region = payload["significantMismatchRegions"][0]
    assert region["pixel_area"] == 2000
    assert region["extent"] == 1.0
    assert region["significant"] is True


def test_sparse_outline_is_not_significant(tmp_path: Path):
    ref = np.full((400, 400, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[0:400, 0:2] = 0
    actual_arr[0:400, 398:400] = 0
    actual_arr[0:2, 0:400] = 0
    actual_arr[398:400, 0:400] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    regions = mismatch_regions(reference, actual)

    assert regions
    largest = regions[0]
    assert largest.pixel_area >= 1500
    assert largest.extent < 0.30
    assert largest.significant is False


def test_one_pixel_baseline_jitter_is_not_significant(tmp_path: Path):
    ref = np.full((400, 800, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[200:202, 0:800] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    regions = mismatch_regions(reference, actual)

    largest = regions[0]
    assert largest.pixel_area == 1600
    assert largest.extent == 1.0
    assert min(largest.width, largest.height) < 4
    assert largest.significant is False


def test_masking_the_entire_image_is_an_error_not_a_clean_result(tmp_path: Path):
    ref = np.full((40, 40, 3), 255, dtype=np.uint8)
    actual_arr = ref.copy()
    actual_arr[5:35, 5:35] = 0
    reference = tmp_path / "reference.png"
    actual = tmp_path / "actual.png"
    _save(reference, ref)
    _save(actual, actual_arr)

    with pytest.raises(ValueError, match="masks exclude the entire image"):
        mismatch_regions(
            reference,
            actual,
            masks=[RectMask(x=0, y=0, width=40, height=40)],
        )
