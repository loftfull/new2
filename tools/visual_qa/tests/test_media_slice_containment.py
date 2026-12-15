"""A declared grid container must contain the media slices it holds.

The media-slice contracts are byte-exact crops of the canonical references:
each slice's recorded x/y/width/height reproduces the reference pixels with a
mean absolute difference of 0.000 at the declared coordinates. They are
therefore the strongest geometry evidence in the repository, and any macro
bound that disagrees with them is the thing that is wrong.

Nothing cross-checked the two before, which is how a grid box came to be
declared 4px to the right of the media it contains -- a box cannot start after
its own content.
"""

from pathlib import Path
import json

import pytest


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"

# screen id -> (media-slice contract, macro-bounds contract, container key)
SLICE_CONTAINERS = [
    ("topics", "topics-media-slices.json", "topics-home.json", "savedGrid"),
    ("saved", "saved-media-slices.json", "saved-grid.json", "materialGrid"),
]


def _load(name: str) -> dict:
    return json.loads((MEASUREMENT / name).read_text(encoding="utf-8"))


def _container_box(rect: dict) -> tuple[int, int, int, int]:
    height = rect.get("height")
    bottom = rect.get("bottomY", rect["y"] + height if height is not None else None)
    assert bottom is not None, "container must declare height or bottomY"
    return rect["x"], rect["y"], rect["x"] + rect["width"], bottom


@pytest.mark.parametrize(
    "screen_id,slices_name,macro_name,container_key", SLICE_CONTAINERS
)
def test_declared_container_contains_every_media_slice(
    screen_id: str, slices_name: str, macro_name: str, container_key: str
):
    slices = _load(slices_name)["slices"]
    assert slices, f"{slices_name} declares no slices"
    macro = _load(macro_name)["macroBoundsPx"][container_key]
    cx0, cy0, cx1, cy1 = _container_box(macro)

    violations = []
    for item in slices:
        sx0, sy0 = item["xPx"], item["yPx"]
        sx1, sy1 = sx0 + item["widthPx"], sy0 + item["heightPx"]
        if sx0 < cx0 or sy0 < cy0 or sx1 > cx1 or sy1 > cy1:
            violations.append(
                f"{item['resourceName']} [{sx0},{sy0},{sx1},{sy1}] escapes "
                f"{container_key} [{cx0},{cy0},{cx1},{cy1}]"
            )
    assert not violations, (
        f"{screen_id}: declared {container_key} does not contain its own media slices. "
        "The slices are byte-exact reference crops, so the macro bound is wrong: "
        + "; ".join(violations)
    )


@pytest.mark.parametrize(
    "screen_id,slices_name,macro_name,container_key", SLICE_CONTAINERS
)
def test_container_edges_are_flush_with_the_media_slice_union(
    screen_id: str, slices_name: str, macro_name: str, container_key: str
):
    """Media is full-bleed at the card edge, so the container's left/top/right
    must equal the slice union exactly. Only the bottom may extend further,
    because card text sits below the media."""
    slices = _load(slices_name)["slices"]
    macro = _load(macro_name)["macroBoundsPx"][container_key]
    cx0, cy0, cx1, _ = _container_box(macro)

    ux0 = min(s["xPx"] for s in slices)
    uy0 = min(s["yPx"] for s in slices)
    ux1 = max(s["xPx"] + s["widthPx"] for s in slices)

    # Home's container is recorded 1px above the media band; allow that much
    # slack on the top edge only, and none on the horizontal edges.
    assert cx0 == ux0, f"{screen_id}: {container_key}.x={cx0} but slices start at {ux0}"
    assert cx1 == ux1, f"{screen_id}: {container_key} right={cx1} but slices end at {ux1}"
    assert 0 <= uy0 - cy0 <= 1, (
        f"{screen_id}: {container_key}.y={cy0} vs slice top {uy0} (expected 0..1px above)"
    )
