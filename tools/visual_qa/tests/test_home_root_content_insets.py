from pathlib import Path
import json


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraApp.kt"
TOKENS = ROOT / "app/src/test/java/com/inspira/app/ui/InspiraDesignTokens.kt"
MEASUREMENT = ROOT / "design/reference/measurement"


def _function_body(source: str, function_name: str) -> str:
    marker = f"private fun {function_name}("
    start = source.index(marker)
    next_composable = source.find("\n@Composable", start + len(marker))
    return source[start:] if next_composable == -1 else source[start:next_composable]


def test_home_root_width_is_derived_from_exact_three_column_media_slices() -> None:
    slices = json.loads((MEASUREMENT / "topics-media-slices.json").read_text(encoding="utf-8"))["slices"]
    top_y = min(item["yPx"] for item in slices)
    top = sorted((item for item in slices if item["yPx"] == top_y), key=lambda item: item["xPx"])

    assert len(top) == 3
    assert [item["xPx"] for item in top] == [28, 270, 512]
    assert [item["widthPx"] for item in top] == [232, 232, 232]
    assert [top[index + 1]["xPx"] - (top[index]["xPx"] + top[index]["widthPx"]) for index in range(2)] == [10, 10]

    left_px = top[0]["xPx"]
    right_px = top[-1]["xPx"] + top[-1]["widthPx"]
    root_width_px = 768
    assert (left_px, right_px) == (28, 744)
    assert right_px - left_px == 716
    assert (left_px / 2.0, (root_width_px - right_px) / 2.0) == (14.0, 12.0)

    app = APP.read_text(encoding="utf-8")
    home = _function_body(app, "CanonicalHomeScreen")
    assert "start = InspiraSpacing.ScreenHorizontal" in home
    assert "end = 12.dp" in home


def test_home_width_fix_does_not_mutate_shared_horizontal_token() -> None:
    tokens = TOKENS.read_text(encoding="utf-8")
    assert "val ScreenHorizontal = 14.dp" in tokens
