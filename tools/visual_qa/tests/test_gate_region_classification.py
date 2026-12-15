from __future__ import annotations

from pathlib import Path

import numpy as np
from PIL import Image

from tools.visual_qa.gate import GateThresholds, evaluate_gate


def test_report_cap_cannot_hide_a_significant_region_from_acceptance(tmp_path: Path) -> None:
    """Acceptance must inspect every connected region, not only the top report rows.

    The first 20 components deliberately have larger pixel area but low extent, so
    they are diagnostic-only. The 21st component is smaller but still significant
    under a stricter-than-default area threshold. A report-only max_regions=20 cap
    must never remove that 21st component before pass/fail classification.
    """
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()

    # Twenty disjoint 20x20 L-shapes: area 39, extent 0.0975 (< 0.30), therefore
    # non-significant even though each is larger than the significant component.
    for index in range(20):
        row = 40 + (index // 5) * 60
        col = 40 + (index % 5) * 120
        actual[row : row + 20, col] = 0
        actual[row + 19, col : col + 20] = 0

    # The 21st component is a dense 5x5 block: area 25, extent 1.0, thickness 5.
    # Lowering max_significant_region_area from 1500 to 25 is stricter, so the
    # run remains acceptance-grade and this region must force raster failure.
    actual[400:405, 650:655] = 0

    reference_path = tmp_path / "reference.png"
    actual_path = tmp_path / "actual.png"
    Image.fromarray(reference).save(reference_path)
    Image.fromarray(actual).save(actual_path)

    passed, payload = evaluate_gate(
        reference_path,
        actual_path,
        tmp_path / "out",
        thresholds=GateThresholds(max_significant_region_area=25),
    )

    assert payload["acceptanceGrade"] is True
    assert passed is False
    assert payload["significantMismatchRegionCount"] >= 1
    assert any(region["pixel_area"] == 25 for region in payload["significantMismatchRegions"])


def test_stricter_significant_area_below_diagnostic_floor_still_rejects(tmp_path: Path) -> None:
    """A report-size floor must never suppress a stricter acceptance criterion.

    The connected component has 15 changed pixels in a 4x4 bounding box. Lowering
    max_significant_region_area to 15 is stricter than the protocol default and
    therefore remains acceptance-grade. Even though 15 is below the historical
    16px diagnostic floor, the component satisfies every significance predicate
    and must reject the raster result.
    """
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()

    actual[400:404, 650:654] = 0
    actual[400, 650] = 255

    reference_path = tmp_path / "reference-small.png"
    actual_path = tmp_path / "actual-small.png"
    Image.fromarray(reference).save(reference_path)
    Image.fromarray(actual).save(actual_path)

    passed, payload = evaluate_gate(
        reference_path,
        actual_path,
        tmp_path / "out-small",
        thresholds=GateThresholds(max_significant_region_area=15),
    )

    assert payload["acceptanceGrade"] is True
    assert passed is False
    assert payload["significantMismatchRegionCount"] >= 1
    assert any(
        region["pixel_area"] == 15 and region["significant"]
        for region in payload["significantMismatchRegions"]
    )


def test_lower_pixel_delta_threshold_cannot_gain_acceptance_by_merging_regions(tmp_path: Path) -> None:
    """Pixel-delta changes are not monotonic for connected-region significance.

    At the protocol threshold, a dense 40x40 component is significant. A lower
    pixel-delta threshold also admits a weak diagonal bridge; 8-connectivity then
    merges the dense block into a 400x400 sparse component whose extent falls
    below the significance minimum. Global SSIM/changed-ratio still pass, so a
    supposedly "stricter" lower pixel threshold could otherwise turn FAIL into
    acceptance-grade PASS. Non-default topology thresholds must be diagnostic.
    """
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()

    actual[300:340, 100:140] = 0
    for offset in range(360):
        actual[340 + offset, 140 + offset] = 253

    reference_path = tmp_path / "reference-topology.png"
    actual_path = tmp_path / "actual-topology.png"
    Image.fromarray(reference).save(reference_path)
    Image.fromarray(actual).save(actual_path)

    default_passed, default_payload = evaluate_gate(
        reference_path,
        actual_path,
        tmp_path / "out-topology-default",
    )
    lower_passed, lower_payload = evaluate_gate(
        reference_path,
        actual_path,
        tmp_path / "out-topology-lower",
        thresholds=GateThresholds(pixel_delta_threshold=1),
    )

    assert default_payload["acceptanceGrade"] is True
    assert default_passed is False
    assert default_payload["significantMismatchRegionCount"] >= 1

    # The lower threshold may be useful diagnostically, but because component
    # topology changes it cannot be promoted as stricter acceptance evidence.
    assert lower_payload["metrics"]["ssim"] >= 0.985
    assert lower_payload["metrics"]["changed_pixel_ratio"] <= 0.015
    assert lower_passed is True
    assert lower_payload["relaxedThresholds"] == {}
    assert "pixel_delta_threshold" in lower_payload["nonAcceptanceThresholds"]
    assert lower_payload["acceptanceGrade"] is False
    assert lower_payload["status"] == "diagnostic_pass_non_acceptance"
