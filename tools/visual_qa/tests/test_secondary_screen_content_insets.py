from __future__ import annotations

import json
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt"
MEASUREMENT = ROOT / "design/reference/measurement"

SCREENS = (
    ("tags", "CanonicalTagsScreenContent", "tags-ui-tree.json", "tags-title-band"),
    ("search", "CanonicalSearchScreenContent", "search-ui-tree.json", "search-title-band"),
    ("material-detail", "CanonicalMaterialDetailScreenContent", "material-detail-ui-tree.json", "detail-top-bar"),
)


def _load(name: str) -> dict:
    return json.loads((MEASUREMENT / name).read_text(encoding="utf-8"))


def _function_body(source: str, function_name: str) -> str:
    marker = f"fun {function_name}()"
    start = source.index(marker)
    next_public = source.find("\n@Composable\nfun ", start + len(marker))
    return source[start:] if next_public == -1 else source[start:next_public]


def _expected_insets_dp(contract_name: str, anchor_id: str) -> tuple[float, float]:
    root_width_px = _load("capture-profile.json")["robolectric"]["expectedContentWidthPx"]
    contract = _load(contract_name)
    item = next(entry for entry in contract["uiTreeExpectations"] if entry["id"] == anchor_id)
    left_px, _, right_px, _ = item["expectedBounds"]
    return left_px / 2.0, (root_width_px - right_px) / 2.0


def _dp_literal(value: float) -> str:
    return f"{int(value)}.dp" if value.is_integer() else f"{value:.1f}f.dp"


def test_secondary_screen_root_insets_match_canonical_bounds() -> None:
    """The measured P0 contracts are asymmetric: x=28..744 on a 768px root.

    At xhdpi this is start=14dp/end=12dp. Symmetric 14dp padding constrains the
    content to 356dp even though the canonical bands are 358dp wide. In Tags it
    can clamp the exact three-card 358dp row and its 116dp fixed-width children.
    """
    source = SOURCE.read_text(encoding="utf-8")
    for screen_id, function_name, contract_name, anchor_id in SCREENS:
        start_dp, end_dp = _expected_insets_dp(contract_name, anchor_id)
        assert (start_dp, end_dp) == (14.0, 12.0), (
            f"{screen_id}: canonical inset derivation changed; review the reference contract"
        )
        body = _function_body(source, function_name)
        expected = (
            f".padding(start = {_dp_literal(start_dp)}, "
            f"end = {_dp_literal(end_dp)})"
        )
        assert expected in body, (
            f"{screen_id}: root content must use canonical asymmetric insets "
            f"start={start_dp}dp/end={end_dp}dp derived from {anchor_id}; "
            "symmetric padding can clamp measured 358dp content"
        )
        assert ".padding(horizontal = 14.dp)" not in body


def test_tags_exact_media_row_fits_the_canonical_inner_width() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    body = _function_body(source, "CanonicalTagsScreenContent")
    start_dp, end_dp = _expected_insets_dp("tags-ui-tree.json", "tags-title-band")
    root_dp = _load("capture-profile.json")["robolectric"]["expectedContentWidthPx"] / 2.0
    canonical_inner_dp = root_dp - start_dp - end_dp

    assert canonical_inner_dp == 358.0
    assert ".width(358.dp)" in body
    assert "Arrangement.spacedBy(5.dp)" in body

    # Three locked 116dp media cells plus two 5dp gaps must consume the exact
    # canonical inner width, not overflow a 356dp symmetrically padded parent.
    assert 3 * 116 + 2 * 5 == int(canonical_inner_dp)
