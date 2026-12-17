"""Verify that a distributable Recovery APK has OCR assets and no delivery archives.

The APK is the only artefact the user receives, so the contract of the
repository has to hold inside it: the OCR models are there, the private
delivery archives are not, and the media of the historical fidelity harness
did not ride along.

The harness media is the interesting part. It lives in the `harness` source
set, so it reaches the harness variant and the harness tests only. The
check below does not trust the path of an entry: an optimized APK renames
its resource files, therefore the bytes decide. A packaged copy of a
harness asset fails the check even when the name inside the archive is
something else.
"""

import argparse
import hashlib
import sys
from pathlib import Path
from zipfile import BadZipFile, ZipFile


REPO_ROOT = Path(__file__).resolve().parents[1]
if str(REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(REPO_ROOT))

from tools.visual_qa.media_resources import SHIPPED_SOURCE_SET, drawable_dirs  # noqa: E402


HARNESS_SOURCE_SETS = ("harness",)


def _digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def source_set_media(root: Path) -> dict[str, dict[str, str]]:
    """The media of every Android source set, by file name and by digest."""
    media: dict[str, dict[str, str]] = {}
    for directory in drawable_dirs(root):
        source_set = directory.parent.parent.name
        files = media.setdefault(source_set, {})
        for path in sorted(directory.iterdir()):
            if path.is_file():
                files[path.name] = _digest(path.read_bytes())
    return media


def verify_media_contract(apk: Path, root: Path) -> tuple[int, int]:
    """Check that the APK carries the product media and not the harness media.

    Returns the number of packaged product media files and the number of
    packaged harness media files. The second number has to be zero.
    """
    media = source_set_media(root)
    harness: dict[str, str] = {}
    for source_set in HARNESS_SOURCE_SETS:
        harness.update(media.get(source_set, {}))
    shipped = media.get(SHIPPED_SOURCE_SET, {})

    harness_digests = set(harness.values())
    harness_names = set(harness)
    shipped_digests = set(shipped.values())

    packaged_shipped = 0
    with ZipFile(apk) as archive:
        for entry in archive.namelist():
            if not entry.startswith("res/"):
                continue
            data = archive.read(entry)
            digest = _digest(data)
            if digest in harness_digests or Path(entry).name in harness_names:
                raise ValueError(
                    f"APK contains the harness media {entry} - the reference "
                    "slices must not ride along in a distributable APK"
                )
            if digest in shipped_digests:
                packaged_shipped += 1

    if packaged_shipped == 0:
        raise ValueError("APK contains none of the product media")
    return packaged_shipped, 0


def verify(apk: Path, root: Path | None = None) -> tuple[int, int]:
    required_ocr = {
        "assets/ocr/rapid/detector.onnx",
        "assets/ocr/rapid/cyrillic.onnx",
        "assets/ocr/rapid/english.onnx",
        "assets/ocr/tessdata/rus.traineddata",
        "assets/ocr/tessdata/eng.traineddata",
    }
    with ZipFile(apk) as archive:
        entries = set(archive.namelist())
        private = {
            entry for entry in entries
            if entry.startswith("assets/delivery/") or Path(entry).name.startswith("requested-library")
        }
        if private:
            raise ValueError("APK contains historical library assets")
        missing = required_ocr - entries
        if missing:
            raise ValueError(f"Missing OCR assets: {', '.join(sorted(missing))}")
        invalid = archive.testzip()
        if invalid is not None:
            raise ValueError(f"Invalid APK entry: {invalid}")
    if root is None:
        return 0, 0
    return verify_media_contract(apk, root)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=REPO_ROOT,
        help="the checkout the APK was built from",
    )
    args = parser.parse_args()
    try:
        packaged, harness = verify(args.apk, args.repo_root)
    except (BadZipFile, OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")
    print(
        f"{args.apk.name}: OCR present, delivery archives excluded, ZIP integrity verified, "
        f"{packaged} product media packaged, {harness} harness media packaged"
    )


if __name__ == "__main__":
    main()
