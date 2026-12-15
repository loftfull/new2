from __future__ import annotations

import json
from pathlib import Path
import subprocess
import sys

import numpy as np
import pytest
from PIL import Image

from tools.visual_qa.gate import GateThresholds, evaluate_gate
from tools.visual_qa.phase1_gate import evaluate_phase1_gate


def _pair(tmp_path: Path) -> tuple[Path, Path]:
    reference = np.full((1480, 768, 3), 255, dtype=np.uint8)
    actual = reference.copy()
    actual[300:700, 100:500] = 0
    ref_path = tmp_path / "ref.png"
    act_path = tmp_path / "act.png"
    Image.fromarray(reference).save(ref_path)
    Image.fromarray(actual).save(act_path)
    return ref_path, act_path


def _identical_pair(tmp_path: Path) -> tuple[Path, Path]:
    frame = np.full((1480, 768, 3), 255, dtype=np.uint8)
    ref_path = tmp_path / "ref-clean.png"
    act_path = tmp_path / "act-clean.png"
    Image.fromarray(frame).save(ref_path)
    Image.fromarray(frame).save(act_path)
    return ref_path, act_path


def _write_matching_geometry(
    tree: Path, expectations: Path, reference_name: str = "ref.png"
) -> None:
    tree.write_text(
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
    expectations.write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": "topics",
                "uiTreeExpectations": [
                    {
                        "id": "anchor",
                        "selector": {"testTag": "anchor"},
                        "expectedBounds": [28, 93, 744, 475],
                        "tolerancePx": 4,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "exact-canonical-media-frame",
                            "canonicalReference": reference_name,
                            "measurementPath": "design/reference/measurement/material-detail-media-slices.json#slices.workspace-hero",
                            "method": "byte-locked canonical media frame",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def test_protocol_defaults_are_acceptance_grade(tmp_path: Path, register_canonical_reference) -> None:
    reference, actual = _pair(tmp_path)
    passed, payload = evaluate_gate(reference, actual, tmp_path / "out")
    assert passed is False
    assert payload["acceptanceGrade"] is True
    assert payload["relaxedThresholds"] == {}
    assert payload["maskCount"] == 0


@pytest.mark.parametrize(
    "thresholds",
    [
        GateThresholds(min_ssim=0.98),
        GateThresholds(max_changed_pixel_ratio=0.02),
        GateThresholds(pixel_delta_threshold=40),
        GateThresholds(max_significant_region_area=5000),
        GateThresholds(min_significant_region_extent=0.50),
        GateThresholds(min_significant_region_thickness=12),
    ],
)
def test_each_looser_threshold_forfeits_acceptance_grade(tmp_path: Path, thresholds: GateThresholds) -> None:
    reference, actual = _pair(tmp_path)
    _, payload = evaluate_gate(reference, actual, tmp_path / "out", thresholds=thresholds)
    assert payload["acceptanceGrade"] is False
    assert payload["relaxedThresholds"]


def test_stricter_thresholds_remain_acceptance_grade(tmp_path: Path, register_canonical_reference) -> None:
    reference, actual = _pair(tmp_path)
    stricter = GateThresholds(
        min_ssim=0.999,
        max_changed_pixel_ratio=0.001,
        min_significant_region_extent=0.10,
    )
    _, payload = evaluate_gate(reference, actual, tmp_path / "out", thresholds=stricter)
    assert payload["acceptanceGrade"] is True


def test_any_mask_forfeits_acceptance_grade(tmp_path: Path, register_canonical_reference) -> None:
    from tools.visual_qa.compare import RectMask

    reference, actual = _pair(tmp_path)
    _, payload = evaluate_gate(
        reference,
        actual,
        tmp_path / "out",
        masks=[RectMask(x=100, y=300, width=400, height=400)],
    )
    assert payload["acceptanceGrade"] is False
    assert payload["maskCount"] == 1


def test_combined_gate_cannot_certify_relaxed_raster(tmp_path: Path, register_canonical_reference) -> None:
    reference, actual = _pair(tmp_path)
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expect.json"
    register_canonical_reference("ref.png", reference)
    _write_matching_geometry(tree, expectations)
    relaxed = GateThresholds(
        min_ssim=0.0,
        max_changed_pixel_ratio=1.0,
        max_significant_region_area=10**9,
    )

    passed, payload = evaluate_phase1_gate(
        reference,
        actual,
        tree,
        expectations,
        tmp_path / "out",
        thresholds=relaxed,
    )

    assert payload["raster"]["passed"] is True
    assert payload["geometry"]["passed"] is True
    assert payload["acceptanceGrade"] is False
    assert passed is False


def test_missing_acceptance_grade_is_hard_failure(tmp_path: Path, monkeypatch: pytest.MonkeyPatch, register_canonical_reference) -> None:
    from tools.visual_qa import phase1_gate as phase1

    reference, actual = _pair(tmp_path)
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expect.json"
    register_canonical_reference("ref.png", reference)
    _write_matching_geometry(tree, expectations)
    stale = {"schemaVersion": 3, "passed": True, "metrics": {}}
    monkeypatch.setattr(phase1, "evaluate_gate", lambda *args, **kwargs: (True, stale))

    with pytest.raises(ValueError, match="acceptanceGrade"):
        phase1.evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_missing_provenance_blocked_is_hard_failure(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, register_canonical_reference
) -> None:
    from tools.visual_qa import phase1_gate as phase1

    reference, actual = _pair(tmp_path)
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expect.json"
    register_canonical_reference("ref.png", reference)
    _write_matching_geometry(tree, expectations)
    stale_geometry = {"schemaVersion": 2, "passed": True}
    monkeypatch.setattr(phase1, "evaluate_files", lambda *args, **kwargs: (True, stale_geometry))

    with pytest.raises(ValueError, match="provenanceBlocked"):
        phase1.evaluate_phase1_gate(reference, actual, tree, expectations, tmp_path / "out")


def test_combined_gate_refuses_a_blocked_geometry_payload_that_reports_green(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, register_canonical_reference
) -> None:
    from tools.visual_qa import phase1_gate as phase1

    reference, actual = _identical_pair(tmp_path)
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expect.json"
    register_canonical_reference(reference.name, reference)
    _write_matching_geometry(tree, expectations, reference.name)
    inconsistent = {"schemaVersion": 3, "passed": True, "provenanceBlocked": True}
    monkeypatch.setattr(phase1, "evaluate_files", lambda *args, **kwargs: (True, inconsistent))

    passed, payload = phase1.evaluate_phase1_gate(
        reference, actual, tree, expectations, tmp_path / "out"
    )

    assert payload["raster"]["passed"] is True
    assert payload["raster"]["acceptanceGrade"] is True
    assert payload["provenanceBlocked"] is True
    assert payload["status"] == "provenance_blocked"
    assert passed is False


@pytest.mark.parametrize(
    "thresholds",
    [
        GateThresholds(min_ssim=float("nan")),
        GateThresholds(max_changed_pixel_ratio=float("inf")),
        GateThresholds(min_significant_region_extent=float("nan")),
        GateThresholds(min_significant_region_extent=float("inf")),
    ],
)
def test_non_finite_thresholds_fail_closed_before_acceptance_classification(
    tmp_path: Path, thresholds: GateThresholds
) -> None:
    reference, actual = _pair(tmp_path)
    with pytest.raises(ValueError, match="finite"):
        evaluate_gate(reference, actual, tmp_path / "out", thresholds=thresholds)


def test_relaxed_standalone_cli_never_exits_zero_as_release_acceptance(tmp_path: Path, register_canonical_reference) -> None:
    reference, actual = _pair(tmp_path)
    output_dir = tmp_path / "cli-out"
    result = subprocess.run(
        [
            sys.executable,
            "-m",
            "tools.visual_qa.gate",
            "--reference",
            str(reference),
            "--actual",
            str(actual),
            "--output-dir",
            str(output_dir),
            "--min-ssim",
            "0",
            "--max-changed-ratio",
            "1",
            "--max-significant-region-area",
            "1000000000",
        ],
        cwd=Path(__file__).resolve().parents[3],
        text=True,
        capture_output=True,
    )

    assert result.returncode == 3
    payload = json.loads(result.stdout)
    assert payload["passed"] is True
    assert payload["acceptanceGrade"] is False
    assert payload["status"] == "diagnostic_pass_non_acceptance"
