from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import json
import math
from pathlib import Path
from typing import Iterable

import numpy as np
from PIL import Image
from skimage.measure import label, regionprops

from tools.visual_qa.compare import RectMask, compare_images


@dataclass(frozen=True)
class GateThresholds:
    min_ssim: float = 0.985
    max_changed_pixel_ratio: float = 0.015
    pixel_delta_threshold: int = 8
    # VISUAL_FIDELITY_PROTOCOL.md requires "zero unexplained large connected
    # diff regions" and "major component bounds within +/-2dp". SSIM and the
    # changed-pixel ratio are both global averages and cannot express that: a
    # component displaced far beyond 2dp stays under both limits as long as it
    # is small relative to the whole screen. These three thresholds add the
    # missing local criterion.
    #
    # A region counts as significant only when it is simultaneously
    #   - large      (pixel_area >= max_significant_region_area),
    #   - solid      (extent >= min_significant_region_extent), and
    #   - thick      (min(width, height) >= min_significant_region_thickness).
    # Solidity separates a displaced component (a filled block) from
    # antialiasing along an edge (a thin sparse outline with a large bounding
    # box). Thickness excludes 1px baseline jitter, which the protocol already
    # tolerates at +/-2px.
    #
    # CALIBRATION SEED. Derived from synthetic 768x1480 perturbations, not from
    # a real Roborazzi render, because no ACTUAL exists yet. Re-calibrate
    # against the first real reference/actual pair, the same way the protocol
    # treats the inner-screen crop as a calibration seed.
    max_significant_region_area: int = 1500
    min_significant_region_extent: float = 0.30
    min_significant_region_thickness: int = 4


@dataclass(frozen=True)
class MismatchRegion:
    x: int
    y: int
    width: int
    height: int
    pixel_area: int
    max_abs_channel_delta: int
    extent: float
    significant: bool


def _load_rgb(path: str | Path) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.uint8)


def _included_pixels(height: int, width: int, masks: Iterable[RectMask]) -> np.ndarray:
    included = np.ones((height, width), dtype=bool)
    for mask in masks:
        x0 = max(0, mask.x)
        y0 = max(0, mask.y)
        x1 = min(width, mask.x + mask.width)
        y1 = min(height, mask.y + mask.height)
        if x1 > x0 and y1 > y0:
            included[y0:y1, x0:x1] = False
    if not included.any():
        raise ValueError("masks exclude the entire image")
    return included


def mismatch_regions(
    reference: str | Path,
    actual: str | Path,
    *,
    masks: Iterable[RectMask] = (),
    pixel_delta_threshold: int = 8,
    min_pixel_area: int = 16,
    max_regions: int | None = 20,
    thresholds: GateThresholds = GateThresholds(),
) -> list[MismatchRegion]:
    ref = _load_rgb(reference)
    act = _load_rgb(actual)
    if ref.shape != act.shape:
        raise ValueError("reference and actual images must have the same dimensions")

    delta = np.abs(ref.astype(np.int16) - act.astype(np.int16)).max(axis=2)
    included = _included_pixels(ref.shape[0], ref.shape[1], masks)
    changed = (delta > pixel_delta_threshold) & included
    labeled = label(changed, connectivity=2)

    regions: list[MismatchRegion] = []
    for region in regionprops(labeled):
        min_row, min_col, max_row, max_col = region.bbox
        component = labeled[min_row:max_row, min_col:max_col] == region.label
        component_delta = delta[min_row:max_row, min_col:max_col][component]
        width = int(max_col - min_col)
        height = int(max_row - min_row)
        area = int(region.area)
        extent = area / float(width * height) if width and height else 0.0
        significant = (
            area >= thresholds.max_significant_region_area
            and extent >= thresholds.min_significant_region_extent
            and min(width, height) >= thresholds.min_significant_region_thickness
        )

        # min_pixel_area is a diagnostic-noise floor only. A caller may tighten
        # max_significant_region_area below it; such a stricter acceptance-grade
        # configuration must still retain and reject every significant region.
        if area < min_pixel_area and not significant:
            continue

        regions.append(
            MismatchRegion(
                x=int(min_col),
                y=int(min_row),
                width=width,
                height=height,
                pixel_area=area,
                max_abs_channel_delta=int(component_delta.max()),
                extent=round(extent, 4),
                significant=significant,
            )
        )

    regions.sort(key=lambda item: item.pixel_area, reverse=True)
    return regions if max_regions is None else regions[:max_regions]


