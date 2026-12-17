"""Guards for the contract of a distributable APK.

The APK is the only artefact the user receives. The check that guards it
lives in `tools/verify_recovery_apk.py`, and the guards below pin both
directions: the current source sets satisfy the contract, and the detector
really fires when a harness asset rides along.
"""

from pathlib import Path
from zipfile import ZipFile

import pytest

from tools.verify_recovery_apk import (
    source_set_media,
    verify_media_contract,
)


ROOT = Path(__file__).resolve().parents[3]


def _apk(entries: dict[str, bytes]) -> Path:
    """Build a small archive that stands in for a built APK."""
    path = ROOT / "build" / "visual-qa" / "apk-contract-test.apk"
    path.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(path, "w") as archive:
        for name, data in entries.items():
            archive.writestr(name, data)
    return path


def test_the_source_sets_ship_the_product_media_and_keep_the_harness_out() -> None:
    """The product media lives in `main`, the reference media in `harness`."""
    media = source_set_media(ROOT)
    assert len(media["main"]) == 26, media["main"].keys()
    assert len(media["harness"]) == 17, media["harness"].keys()
    assert not set(media["main"]) & set(media["harness"])


def test_a_product_apk_passes_the_contract(tmp_path: Path) -> None:
    """An archive that carries the product media is accepted."""
    media = source_set_media(ROOT)
    product = media["main"]
    directory = ROOT / "app/src/main/res/drawable-nodpi"
    apk = _apk({f"res/drawable-nodpi/{name}": (directory / name).read_bytes()
                for name in product})
    try:
        packaged, harness = verify_media_contract(apk, ROOT)
        assert harness == 0
        assert packaged == len(product)
    finally:
        apk.unlink(missing_ok=True)


def test_a_harness_asset_in_the_apk_is_rejected(tmp_path: Path) -> None:
    """The reference media must not ride along in a distributable APK."""
    media = source_set_media(ROOT)
    harness_file = ROOT / "app/src/harness/res/drawable-nodpi" / next(iter(media["harness"]))
    apk = _apk({"res/drawable-nodpi/reference.png": harness_file.read_bytes()})
    try:
        with pytest.raises(ValueError, match="harness media"):
            verify_media_contract(apk, ROOT)
    finally:
        apk.unlink(missing_ok=True)


def test_a_harness_asset_with_a_renamed_entry_is_rejected(tmp_path: Path) -> None:
    """An optimized APK renames its resources; the bytes still decide."""
    media = source_set_media(ROOT)
    harness_file = ROOT / "app/src/harness/res/drawable-nodpi" / next(iter(media["harness"]))
    apk = _apk({"res/Ab.png": harness_file.read_bytes()})
    try:
        with pytest.raises(ValueError, match="harness media"):
            verify_media_contract(apk, ROOT)
    finally:
        apk.unlink(missing_ok=True)


def test_an_apk_without_the_product_media_is_rejected(tmp_path: Path) -> None:
    """An APK that lost the product media is not a distributable one."""
    apk = _apk({"res/drawable-nodpi/other.png": b"not the product media"})
    try:
        with pytest.raises(ValueError, match="none of the product media"):
            verify_media_contract(apk, ROOT)
    finally:
        apk.unlink(missing_ok=True)
