from __future__ import annotations

from dataclasses import dataclass
from hashlib import sha256
import json
from pathlib import Path
from typing import Any

from PIL import Image


@dataclass(frozen=True)
class ReferenceCropSpec:
    screen_id: str
    source_sha256: str
    source_width_px: int
    source_height_px: int
    crop_x_px: int
    crop_y_px: int
    crop_width_px: int
    crop_height_px: int

    @classmethod
    def from_json(cls, path: str | Path) -> "ReferenceCropSpec":
        payload = json.loads(Path(path).read_text(encoding="utf-8"))
        crop = payload["crop"]
        source = payload["source"]
        return cls(
            screen_id=payload["screenId"],
            source_sha256=source["sha256"],
            source_width_px=source["widthPx"],
            source_height_px=source["heightPx"],
            crop_x_px=crop["xPx"],
            crop_y_px=crop["yPx"],
            crop_width_px=crop["widthPx"],
            crop_height_px=crop["heightPx"],
        )


def sha256_file(path: str | Path) -> str:
    digest = sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def prepare_reference(
    source_path: str | Path,
    output_path: str | Path,
    spec: ReferenceCropSpec,
) -> dict[str, Any]:
    source_path = Path(source_path)
    output_path = Path(output_path)

    actual_sha = sha256_file(source_path)
    if actual_sha != spec.source_sha256:
        raise ValueError(
            f"canonical source hash mismatch for {spec.screen_id}: "
            f"{actual_sha} != {spec.source_sha256}"
        )

    with Image.open(source_path) as image:
        image = image.convert("RGB")
        if image.size != (spec.source_width_px, spec.source_height_px):
            raise ValueError(
                f"canonical source dimensions mismatch for {spec.screen_id}: "
                f"{image.size} != {(spec.source_width_px, spec.source_height_px)}"
            )

        right = spec.crop_x_px + spec.crop_width_px
        bottom = spec.crop_y_px + spec.crop_height_px
        if (
            spec.crop_x_px < 0
            or spec.crop_y_px < 0
            or right > image.width
            or bottom > image.height
        ):
            raise ValueError("reference crop is outside canonical source bounds")

        cropped = image.crop((spec.crop_x_px, spec.crop_y_px, right, bottom))
        output_path.parent.mkdir(parents=True, exist_ok=True)
        cropped.save(output_path, format="PNG", optimize=True)

    with Image.open(output_path) as written:
        derived_width, derived_height = written.size
    if (derived_width, derived_height) != (spec.crop_width_px, spec.crop_height_px):
        raise ValueError(
            f"derived reference dimensions mismatch for {spec.screen_id}: "
            f"{(derived_width, derived_height)} != "
            f"{(spec.crop_width_px, spec.crop_height_px)}"
        )

    metadata = {
        "schemaVersion": 1,
        "screenId": spec.screen_id,
        "sourceSha256": actual_sha,
        "derivedReferenceSha256": sha256_file(output_path),
        "derivedWidthPx": derived_width,
        "derivedHeightPx": derived_height,
        "crop": {
            "xPx": spec.crop_x_px,
            "yPx": spec.crop_y_px,
            "widthPx": spec.crop_width_px,
            "heightPx": spec.crop_height_px,
        },
    }
    return metadata