def write_visual_artifacts(
    reference: str | Path,
    actual: str | Path,
    output_dir: str | Path,
) -> dict[str, str]:
    ref = _load_rgb(reference)
    act = _load_rgb(actual)
    if ref.shape != act.shape:
        raise ValueError("reference and actual images must have the same dimensions")

    output_dir = Path(output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    overlay = ((ref.astype(np.uint16) + act.astype(np.uint16)) // 2).astype(np.uint8)
    delta = np.abs(ref.astype(np.int16) - act.astype(np.int16)).max(axis=2).astype(np.uint8)
    heatmap = np.zeros_like(ref)
    heatmap[..., 0] = delta

    overlay_path = output_dir / "overlay.png"
    diff_path = output_dir / "diff-heatmap.png"
    Image.fromarray(overlay, "RGB").save(overlay_path, optimize=True)
    Image.fromarray(heatmap, "RGB").save(diff_path, optimize=True)

    return {"overlay": str(overlay_path), "diffHeatmap": str(diff_path)}


# Direction in which each threshold becomes MORE permissive. The protocol
# defaults are the acceptance-grade configuration; a run that loosened any of
# them, or masked part of the frame, may still be useful for calibration and
# diagnosis but must never be consumable as release acceptance evidence.
_LOOSER_WHEN = {
    "min_ssim": "lower",
    "max_changed_pixel_ratio": "higher",
    "pixel_delta_threshold": "higher",
    "max_significant_region_area": "higher",
    # A region is significant when extent >= this minimum. Raising the minimum
    # makes fewer regions significant and is therefore more permissive.
    "min_significant_region_extent": "higher",
    "min_significant_region_thickness": "higher",
}

# Unlike the scalar acceptance predicates, pixel_delta_threshold also changes
# connected-component topology. Lowering it can admit weak bridge pixels that
# merge a dense significant component into a much larger sparse bounding box,
# reducing extent below the significance threshold. Therefore neither direction
# is provably monotonic for the connected-region gate: acceptance-grade evidence
# must use the protocol-default topology threshold exactly.
_EXACT_FOR_ACCEPTANCE = {"pixel_delta_threshold"}


def _validate_finite_thresholds(thresholds: GateThresholds) -> None:
    """Fail closed before any NaN/Inf can affect comparison or acceptance grading."""
    for field in _LOOSER_WHEN:
        value = getattr(thresholds, field)
        if not math.isfinite(float(value)):
            raise ValueError(f"visual gate threshold {field} must be finite")


def relaxed_thresholds(thresholds: GateThresholds) -> dict[str, dict[str, float]]:
    """Name every threshold that is more permissive than the protocol default."""
    _validate_finite_thresholds(thresholds)
    default = GateThresholds()
    relaxed: dict[str, dict[str, float]] = {}
    for field, direction in _LOOSER_WHEN.items():
        used = getattr(thresholds, field)
        baseline = getattr(default, field)
        if (used > baseline) if direction == "higher" else (used < baseline):
            relaxed[field] = {"used": used, "protocolDefault": baseline}
    return relaxed


def non_acceptance_thresholds(thresholds: GateThresholds) -> dict[str, dict[str, float | str]]:
    """Name non-default thresholds that cannot safely certify acceptance in either direction."""
    _validate_finite_thresholds(thresholds)
    default = GateThresholds()
    blocked: dict[str, dict[str, float | str]] = {}
    for field in _EXACT_FOR_ACCEPTANCE:
        used = getattr(thresholds, field)
        baseline = getattr(default, field)
        if used != baseline:
            blocked[field] = {
                "used": used,
                "protocolDefault": baseline,
                "reason": "connected-component topology is not monotonic under this threshold",
            }
    return blocked


def _reject_self_comparison(reference: Path, actual: Path) -> None:
    """A reference compared with itself proves nothing about the app.

    The gate receives two unrelated paths, so a CI templating mistake that points
    the actual at the reference yields ssim 1.0, no significant regions, and an
    acceptance-grade PASS indistinguishable from a perfect render - a false green
    with no diagnostic hint in the payload.

    Only the same-file case is refused. Identical *content* in two distinct files
    is deliberate elsewhere in this suite (see
    test_gate_writes_evidence_and_passes_identical_images and the phase1 tests
    that hold the raster clean to isolate geometry), so byte identity must stay
    scoreable.
    """
    if reference.resolve() == actual.resolve():
        raise ValueError(
            "visual gate reference and actual are the same file; a reference "
            "compared with itself cannot certify a screen"
        )


def evaluate_gate(
    reference: str | Path,
    actual: str | Path,
    output_dir: str | Path,
    *,
    thresholds: GateThresholds = GateThresholds(),
    masks: Iterable[RectMask] = (),
) -> tuple[bool, dict]:
    _validate_finite_thresholds(thresholds)
    _reject_self_comparison(Path(reference), Path(actual))
    masks = tuple(masks)
    result = compare_images(
        reference,
        actual,
        masks=masks,
        pixel_delta_threshold=thresholds.pixel_delta_threshold,
    )
    artifacts = write_visual_artifacts(reference, actual, output_dir)

    # Classification must inspect every connected component. The report is
    # capped separately so a diagnostic-output limit can never become an
    # acceptance limit and hide a later significant region.
    all_regions = mismatch_regions(
        reference,
        actual,
        masks=masks,
        pixel_delta_threshold=thresholds.pixel_delta_threshold,
        max_regions=None,
        thresholds=thresholds,
    )
    significant_regions = [region for region in all_regions if region.significant]
    report_limit = 20
    reported_regions = all_regions[:report_limit]
    reported_significant_regions = significant_regions[:report_limit]

    passed = (
        result.ssim >= thresholds.min_ssim
        and result.changed_pixel_ratio <= thresholds.max_changed_pixel_ratio
        and not significant_regions
    )
    relaxed = relaxed_thresholds(thresholds)
    non_acceptance = non_acceptance_thresholds(thresholds)
    acceptance_grade = not relaxed and not non_acceptance and not masks
    status = (
        "passed"
        if passed and acceptance_grade
        else "diagnostic_pass_non_acceptance"
        if passed
        else "failed"
    )
    payload = {
        "schemaVersion": 5,
        "status": status,
        "passed": passed,
        "acceptanceGrade": acceptance_grade,
        "relaxedThresholds": relaxed,
        "nonAcceptanceThresholds": non_acceptance,
        "maskCount": len(masks),
        "thresholds": asdict(thresholds),
        "metrics": asdict(result),
        "mismatchRegionCount": len(all_regions),
        "significantMismatchRegionCount": len(significant_regions),
        "mismatchRegionsTruncated": len(all_regions) > report_limit,
        "significantMismatchRegionsTruncated": len(significant_regions) > report_limit,
        "mismatchRegions": [asdict(region) for region in reported_regions],
        "significantMismatchRegions": [asdict(region) for region in reported_significant_regions],
        "artifacts": artifacts,
    }
    metrics_path = Path(output_dir) / "metrics.json"
    metrics_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return passed, payload


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Run deterministic Inspira visual parity gate")
    parser.add_argument("--reference", required=True)
    parser.add_argument("--actual", required=True)
    parser.add_argument("--output-dir", required=True)
    parser.add_argument("--min-ssim", type=float, default=0.985)
    parser.add_argument("--max-changed-ratio", type=float, default=0.015)
    parser.add_argument("--pixel-delta-threshold", type=int, default=8)
    parser.add_argument("--max-significant-region-area", type=int, default=1500)
    parser.add_argument("--min-significant-region-extent", type=float, default=0.30)
    parser.add_argument("--min-significant-region-thickness", type=int, default=4)
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    thresholds = GateThresholds(
        min_ssim=args.min_ssim,
        max_changed_pixel_ratio=args.max_changed_ratio,
        pixel_delta_threshold=args.pixel_delta_threshold,
        max_significant_region_area=args.max_significant_region_area,
        min_significant_region_extent=args.min_significant_region_extent,
        min_significant_region_thickness=args.min_significant_region_thickness,
    )
    passed, payload = evaluate_gate(
        args.reference,
        args.actual,
        args.output_dir,
        thresholds=thresholds,
    )
    print(json.dumps(payload, ensure_ascii=False))
    if not passed:
        return 2
    return 0 if payload["acceptanceGrade"] else 3


if __name__ == "__main__":
    raise SystemExit(main())
