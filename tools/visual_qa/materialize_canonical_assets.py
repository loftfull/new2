from __future__ import annotations

import argparse
from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path
import shutil
import tempfile
from typing import Iterable
import zipfile

from PIL import Image

from tools.visual_qa.canonical_identity import protected_screen_id
from tools.visual_qa.media_resources import resolve_media_path


DEFAULT_SCREEN_CONTRACT_NAMES = (
    "topics-home.json",
    "saved-grid.json",
    "tags-library.json",
    "search-results.json",
    "material-detail.json",
)

DEFAULT_MEDIA_CONTRACT_NAMES = (
    "topics-media-slices.json",
    "saved-media-slices.json",
    "tags-media-slices.json",
    "search-media-slices.json",
    "material-detail-media-slices.json",
)

DEFAULT_MEDIA_INTEGRITY_NAME = "media-binary-integrity.json"


def _sha256_bytes(data: bytes) -> str:
    return sha256(data).hexdigest()


def _git_blob_sha1(data: bytes) -> str:
    return sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()


def _integrity_triple(data: bytes) -> dict[str, int | str]:
    return {
        "byteLength": len(data),
        "sha256": _sha256_bytes(data),
        "gitBlobSha1": _git_blob_sha1(data),
    }


def _png_bytes(image: Image.Image) -> bytes:
    out = BytesIO()
    image.convert("RGB").save(out, format="PNG", optimize=True)
    return out.getvalue()


def _unique_member(archive: zipfile.ZipFile, file_name: str) -> str:
    matches = [name for name in archive.namelist() if Path(name).name == file_name]
    if len(matches) != 1:
        raise ValueError(
            f"expected exactly one {file_name!r} in archive, found {len(matches)}"
        )
    return matches[0]


def _validate_source(
    archive: zipfile.ZipFile,
    *,
    file_name: str,
    expected_sha256: str,
    expected_size: tuple[int, int] | None = None,
) -> bytes:
    member = _unique_member(archive, file_name)
    data = archive.read(member)
    actual_sha = _sha256_bytes(data)
    if actual_sha != expected_sha256:
        raise ValueError(
            f"canonical source hash mismatch for {file_name}: "
            f"{actual_sha} != {expected_sha256}"
        )
    if expected_size is not None:
        with Image.open(BytesIO(data)) as image:
            if image.size != expected_size:
                raise ValueError(
                    f"canonical source dimensions mismatch for {file_name}: "
                    f"{image.size} != {expected_size}"
                )
    return data


def _crop_from_bytes(
    source: bytes,
    *,
    x: int,
    y: int,
    width: int,
    height: int,
) -> bytes:
    if min(x, y, width, height) < 0 or width == 0 or height == 0:
        raise ValueError("crop coordinates must be non-negative and dimensions positive")
    with Image.open(BytesIO(source)) as image:
        rgb = image.convert("RGB")
        right = x + width
        bottom = y + height
        if right > rgb.width or bottom > rgb.height:
            raise ValueError(
                f"crop {(x, y, width, height)} exceeds source bounds {rgb.size}"
            )
        return _png_bytes(rgb.crop((x, y, right, bottom)))


def _asset_record(
    kind: str,
    relative_path: Path,
    data: bytes,
    *,
    screen_id: str | None = None,
) -> dict:
    with Image.open(BytesIO(data)) as image:
        width, height = image.size
    record = {
        "kind": kind,
        "path": relative_path.as_posix(),
        **_integrity_triple(data),
        "widthPx": width,
        "heightPx": height,
    }
    if screen_id is not None:
        if not isinstance(screen_id, str) or not screen_id.strip():
            raise ValueError("canonical reference screenId must be a non-empty string")
        record["screenId"] = screen_id
    return record


def _load_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def _load_locked_media_integrity(measurement_dir: Path) -> dict[str, dict]:
    path = measurement_dir / DEFAULT_MEDIA_INTEGRITY_NAME
    payload = _load_json(path)
    assets = payload.get("assets")
    if not isinstance(assets, list) or not assets:
        raise ValueError("locked media integrity manifest is empty or invalid")

    by_resource: dict[str, dict] = {}
    for item in assets:
        if not isinstance(item, dict) or not item.get("resourceName"):
            raise ValueError("locked media integrity entry is invalid")
        resource_name = str(item["resourceName"])
        if resource_name in by_resource:
            raise ValueError(
                f"duplicate locked media integrity entry for {resource_name}"
            )
        by_resource[resource_name] = item
    return by_resource


