from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

import numpy as np
from PIL import Image
from skimage.metrics import structural_similarity


@dataclass(frozen=True)
class RectMask:
    x: int
    y: int
    width: int
    height: int


@dataclass(frozen=True)
class ComparisonResult:
    ssim: float
    changed_pixel_ratio: float
    max_abs_channel_delta: int
    width: int
    height: int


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


def compare_images(
    reference: str | Path,
    actual: str | Path,
    *,
    masks: Iterable[RectMask] = (),
    pixel_delta_threshold: int = 8,
) -> ComparisonResult:
    ref = _load_rgb(reference)
    act = _load_rgb(actual)
    if ref.shape != act.shape:
        raise ValueError(
            "reference and actual images must have the same dimensions: "
            f"{ref.shape} != {act.shape}"
        )

    height, width, _ = ref.shape
    included = _included_pixels(height, width, masks)

    delta = np.abs(ref.astype(np.int16) - act.astype(np.int16))
    per_pixel_delta = delta.max(axis=2)
    changed = (per_pixel_delta > pixel_delta_threshold) & included
    changed_ratio = float(changed.sum() / included.sum())
    max_delta = int(per_pixel_delta[included].max())

    # Masked pixels are replaced with reference pixels before SSIM so
    # SSIM windows near masked system-UI regions are not contaminated.
    act_for_ssim = act.copy()
    act_for_ssim[~included] = ref[~included]

    _, ssim_map = structural_similarity(
        ref,
        act_for_ssim,
        data_range=255,
        channel_axis=2,
        full=True,
    )
    if ssim_map.ndim == 3:
        ssim_map = ssim_map.mean(axis=2)
    masked_ssim = float(ssim_map[included].mean())
    if abs(masked_ssim - 1.0) < 1e-12:
        masked_ssim = 1.0

    return ComparisonResult(
        ssim=masked_ssim,
        changed_pixel_ratio=changed_ratio,
        max_abs_channel_delta=max_delta,
        width=width,
        height=height,
    )
