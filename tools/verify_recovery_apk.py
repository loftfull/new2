"""Verify that a distributable Recovery APK has OCR assets and no delivery archives."""

import argparse
from pathlib import Path
from zipfile import BadZipFile, ZipFile


def verify(apk: Path) -> None:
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


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    try:
        verify(args.apk)
    except (BadZipFile, OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")
    print(f"{args.apk.name}: OCR present, delivery archives excluded, ZIP integrity verified")


if __name__ == "__main__":
    main()