def _verify_locked_media_record(
    *, resource_name: str, relative: Path, data: bytes, locked: dict
) -> None:
    if locked.get("fileName") not in (None, relative.name):
        raise ValueError(
            f"locked media integrity mismatch for {resource_name}: "
            f"fileName {relative.name!r} != {locked.get('fileName')!r}"
        )
    actual = _integrity_triple(data)
    mismatches = [
        field
        for field in ("byteLength", "sha256", "gitBlobSha1")
        if locked.get(field) != actual[field]
    ]
    if mismatches:
        raise ValueError(
            f"locked media integrity mismatch for {resource_name}: "
            f"{', '.join(mismatches)}"
        )


def _verify_persisted_asset(target: Path, expected_data: bytes, record: dict) -> None:
    persisted = target.read_bytes()
    actual = _integrity_triple(persisted)
    expected = {field: record[field] for field in ("byteLength", "sha256", "gitBlobSha1")}
    if persisted != expected_data or actual != expected:
        raise ValueError(f"post-persistence integrity mismatch for {record['path']}")


def _persisted_media_paths(repo_root: Path) -> dict[str, Path]:
    """Where the checked-in materialization manifest keeps each media file.

    The product media lives in the shipped Android source set and the media
    of the historical harness in the harness source set. The manifest records
    the destination of every asset, so a re-materialization writes the file
    back to the place it came from.
    """
    manifest_path = repo_root / "design/reference/derived/materialization-manifest.json"
    if not manifest_path.is_file():
        return {}
    try:
        payload = json.loads(manifest_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError:
        return {}
    result: dict[str, Path] = {}
    for asset in payload.get("assets", []):
        if asset.get("kind") != "media":
            continue
        path = asset.get("path")
        if path:
            result[Path(path).name] = Path(path)
    return result


def _media_destination(
    repo_root: Path, resource_name: str, persisted: dict[str, Path]
) -> Path:
    """The repository-relative path of a media slice."""
    file_name = f"{resource_name}.png"
    known = persisted.get(file_name)
    if known is not None:
        return known
    return Path(resolve_media_path(repo_root, file_name).as_posix())


def materialize_canonical_assets(
    archive_path: str | Path,
    repo_root: str | Path,
    *,
    screen_contract_names: Iterable[str] = DEFAULT_SCREEN_CONTRACT_NAMES,
    media_contract_names: Iterable[str] = DEFAULT_MEDIA_CONTRACT_NAMES,
) -> dict:
    """Materialize immutable reference crops and exact media fail-closed."""
    archive_path = Path(archive_path)
    repo_root = Path(repo_root)
    measurement_dir = repo_root / "design/reference/measurement"
    screen_contract_names = tuple(screen_contract_names)
    media_contract_names = tuple(media_contract_names)
    locked_media = (
        _load_locked_media_integrity(measurement_dir)
        if media_contract_names
        else {}
    )

    staged: list[tuple[Path, bytes, dict]] = []
    seen_reference_screen_ids: dict[str, str] = {}
    persisted_media_paths = _persisted_media_paths(repo_root)

    with zipfile.ZipFile(archive_path) as archive:
        for contract_name in screen_contract_names:
            expected_screen_id = protected_screen_id(contract_name)
            contract_path = measurement_dir / contract_name
            contract = _load_json(contract_path)
            screen_id = contract.get("screenId")
            if not isinstance(screen_id, str) or not screen_id.strip():
                raise ValueError(
                    f"canonical screen contract {contract_name} has no valid screenId"
                )
            if screen_id != expected_screen_id:
                raise ValueError(
                    f"canonical screen contract {contract_name} protected screenId mismatch: "
                    f"{screen_id!r} != {expected_screen_id!r}"
                )
            previous_contract = seen_reference_screen_ids.get(screen_id)
            if previous_contract is not None:
                raise ValueError(
                    f"duplicate canonical reference screenId {screen_id!r}: "
                    f"{previous_contract}, {contract_name}"
                )
            seen_reference_screen_ids[screen_id] = contract_name

            source = contract["source"]
            source_bytes = _validate_source(
                archive,
                file_name=source["fileName"],
                expected_sha256=source["sha256"],
                expected_size=(source["widthPx"], source["heightPx"]),
            )
            crop = contract["crop"]
            derived = _crop_from_bytes(
                source_bytes,
                x=crop["xPx"],
                y=crop["yPx"],
                width=crop["widthPx"],
                height=crop["heightPx"],
            )
            actual_sha = _sha256_bytes(derived)
            expected_sha = contract["derivedReferenceSha256"]
            if actual_sha != expected_sha:
                raise ValueError(
                    f"derived reference hash mismatch for {screen_id}: "
                    f"{actual_sha} != {expected_sha}"
                )

            relative = Path("design/reference/derived") / (
                f"{Path(contract_name).stem}-reference.png"
            )
            staged.append(
                (
                    relative,
                    derived,
                    _asset_record(
                        "reference",
                        relative,
                        derived,
                        screen_id=screen_id,
                    ),
                )
            )

        for contract_name in media_contract_names:
            contract_path = measurement_dir / contract_name
            contract = _load_json(contract_path)
            source = contract["sourceReference"]
            source_bytes = _validate_source(
                archive,
                file_name=source["fileName"],
                expected_sha256=source["sha256"],
            )
            app_crop = source["appCrop"]
            app_bytes = _crop_from_bytes(
                source_bytes,
                x=app_crop["xPx"],
                y=app_crop["yPx"],
                width=app_crop["widthPx"],
                height=app_crop["heightPx"],
            )
            for item in contract["slices"]:
                media = _crop_from_bytes(
                    app_bytes,
                    x=item["xPx"],
                    y=item["yPx"],
                    width=item["widthPx"],
                    height=item["heightPx"],
                )
                actual_sha = _sha256_bytes(media)
                expected_sha = item["derivedPngSha256"]
                if actual_sha != expected_sha:
                    raise ValueError(
                        f"derived media hash mismatch for "
                        f"{contract['screenId']}/{item['materialId']}: "
                        f"{actual_sha} != {expected_sha}"
                    )
                resource_name = item.get("resourceName") or (
                    f"saved_{item['materialId'].replace('-', '_')}"
                )
                relative = _media_destination(
                    repo_root, resource_name, persisted_media_paths
                )
                locked = locked_media.get(resource_name)
                if locked is None:
                    raise ValueError(
                        f"locked media integrity entry missing for {resource_name}"
                    )
                _verify_locked_media_record(
                    resource_name=resource_name,
                    relative=relative,
                    data=media,
                    locked=locked,
                )
                staged.append(
                    (relative, media, _asset_record("media", relative, media))
                )

    manifest = {
        "schemaVersion": 1,
        "archive": {
            "fileName": archive_path.name,
            "byteLength": archive_path.stat().st_size,
            "sha256": sha256(archive_path.read_bytes()).hexdigest(),
        },
        "assets": [record for _, _, record in staged],
    }
    manifest_relative = Path("design/reference/derived/materialization-manifest.json")
    manifest_bytes = (
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    ).encode("utf-8")

    with tempfile.TemporaryDirectory(prefix="insta-canonical-assets-") as tmp:
        tmp_root = Path(tmp)
        publish_items: list[tuple[Path, bytes, dict | None]] = []
        for relative, data, record in staged:
            staged_path = tmp_root / relative
            staged_path.parent.mkdir(parents=True, exist_ok=True)
            staged_path.write_bytes(data)
            if staged_path.read_bytes() != data:
                raise ValueError(f"staging byte mismatch for {relative}")
            publish_items.append((relative, data, record))

        staged_manifest = tmp_root / manifest_relative
        staged_manifest.parent.mkdir(parents=True, exist_ok=True)
        staged_manifest.write_bytes(manifest_bytes)
        if staged_manifest.read_bytes() != manifest_bytes:
            raise ValueError(f"staging byte mismatch for {manifest_relative}")
        publish_items.append((manifest_relative, manifest_bytes, None))

        backups: dict[Path, bytes | None] = {}
        try:
            for relative, expected_data, record in publish_items:
                target = repo_root / relative
                backups[target] = target.read_bytes() if target.is_file() else None
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(tmp_root / relative, target)

                if record is None:
                    if target.read_bytes() != expected_data:
                        raise ValueError(
                            f"post-persistence integrity mismatch for {relative}"
                        )
                else:
                    _verify_persisted_asset(target, expected_data, record)
        except Exception:
            for target, previous in backups.items():
                if previous is None:
                    target.unlink(missing_ok=True)
                else:
                    target.write_bytes(previous)
            raise

    return manifest


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Materialize canonical INSTA derived references and exact media from the "
            "immutable archive, failing closed on hash or protected-screen identity mismatch."
        )
    )
    parser.add_argument("archive", type=Path)
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
    )
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    manifest = materialize_canonical_assets(args.archive, args.repo_root)
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
