"""Pin which protected P0 screens currently have canonical media assets."""

from pathlib import Path
import hashlib
import json

import pytest
from PIL import Image

from tools.visual_qa.media_resources import find_drawable


ROOT = Path(__file__).resolve().parents[3]
MEASUREMENT = ROOT / "design/reference/measurement"
COVERAGE_DOC = ROOT / "docs/MEDIA_ASSET_COVERAGE.md"

SCREENS_WITH_MEDIA = {
    "topics": "topics-media-slices.json",
    "saved": "saved-media-slices.json",
    "tags": "tags-media-slices.json",
    "search": "search-media-slices.json",
    "material-detail": "material-detail-media-slices.json",
}
# All five protected P0 screens now have canonical media. Kept as an explicit
# empty set so that adding a placeholder-backed screen is a visible change.
SCREENS_WITHOUT_MEDIA: set[str] = set()


def test_media_slice_contracts_exist_for_exactly_the_covered_screens():
    found = {path.name for path in MEASUREMENT.glob("*-media-slices.json")}
    assert found == set(SCREENS_WITH_MEDIA.values()), (
        "media-slice contract set changed; update the coverage registry and docs together: "
        f"found={sorted(found)}"
    )


def test_uncovered_screens_have_no_media_slice_contract():
    for screen in SCREENS_WITHOUT_MEDIA:
        assert not (MEASUREMENT / f"{screen}-media-slices.json").exists(), (
            f"{screen} gained a media-slice contract; update docs/MEDIA_ASSET_COVERAGE.md and this registry"
        )


@pytest.mark.parametrize("screen,contract", sorted(SCREENS_WITH_MEDIA.items()))
def test_every_declared_slice_has_a_present_drawable_of_the_right_size(
    screen: str, contract: str
):
    slices = json.loads((MEASUREMENT / contract).read_text(encoding="utf-8"))["slices"]
    assert slices, f"{contract} declares no slices"

    for item in slices:
        drawable = find_drawable(ROOT, f"{item['resourceName']}.png")
        assert drawable is not None, f"{screen}: missing drawable {item['resourceName']}.png"
        with Image.open(drawable) as image:
            size = image.size
        assert size == (item["widthPx"], item["heightPx"]), (
            f"{screen}: {drawable.name} is {size}, contract declares "
            f"{(item['widthPx'], item['heightPx'])}"
        )


def test_coverage_document_names_every_uncovered_screen():
    text = COVERAGE_DOC.read_text(encoding="utf-8")
    for screen in SCREENS_WITHOUT_MEDIA:
        assert screen in text, f"coverage doc does not mention {screen}"


def test_every_covered_screen_is_named_in_the_coverage_document():
    """With no uncovered screens left, the document must still enumerate them all."""
    text = COVERAGE_DOC.read_text(encoding="utf-8")
    for screen in SCREENS_WITH_MEDIA:
        assert screen in text, f"coverage doc does not mention covered screen {screen}"


def test_locked_integrity_manifest_covers_every_declared_slice():
    """No slice may be declared without a locked byte/SHA-256/blob triple."""
    locked = json.loads(
        (MEASUREMENT / "media-binary-integrity.json").read_text(encoding="utf-8")
    )
    by_name = {a["resourceName"]: a for a in locked["assets"]}
    for contract in SCREENS_WITH_MEDIA.values():
        for item in json.loads((MEASUREMENT / contract).read_text(encoding="utf-8"))["slices"]:
            name = item["resourceName"]
            assert name in by_name, f"{name} has no locked integrity entry"
            drawable = find_drawable(ROOT, f"{name}.png")
            assert drawable is not None, f"{name}.png is missing"
            data = drawable.read_bytes()
            entry = by_name[name]
            assert len(data) == entry["byteLength"], f"{name} byteLength drifted"
            assert hashlib.sha256(data).hexdigest() == entry["sha256"], f"{name} sha256 drifted"
            blob = hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()
            assert blob == entry["gitBlobSha1"], f"{name} git blob sha1 drifted"
            assert item["derivedPngSha256"] == entry["sha256"], (
                f"{name}: contract derivedPngSha256 disagrees with the locked manifest"
            )
