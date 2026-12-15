from pathlib import Path
import json


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
CONTRACT = ROOT / "app/src/main/java/com/inspira/app/ui/SearchCanonicalMediaContract.kt"
SEARCH_UI = ROOT / "app/src/main/java/com/inspira/app/ui/ProductSearchScreenContent.kt"
SHELL = ROOT / "app/src/main/java/com/inspira/app/ui/SearchPostCanonicalShellSpec.kt"


def _product_material_result(source: str) -> str:
    start = source.index("private fun ProductMaterialResult(")
    end = source.find("\n@Composable", start + 1)
    return source[start:] if end == -1 else source[start:end]


def test_search_lossless_slices_define_the_exact_post_media_geometry() -> None:
    slices = json.loads((MEASUREMENT / "search-media-slices.json").read_text(encoding="utf-8"))
    expected = {
        "good-design": ("search_good_design", 203, 173),
        "morning-coffee": ("search_morning_coffee", 203, 172),
        "workspace": ("search_workspace", 203, 226),
    }
    actual = {
        item["materialId"]: (item["resourceName"], item["widthPx"], item["heightPx"])
        for item in slices["slices"]
    }
    assert actual == expected

    shell = SHELL.read_text(encoding="utf-8")
    assert "val mediaWidth = 101.5f.dp" in shell, "101.5dp @ xhdpi must occupy the exact 203px crop width"


def test_search_media_contract_owns_search_specific_resource_names_and_ratios() -> None:
    assert CONTRACT.exists(), "Search must not borrow Saved/Home media ratios for canonical Search posts"
    source = CONTRACT.read_text(encoding="utf-8")

    for material_id, resource_name, width, height in (
        ("good-design", "search_good_design", 203, 173),
        ("morning-coffee", "search_morning_coffee", 203, 172),
        ("workspace", "search_workspace", 203, 226),
    ):
        assert f'"{material_id}" to CanonicalMediaSlice("{resource_name}", {width}, {height}, true)' in source

    assert "fun resolveSearchCanonicalMediaBinding(" in source
    assert "return null" in source, "non-canonical Search materials must retain the existing fallback path"


def test_product_search_prefers_search_contract_before_saved_home_fallback() -> None:
    source = SEARCH_UI.read_text(encoding="utf-8")
    body = _product_material_result(source)

    search_pos = body.index("resolveSearchCanonicalMediaBinding(")
    saved_pos = body.index("CanonicalMediaSurface.SAVED")
    home_pos = body.index("CanonicalMediaSurface.HOME")
    assert search_pos < saved_pos < home_pos
    assert "?: run {" in body


def test_search_assets_are_byte_locked_in_integrity_contract() -> None:
    integrity = json.loads((MEASUREMENT / "media-binary-integrity.json").read_text(encoding="utf-8"))
    by_name = {item["resourceName"]: item for item in integrity["assets"]}

    for resource_name in ("search_good_design", "search_morning_coffee", "search_workspace"):
        item = by_name[resource_name]
        assert item["byteLength"] > 0
        assert len(item["sha256"]) == 64
        assert len(item["gitBlobSha1"]) == 40
