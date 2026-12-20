from __future__ import annotations

import argparse
from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path, PurePosixPath
import subprocess

from PIL import Image

from tools.visual_qa.canonical_identity import PROTECTED_REFERENCE_SCREEN_IDS
from tools.visual_qa.media_resources import resolve_media_path


REFERENCE_PREFIX = PurePosixPath("design/reference/derived")
MANIFEST_PATH = PurePosixPath("design/reference/derived/materialization-manifest.json")
MEDIA_INTEGRITY_PATH = PurePosixPath("design/reference/measurement/media-binary-integrity.json")
MEASUREMENT_DIR = PurePosixPath("design/reference/measurement")


class CanonicalCheckoutError(ValueError):
    """Raised when a persisted canonical asset set is incomplete or not Git-identical."""


def _sha256_bytes(data: bytes) -> str:
    return sha256(data).hexdigest()


def _git_blob_sha1(data: bytes) -> str:
    return sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()


def _png_size(data: bytes) -> tuple[int, int]:
    with Image.open(BytesIO(data)) as image:
        return image.size


def _load_json(path: Path) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise CanonicalCheckoutError(f"cannot read JSON contract {path}: {exc}") from exc


def _expected_references(repo_root: Path) -> dict[PurePosixPath, dict]:
    measurement_dir = repo_root / MEASUREMENT_DIR.as_posix()
    result: dict[PurePosixPath, dict] = {}
    seen_screen_ids: dict[str, str] = {}

    for contract_name, protected_screen_id in PROTECTED_REFERENCE_SCREEN_IDS.items():
        contract_path = measurement_dir / contract_name
        if not contract_path.is_file():
            raise CanonicalCheckoutError(
                f"required canonical reference contract is missing: {contract_name}"
            )
        payload = _load_json(contract_path)
        expected_sha = payload.get("derivedReferenceSha256")
        crop = payload.get("crop")
        if not expected_sha or not isinstance(crop, dict):
            raise CanonicalCheckoutError(
                f"canonical reference contract is empty or invalid: {contract_name}"
            )

        screen_id = payload.get("screenId")
        if not isinstance(screen_id, str) or not screen_id.strip():
            raise CanonicalCheckoutError(
                f"canonical reference contract has no valid screenId: {contract_name}"
            )
        if screen_id != protected_screen_id:
            raise CanonicalCheckoutError(
                f"canonical reference contract {contract_name} protected screenId mismatch: "
                f"{screen_id!r} != {protected_screen_id!r}"
            )
        previous_contract = seen_screen_ids.get(screen_id)
        if previous_contract is not None:
            raise CanonicalCheckoutError(
                f"duplicate canonical reference screenId {screen_id!r}: "
                f"{previous_contract}, {contract_name}"
            )
        seen_screen_ids[screen_id] = contract_name

        path = REFERENCE_PREFIX / f"{Path(contract_name).stem}-reference.png"
        result[path] = {
            "screenId": screen_id,
            "sha256": str(expected_sha),
            "widthPx": int(crop["widthPx"]),
            "heightPx": int(crop["heightPx"]),
        }

    for contract_path in sorted(measurement_dir.glob("*.json")):
        if contract_path.name in PROTECTED_REFERENCE_SCREEN_IDS:
            continue
        payload = _load_json(contract_path)
        if payload.get("derivedReferenceSha256") and isinstance(payload.get("crop"), dict):
            raise CanonicalCheckoutError(
                f"unregistered canonical reference contract: {contract_path.name}"
            )
    return result


def _expected_media(repo_root: Path) -> dict[PurePosixPath, dict]:
    payload = _load_json(repo_root / MEDIA_INTEGRITY_PATH.as_posix())
    assets = payload.get("assets")
    if payload.get("schemaVersion") != 1 or not isinstance(assets, list) or not assets:
        raise CanonicalCheckoutError("media binary integrity contract is empty or invalid")
    result: dict[PurePosixPath, dict] = {}
    for item in assets:
        resource_name = item.get("resourceName")
        if not resource_name:
            raise CanonicalCheckoutError("media binary integrity entry has no resourceName")
        file_name = item.get("fileName") or f"{resource_name}.png"
        path = resolve_media_path(repo_root, str(file_name))
        if path in result:
            raise CanonicalCheckoutError(f"duplicate media integrity entry for {path}")
        for field in ("byteLength", "sha256", "gitBlobSha1"):
            if field not in item:
                raise CanonicalCheckoutError(f"media integrity entry for {path} missing {field}")
        result[path] = item
    return result


def _manifest_records(repo_root: Path) -> dict[PurePosixPath, dict]:
    payload = _load_json(repo_root / MANIFEST_PATH.as_posix())
    assets = payload.get("assets")
    if payload.get("schemaVersion") != 1 or not isinstance(assets, list) or not assets:
        raise CanonicalCheckoutError("materialization manifest is empty or invalid")
    result: dict[PurePosixPath, dict] = {}
    for item in assets:
        raw_path = item.get("path")
        if not raw_path:
            raise CanonicalCheckoutError("materialization manifest entry has no path")
        path = PurePosixPath(str(raw_path))
        if path.is_absolute() or ".." in path.parts:
            raise CanonicalCheckoutError(f"unsafe materialization manifest path: {raw_path}")
        if path in result:
            raise CanonicalCheckoutError(f"duplicate materialization manifest path: {path}")
        result[path] = item
    return result


