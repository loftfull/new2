from __future__ import annotations

import argparse
from hashlib import sha256
import json
from pathlib import Path
import zipfile

from PIL import Image

from tools.visual_qa.media_resources import resolve_media_path


ROOT = Path(__file__).resolve().parents[2]
DEFAULT_CONTRACTS = (
    ROOT / "design/reference/measurement/topics-media-slices.json",
    ROOT / "design/reference/measurement/saved-media-slices.json",
    ROOT / "design/reference/measurement/tags-media-slices.json",
    ROOT / "design/reference/measurement/search-media-slices.json",
    ROOT / "design/reference/measurement/material-detail-media-slices.json",
)


def sha256_bytes(data: bytes) -> str:
    return sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_contract(path: Path) -> dict:
    payload = json.loads(path.read_text(encoding="utf-8"))
    if payload.get("schemaVersion") != 1:
        raise ValueError(f"unsupported media-slice schema in {path}")
    if not payload.get("slices"):
        raise ValueError(f"media-slice contract has no slices: {path}")
    return payload


def _zip_member_for_name(archive: zipfile.ZipFile, file_name: str) -> str:
    matches = [name for name in archive.namelist() if Path(name).name == file_name]
    if len(matches) != 1:
        raise ValueError(f"expected exactly one {file_name!r} in archive, found {len(matches)}")
    return matches[0]


def extract_contract(
    archive_path: Path,
    contract_path: Path,
    output_dir: Path | None = None,
    resolver=None,
) -> list[dict]:
    """Extract the slices of one contract.

    ``output_dir`` writes every slice into one directory. Without it the
    destination of a slice is resolved from the repository, because the
    product media and the media of the historical harness live in different
    Android source sets.
    """
    contract = load_contract(contract_path)
    source = contract["sourceReference"]
    crop = source["appCrop"]

    with zipfile.ZipFile(archive_path) as archive:
        member = _zip_member_for_name(archive, source["fileName"])
        source_bytes = archive.read(member)

    actual_source_sha = sha256_bytes(source_bytes)
    if actual_source_sha != source["sha256"]:
        raise ValueError(
            f"canonical source hash mismatch for {contract['screenId']}: "
            f"{actual_source_sha} != {source['sha256']}"
        )

    import io

    with Image.open(io.BytesIO(source_bytes)) as image:
        image = image.convert("RGB")
        app = image.crop((
            crop["xPx"],
            crop["yPx"],
            crop["xPx"] + crop["widthPx"],
            crop["yPx"] + crop["heightPx"],
        ))
        if app.size != (crop["widthPx"], crop["heightPx"]):
            raise ValueError(f"invalid app crop for {contract['screenId']}: {app.size}")

        evidence = []
        for item in contract["slices"]:
            resource_name = item.get("resourceName") or f"saved_{item['materialId'].replace('-', '_')}"
            if resolver is not None:
                output_path = Path(resolver(resource_name))
            elif output_dir is not None:
                output_path = output_dir / f"{resource_name}.png"
            else:
                output_path = ROOT / resolve_media_path(ROOT, f"{resource_name}.png").as_posix()
            output_path.parent.mkdir(parents=True, exist_ok=True)
            media = app.crop((
                item["xPx"],
                item["yPx"],
                item["xPx"] + item["widthPx"],
                item["yPx"] + item["heightPx"],
            ))
            media.save(output_path, format="PNG", optimize=True)
            actual_sha = sha256_file(output_path)
            expected_sha = item["derivedPngSha256"]
            if actual_sha != expected_sha:
                output_path.unlink(missing_ok=True)
                raise ValueError(
                    f"derived media hash mismatch for {contract['screenId']}/{item['materialId']}: "
                    f"{actual_sha} != {expected_sha}"
                )
            evidence.append({
                "screenId": contract["screenId"],
                "materialId": item["materialId"],
                "resourceName": resource_name,
                "widthPx": item["widthPx"],
                "heightPx": item["heightPx"],
                "sha256": actual_sha,
                "path": str(output_path),
            })
    return evidence


def extract_media_assets(
    archive_path: Path,
    output_dir: Path | None = None,
    contract_paths=DEFAULT_CONTRACTS,
    resolver=None,
) -> list[dict]:
    evidence = []
    for contract_path in contract_paths:
        evidence.extend(extract_contract(archive_path, Path(contract_path), output_dir, resolver))
    return evidence


def main() -> int:
    parser = argparse.ArgumentParser(description="Extract exact deterministic Android media slices from immutable INSTA references.")
    parser.add_argument("archive", type=Path, help="Path to insta-canonical-highres-png.zip")
    parser.add_argument(
        "--output",
        type=Path,
        help="Write every slice into this directory instead of the source set that owns it.",
    )
    parser.add_argument("--manifest", type=Path, help="Optional JSON evidence manifest output")
    args = parser.parse_args()

    evidence = extract_media_assets(args.archive, args.output)
    manifest = {
        "schemaVersion": 1,
        "archive": str(args.archive),
        "output": str(args.output) if args.output else None,
        "assets": evidence,
    }
    if args.manifest:
        args.manifest.parent.mkdir(parents=True, exist_ok=True)
        args.manifest.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
