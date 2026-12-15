from __future__ import annotations

import argparse
from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path, PurePosixPath
import shutil
import tempfile
import zipfile

from PIL import Image

from tools.visual_qa.media_resources import (
    allowed_media_prefixes,
    resolve_media_path,
)


REFERENCE_PREFIX = PurePosixPath("design/reference/derived")
MANIFEST_NAME = "design/reference/derived/materialization-manifest.json"
MEDIA_INTEGRITY_PATH = "design/reference/measurement/media-binary-integrity.json"
ALLOWED_SIDECARS = {"HANDOFF.txt", "CANONICAL_ASSET_HANDOFF.md"}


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


def _safe_asset_path(value: str, media_prefixes: tuple[PurePosixPath, ...]) -> PurePosixPath:
    path = PurePosixPath(value)
    if path.is_absolute() or ".." in path.parts:
        raise ValueError(f"unsafe handoff asset path: {value}")
    if path == PurePosixPath(MANIFEST_NAME):
        raise ValueError("manifest cannot list itself as an asset")
    allowed = (REFERENCE_PREFIX, *media_prefixes)
    if not any(path == prefix or prefix in path.parents for prefix in allowed):
        raise ValueError(f"handoff asset path is outside canonical destinations: {value}")
    return path


def _verify_png_metadata(data: bytes, record: dict) -> None:
    with Image.open(BytesIO(data)) as image:
        width, height = image.size
    if width != record["widthPx"] or height != record["heightPx"]:
        raise ValueError(
            f"PNG dimensions mismatch for {record['path']}: {(width, height)} != "
            f"{(record['widthPx'], record['heightPx'])}"
        )


def _verify_record_bytes(data: bytes, record: dict, *, context: str) -> None:
    actual = _integrity_triple(data)
    expected = {
        field: record[field]
        for field in ("byteLength", "sha256", "gitBlobSha1")
    }
    if actual != expected:
        raise ValueError(f"{context} integrity mismatch for {record['path']}")
    _verify_png_metadata(data, record)


def _locked_media_by_path(repo_root: Path) -> dict[PurePosixPath, dict]:
    path = repo_root / MEDIA_INTEGRITY_PATH
    payload = json.loads(path.read_text(encoding="utf-8"))
    assets = payload.get("assets")
    if not isinstance(assets, list) or not assets:
        raise ValueError("locked media integrity manifest is empty or invalid")

    result: dict[PurePosixPath, dict] = {}
    for item in assets:
        if not isinstance(item, dict) or not item.get("resourceName"):
            raise ValueError("locked media integrity entry is invalid")
        file_name = item.get("fileName") or f"{item['resourceName']}.png"
        asset_path = resolve_media_path(repo_root, file_name)
        if asset_path in result:
            raise ValueError(f"duplicate locked media integrity entry for {asset_path}")
        result[asset_path] = item
    return result


def _locked_references_by_path(repo_root: Path) -> dict[PurePosixPath, dict]:
    measurement_dir = repo_root / "design/reference/measurement"
    result: dict[PurePosixPath, dict] = {}
    for contract_path in sorted(measurement_dir.glob("*.json")):
        payload = json.loads(contract_path.read_text(encoding="utf-8"))
        expected_sha = payload.get("derivedReferenceSha256")
        crop = payload.get("crop")
        if not expected_sha or not isinstance(crop, dict):
            continue
        asset_path = REFERENCE_PREFIX / f"{contract_path.stem}-reference.png"
        if asset_path in result:
            raise ValueError(f"duplicate canonical reference contract for {asset_path}")
        result[asset_path] = {
            "sha256": expected_sha,
            "widthPx": crop.get("widthPx"),
            "heightPx": crop.get("heightPx"),
        }
    if not result:
        raise ValueError("canonical reference contracts are empty or invalid")
    return result