def _git(repo_root: Path, *args: str) -> str:
    try:
        completed = subprocess.run(
            ["git", "-C", str(repo_root), *args],
            check=True,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
    except (OSError, subprocess.CalledProcessError) as exc:
        detail = getattr(exc, "stderr", None) or str(exc)
        raise CanonicalCheckoutError(f"git verification failed: {detail.strip()}") from exc
    return completed.stdout.strip()


def _tracked_blob_sha1(repo_root: Path, relative: PurePosixPath) -> str:
    output = _git(repo_root, "ls-files", "--stage", "--", relative.as_posix())
    lines = [line for line in output.splitlines() if line.strip()]
    if len(lines) != 1:
        raise CanonicalCheckoutError(f"canonical asset is not tracked exactly once: {relative}")
    metadata, _, listed_path = lines[0].partition("\t")
    fields = metadata.split()
    if len(fields) != 3 or fields[2] != "0" or listed_path != relative.as_posix():
        raise CanonicalCheckoutError(f"unexpected Git index entry for {relative}: {lines[0]}")
    return fields[1]


def _verify_manifest_record(record: dict, data: bytes, path: PurePosixPath) -> dict:
    actual = {
        "byteLength": len(data),
        "sha256": _sha256_bytes(data),
        "gitBlobSha1": _git_blob_sha1(data),
    }
    mismatches = [field for field, value in actual.items() if record.get(field) != value]
    if mismatches:
        raise CanonicalCheckoutError(
            f"materialization manifest integrity mismatch for {path}: {', '.join(mismatches)}"
        )
    width, height = _png_size(data)
    if record.get("widthPx") != width or record.get("heightPx") != height:
        raise CanonicalCheckoutError(f"materialization manifest dimensions mismatch for {path}")
    return {**actual, "widthPx": width, "heightPx": height}


def verify_checkout(repo_root: str | Path) -> dict:
    repo_root = Path(repo_root).resolve()
    if _git(repo_root, "rev-parse", "--is-inside-work-tree") != "true":
        raise CanonicalCheckoutError(f"not a Git worktree: {repo_root}")
    commit = _git(repo_root, "rev-parse", "HEAD")

    references = _expected_references(repo_root)
    media = _expected_media(repo_root)
    manifest = _manifest_records(repo_root)
    expected_paths = set(references) | set(media)
    if set(manifest) != expected_paths:
        missing = sorted(path.as_posix() for path in expected_paths - set(manifest))
        unexpected = sorted(path.as_posix() for path in set(manifest) - expected_paths)
        raise CanonicalCheckoutError(
            f"canonical persisted asset set mismatch: missing={missing}, unexpected={unexpected}"
        )

    manifest_blob = _tracked_blob_sha1(repo_root, MANIFEST_PATH)
    manifest_data = (repo_root / MANIFEST_PATH.as_posix()).read_bytes()
    if _git_blob_sha1(manifest_data) != manifest_blob:
        raise CanonicalCheckoutError("materialization manifest worktree bytes differ from tracked Git blob")

    evidence_assets: list[dict] = []
    for path in sorted(expected_paths, key=lambda item: item.as_posix()):
        target = repo_root / path.as_posix()
        if not target.is_file():
            raise CanonicalCheckoutError(f"required canonical asset is missing: {path}")
        data = target.read_bytes()
        manifest_record = manifest[path]
        actual = _verify_manifest_record(manifest_record, data, path)
        tracked_blob = _tracked_blob_sha1(repo_root, path)
        if tracked_blob != actual["gitBlobSha1"]:
            raise CanonicalCheckoutError(
                f"tracked Git blob mismatch for {path}: {tracked_blob} != {actual['gitBlobSha1']}"
            )

        identity: dict[str, str] = {}
        if path in references:
            contract = references[path]
            if manifest_record.get("kind") != "reference":
                raise CanonicalCheckoutError(f"canonical asset kind mismatch for {path}")
            mismatches = []
            if manifest_record.get("screenId") != contract["screenId"]:
                mismatches.append("screenId")
            if actual["sha256"] != contract["sha256"]:
                mismatches.append("sha256")
            if actual["widthPx"] != contract["widthPx"]:
                mismatches.append("widthPx")
            if actual["heightPx"] != contract["heightPx"]:
                mismatches.append("heightPx")
            if mismatches:
                raise CanonicalCheckoutError(
                    f"canonical reference contract mismatch for {path}: {', '.join(mismatches)}"
                )
            kind = "reference"
            identity = {"screenId": contract["screenId"]}
        else:
            contract = media[path]
            if manifest_record.get("kind") != "media":
                raise CanonicalCheckoutError(f"canonical asset kind mismatch for {path}")
            mismatches = []
            if actual["byteLength"] != int(contract["byteLength"]):
                mismatches.append("byteLength")
            if actual["sha256"] != str(contract["sha256"]):
                mismatches.append("sha256")
            if actual["gitBlobSha1"] != str(contract["gitBlobSha1"]):
                mismatches.append("gitBlobSha1")
            if mismatches:
                raise CanonicalCheckoutError(
                    f"binary integrity mismatch for {path}: {', '.join(mismatches)}"
                )
            kind = "media"

        evidence_assets.append(
            {
                "kind": kind,
                "path": path.as_posix(),
                **identity,
                **actual,
                "trackedBlobSha1": tracked_blob,
            }
        )

    return {
        "schemaVersion": 1,
        "commit": commit,
        "assetCount": len(evidence_assets),
        "referenceCount": len(references),
        "mediaCount": len(media),
        "manifestTrackedBlobSha1": manifest_blob,
        "assets": evidence_assets,
    }


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Fail closed unless a normal/fresh Git checkout contains the complete canonical "
            "INSTA reference + media set and every persisted PNG matches its repository "
            "contracts, protected screen identity, and tracked Git blob."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
    )
    parser.add_argument("--evidence", type=Path)
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    evidence = verify_checkout(args.repo_root)
    rendered = json.dumps(evidence, ensure_ascii=False, indent=2) + "\n"
    if args.evidence:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(rendered, encoding="utf-8")
    print(rendered, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
