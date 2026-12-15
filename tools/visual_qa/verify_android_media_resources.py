from __future__ import annotations

import argparse
from hashlib import sha1, sha256
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
DEFAULT_MANIFEST = ROOT / "design/reference/measurement/media-binary-integrity.json"
DEFAULT_RESOURCE_DIR = ROOT / "app/src/main/res/drawable-nodpi"


class BinaryIntegrityError(ValueError):
    """Raised when a persisted Android media resource is not byte-identical to its contract."""


def git_blob_sha1(data: bytes) -> str:
    """Compute the Git object id independently from any GitHub API response."""
    header = f"blob {len(data)}\0".encode("ascii")
    return sha1(header + data).hexdigest()


def load_integrity_manifest(path: Path) -> dict:
    payload = json.loads(path.read_text(encoding="utf-8"))
    if payload.get("schemaVersion") != 1:
        raise BinaryIntegrityError(f"unsupported integrity manifest schema: {path}")
    assets = payload.get("assets")
    if not isinstance(assets, list) or not assets:
        raise BinaryIntegrityError(f"integrity manifest has no assets: {path}")

    names: set[str] = set()
    for item in assets:
        required = {"resourceName", "fileName", "byteLength", "sha256", "gitBlobSha1"}
        missing = required - item.keys()
        if missing:
            raise BinaryIntegrityError(
                f"integrity contract for {item.get('resourceName', '<unknown>')} missing {sorted(missing)}"
            )
        if item["resourceName"] in names:
            raise BinaryIntegrityError(f"duplicate resourceName: {item['resourceName']}")
        names.add(item["resourceName"])
    return payload


def verify_resource_bytes(data: bytes, item: dict) -> dict:
    actual_length = len(data)
    actual_sha256 = sha256(data).hexdigest()
    actual_git_sha1 = git_blob_sha1(data)

    expected_length = int(item["byteLength"])
    expected_sha256 = str(item["sha256"])
    expected_git_sha1 = str(item["gitBlobSha1"])

    mismatches: list[str] = []
    if actual_length != expected_length:
        mismatches.append(f"byteLength {actual_length} != {expected_length}")
    if actual_sha256 != expected_sha256:
        mismatches.append(f"sha256 {actual_sha256} != {expected_sha256}")
    if actual_git_sha1 != expected_git_sha1:
        mismatches.append(f"gitBlobSha1 {actual_git_sha1} != {expected_git_sha1}")
    if mismatches:
        raise BinaryIntegrityError(
            f"{item['fileName']} failed binary integrity: " + "; ".join(mismatches)
        )

    return {
        "resourceName": item["resourceName"],
        "fileName": item["fileName"],
        "byteLength": actual_length,
        "sha256": actual_sha256,
        "gitBlobSha1": actual_git_sha1,
    }


def verify_resource_directory(manifest: dict, resource_dir: Path) -> list[dict]:
    evidence: list[dict] = []
    for item in manifest["assets"]:
        path = resource_dir / item["fileName"]
        if not path.is_file():
            raise BinaryIntegrityError(f"required canonical Android resource is missing: {path}")
        evidence.append(verify_resource_bytes(path.read_bytes(), item))
    return evidence


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Fail closed unless persisted Home/Saved Android PNG resources match byte length, SHA-256, and independent Git blob SHA-1."
    )
    parser.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    parser.add_argument("--resource-dir", type=Path, default=DEFAULT_RESOURCE_DIR)
    parser.add_argument("--evidence", type=Path, help="Optional JSON evidence output")
    args = parser.parse_args()

    manifest = load_integrity_manifest(args.manifest)
    assets = verify_resource_directory(manifest, args.resource_dir)
    result = {
        "schemaVersion": 1,
        "manifest": str(args.manifest),
        "resourceDir": str(args.resource_dir),
        "assets": assets,
    }
    rendered = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    if args.evidence:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(rendered, encoding="utf-8")
    print(rendered, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