def _verify_canonical_contracts(
    manifest: dict,
    payloads: dict[PurePosixPath, bytes],
    repo_root: Path,
) -> None:
    locked_media = _locked_media_by_path(repo_root)
    locked_references = _locked_references_by_path(repo_root)
    allowed_media = allowed_media_prefixes(repo_root)
    expected_paths = set(locked_references) | set(locked_media)
    actual_paths = {
        _safe_asset_path(record["path"], allowed_media) for record in manifest["assets"]
    }
    if actual_paths != expected_paths:
        missing = sorted(path.as_posix() for path in expected_paths - actual_paths)
        unexpected = sorted(path.as_posix() for path in actual_paths - expected_paths)
        raise ValueError(
            f"canonical handoff asset set mismatch: missing={missing}, unexpected={unexpected}"
        )

    records_by_path = {
        _safe_asset_path(record["path"], allowed_media): record
        for record in manifest["assets"]
    }
    for path, reference in locked_references.items():
        record = records_by_path[path]
        if record.get("kind") != "reference":
            raise ValueError(f"canonical asset kind mismatch for {path}")
        mismatches = []
        if record.get("sha256") != reference["sha256"]:
            mismatches.append("sha256")
        if record.get("widthPx") != reference["widthPx"]:
            mismatches.append("widthPx")
        if record.get("heightPx") != reference["heightPx"]:
            mismatches.append("heightPx")
        if mismatches:
            raise ValueError(
                f"canonical reference contract mismatch for {path}: {', '.join(mismatches)}"
            )
        _verify_record_bytes(payloads[path], record, context="canonical reference payload")

    for path, locked in locked_media.items():
        record = records_by_path[path]
        if record.get("kind") != "media":
            raise ValueError(f"canonical asset kind mismatch for {path}")
        mismatches = [
            field
            for field in ("byteLength", "sha256", "gitBlobSha1")
            if locked.get(field) != record.get(field)
        ]
        if mismatches:
            raise ValueError(
                f"locked media integrity mismatch for {path.stem}: {', '.join(mismatches)}"
            )
        _verify_record_bytes(payloads[path], record, context="locked media payload")


def verify_handoff_archive(
    handoff_zip: str | Path,
    *,
    expected_zip_sha256: str | None = None,
) -> tuple[dict, dict[PurePosixPath, bytes]]:
    handoff_zip = Path(handoff_zip)
    archive_bytes = handoff_zip.read_bytes()
    actual_archive_sha = _sha256_bytes(archive_bytes)
    if expected_zip_sha256 and actual_archive_sha != expected_zip_sha256:
        raise ValueError(
            f"handoff archive SHA-256 mismatch: {actual_archive_sha} != {expected_zip_sha256}"
        )

    with zipfile.ZipFile(BytesIO(archive_bytes)) as zf:
        names = zf.namelist()
        if names.count(MANIFEST_NAME) != 1:
            raise ValueError("handoff archive must contain exactly one materialization manifest")
        manifest = json.loads(zf.read(MANIFEST_NAME).decode("utf-8"))
        if manifest.get("schemaVersion") != 1:
            raise ValueError("unsupported handoff manifest schema")
        records = manifest.get("assets")
        if not isinstance(records, list) or not records:
            raise ValueError("handoff manifest has no assets")

        payloads: dict[PurePosixPath, bytes] = {}
        expected_names: set[str] = {MANIFEST_NAME}
        allowed_media = allowed_media_prefixes()
        for record in records:
            path = _safe_asset_path(record["path"], allowed_media)
            name = path.as_posix()
            if name in expected_names:
                raise ValueError(f"duplicate asset path in handoff manifest: {name}")
            expected_names.add(name)
            if names.count(name) != 1:
                raise ValueError(f"handoff archive must contain exactly one {name}")
            data = zf.read(name)
            if len(data) != record["byteLength"]:
                raise ValueError(f"byte length mismatch for {name}")
            if _sha256_bytes(data) != record["sha256"]:
                raise ValueError(f"SHA-256 mismatch for {name}")
            if _git_blob_sha1(data) != record["gitBlobSha1"]:
                raise ValueError(f"Git blob SHA-1 mismatch for {name}")
            _verify_png_metadata(data, record)
            payloads[path] = data

        extra = [
            name
            for name in names
            if not name.endswith("/")
            and name not in expected_names
            and name not in ALLOWED_SIDECARS
        ]
        if extra:
            raise ValueError(f"unexpected files in handoff archive: {extra}")

    return manifest, payloads


def _mkdir_with_tracking(parent: Path, repo_root: Path, created_dirs: set[Path]) -> None:
    missing: list[Path] = []
    current = parent
    while current != repo_root and not current.exists():
        missing.append(current)
        current = current.parent
    parent.mkdir(parents=True, exist_ok=True)
    created_dirs.update(missing)


def _rollback(backups: dict[Path, bytes | None], created_dirs: set[Path]) -> None:
    for target, previous in backups.items():
        if previous is None:
            target.unlink(missing_ok=True)
        else:
            target.write_bytes(previous)
    for directory in sorted(created_dirs, key=lambda item: len(item.parts), reverse=True):
        try:
            directory.rmdir()
        except OSError:
            pass


def promote_handoff(
    handoff_zip: str | Path,
    repo_root: str | Path,
    *,
    expected_zip_sha256: str | None = None,
) -> dict:
    """Promote a complete canonical binary handoff fail-closed.

    Archive entries must be self-consistent, exactly match the repository's
    canonical reference contracts and locked media integrity set, and survive a
    post-write byte/triple re-read. Any failure restores prior repository bytes.
    Known documentation sidecars are metadata only and are never promoted.
    """

    repo_root = Path(repo_root)
    manifest, payloads = verify_handoff_archive(
        handoff_zip,
        expected_zip_sha256=expected_zip_sha256,
    )
    _verify_canonical_contracts(manifest, payloads, repo_root)

    records_by_path = {
        PurePosixPath(record["path"]): record for record in manifest["assets"]
    }
    manifest_bytes = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8")

    with tempfile.TemporaryDirectory(prefix="insta-promote-") as tmp:
        tmp_root = Path(tmp)
        publish_items: list[tuple[PurePosixPath, bytes, dict | None]] = []
        for relative, data in payloads.items():
            staged = tmp_root / relative.as_posix()
            staged.parent.mkdir(parents=True, exist_ok=True)
            staged.write_bytes(data)
            if staged.read_bytes() != data:
                raise ValueError(f"staging byte mismatch for {relative}")
            publish_items.append((relative, data, records_by_path[relative]))

        manifest_relative = PurePosixPath(MANIFEST_NAME)
        staged_manifest = tmp_root / MANIFEST_NAME
        staged_manifest.parent.mkdir(parents=True, exist_ok=True)
        staged_manifest.write_bytes(manifest_bytes)
        if staged_manifest.read_bytes() != manifest_bytes:
            raise ValueError(f"staging byte mismatch for {MANIFEST_NAME}")
        publish_items.append((manifest_relative, manifest_bytes, None))

        backups: dict[Path, bytes | None] = {}
        created_dirs: set[Path] = set()
        try:
            for relative, expected_data, record in publish_items:
                target = repo_root / relative.as_posix()
                backups[target] = target.read_bytes() if target.is_file() else None
                _mkdir_with_tracking(target.parent, repo_root, created_dirs)
                shutil.copyfile(tmp_root / relative.as_posix(), target)

                persisted = target.read_bytes()
                if record is None:
                    if persisted != expected_data:
                        raise ValueError(f"post-persistence integrity mismatch for {relative}")
                else:
                    if persisted != expected_data:
                        raise ValueError(
                            f"post-persistence integrity mismatch for {record['path']}"
                        )
                    _verify_record_bytes(persisted, record, context="post-persistence")
        except Exception:
            _rollback(backups, created_dirs)
            raise

    return manifest


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Verify and promote an INSTA canonical binary handoff into a normal Git worktree."
    )
    parser.add_argument("handoff_zip", type=Path)
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
    )
    parser.add_argument("--expected-zip-sha256")
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    manifest = promote_handoff(
        args.handoff_zip,
        args.repo_root,
        expected_zip_sha256=args.expected_zip_sha256,
    )
    print(json.dumps({"promoted": len(manifest["assets"])}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
