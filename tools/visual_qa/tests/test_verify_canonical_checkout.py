from __future__ import annotations

from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path
import subprocess

from PIL import Image
import pytest

from tools.visual_qa.canonical_identity import PROTECTED_REFERENCE_SCREEN_IDS
from tools.visual_qa.verify_canonical_checkout import (
    CanonicalCheckoutError,
    verify_checkout,
)


def png_bytes(size=(8, 6), color=(12, 34, 56)) -> bytes:
    out = BytesIO()
    Image.new("RGB", size, color).save(out, format="PNG", optimize=True)
    return out.getvalue()


def git_blob_sha1(data: bytes) -> str:
    return sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()


def record(
    kind: str,
    path: str,
    data: bytes,
    size: tuple[int, int],
    *,
    screen_id: str | None = None,
) -> dict:
    payload = {
        "kind": kind,
        "path": path,
        "byteLength": len(data),
        "sha256": sha256(data).hexdigest(),
        "gitBlobSha1": git_blob_sha1(data),
        "widthPx": size[0],
        "heightPx": size[1],
    }
    if screen_id is not None:
        payload["screenId"] = screen_id
    return payload


def git(repo: Path, *args: str) -> str:
    return subprocess.run(
        ["git", "-C", str(repo), *args],
        check=True,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    ).stdout.strip()


def build_repo(tmp_path: Path) -> tuple[Path, Path, Path]:
    repo = tmp_path / "repo"
    measurement = repo / "design/reference/measurement"
    derived = repo / "design/reference/derived"
    media_dir = repo / "app/src/main/res/drawable-nodpi"
    measurement.mkdir(parents=True)
    derived.mkdir(parents=True)
    media_dir.mkdir(parents=True)

    manifest_assets: list[dict] = []
    topics_ref_path: Path | None = None
    for index, (contract_name, screen_id) in enumerate(PROTECTED_REFERENCE_SCREEN_IDS.items(), start=1):
        reference = png_bytes((8, 6), (index, index + 1, index + 2))
        stem = Path(contract_name).stem
        ref_path = derived / f"{stem}-reference.png"
        ref_path.write_bytes(reference)
        if contract_name == "topics-home.json":
            topics_ref_path = ref_path
        (measurement / contract_name).write_text(
            json.dumps(
                {
                    "screenId": screen_id,
                    "crop": {"xPx": 0, "yPx": 0, "widthPx": 8, "heightPx": 6},
                    "derivedReferenceSha256": sha256(reference).hexdigest(),
                }
            ),
            encoding="utf-8",
        )
        manifest_assets.append(
            record(
                "reference",
                f"design/reference/derived/{stem}-reference.png",
                reference,
                (8, 6),
                screen_id=screen_id,
            )
        )

    assert topics_ref_path is not None
    media = png_bytes((5, 4), (40, 50, 60))
    media_path = media_dir / "home_workspace.png"
    media_path.write_bytes(media)
    (measurement / "media-binary-integrity.json").write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "assets": [
                    {
                        "resourceName": "home_workspace",
                        "fileName": "home_workspace.png",
                        "byteLength": len(media),
                        "sha256": sha256(media).hexdigest(),
                        "gitBlobSha1": git_blob_sha1(media),
                    }
                ],
            }
        ),
        encoding="utf-8",
    )
    manifest_assets.append(
        record("media", "app/src/main/res/drawable-nodpi/home_workspace.png", media, (5, 4))
    )
    manifest = {
        "schemaVersion": 1,
        "archive": {"fileName": "canonical.zip", "byteLength": 1, "sha256": "0" * 64},
        "assets": manifest_assets,
    }
    manifest_path = derived / "materialization-manifest.json"
    manifest_path.write_text(json.dumps(manifest), encoding="utf-8")

    git(repo, "init")
    git(repo, "config", "user.email", "test@example.com")
    git(repo, "config", "user.name", "Test")
    git(repo, "add", ".")
    git(repo, "commit", "-m", "canonical assets")
    return repo, topics_ref_path, media_path


def _manifest_record(repo: Path, path: str) -> tuple[Path, dict, dict]:
    manifest_path = repo / "design/reference/derived/materialization-manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    item = next(asset for asset in manifest["assets"] if asset.get("path") == path)
    return manifest_path, manifest, item


def test_verify_checkout_accepts_complete_tracked_canonical_set(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    evidence = verify_checkout(repo)

    assert evidence["assetCount"] == 6
    assert evidence["referenceCount"] == 5
    assert evidence["mediaCount"] == 1
    assert len(evidence["commit"]) == 40
    assert all(item["trackedBlobSha1"] == item["gitBlobSha1"] for item in evidence["assets"])
    references = {
        item["path"]: item["screenId"]
        for item in evidence["assets"]
        if item["kind"] == "reference"
    }
    assert references == {
        f"design/reference/derived/{Path(contract).stem}-reference.png": screen_id
        for contract, screen_id in PROTECTED_REFERENCE_SCREEN_IDS.items()
    }


def test_verify_checkout_rejects_worktree_mutation_even_when_file_stays_tracked(tmp_path: Path) -> None:
    repo, _, media_path = build_repo(tmp_path)
    media_path.write_bytes(png_bytes((5, 4), (99, 98, 97)))

    with pytest.raises(CanonicalCheckoutError, match="materialization manifest integrity|binary integrity|tracked Git blob"):
        verify_checkout(repo)


def test_verify_checkout_rejects_self_consistent_but_noncanonical_reference(tmp_path: Path) -> None:
    repo, ref_path, _ = build_repo(tmp_path)
    replacement = png_bytes((8, 6), (70, 80, 90))
    ref_path.write_bytes(replacement)
    manifest_path, manifest, reference_record = _manifest_record(
        repo, "design/reference/derived/topics-home-reference.png"
    )
    reference_record.update(
        record(
            "reference",
            "design/reference/derived/topics-home-reference.png",
            replacement,
            (8, 6),
            screen_id="topics",
        )
    )
    manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
    git(repo, "add", str(ref_path.relative_to(repo)), str(manifest_path.relative_to(repo)))
    git(repo, "commit", "-m", "substitute reference")

    with pytest.raises(CanonicalCheckoutError, match="canonical reference contract"):
        verify_checkout(repo)


def test_verify_checkout_rejects_reference_screen_identity_mismatch(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    manifest_path, manifest, reference_record = _manifest_record(
        repo, "design/reference/derived/topics-home-reference.png"
    )
    reference_record["screenId"] = "saved"
    manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
    git(repo, "add", str(manifest_path.relative_to(repo)))
    git(repo, "commit", "-m", "mispair reference screen identity")

    with pytest.raises(CanonicalCheckoutError, match="screenId"):
        verify_checkout(repo)


def test_verify_checkout_rejects_reassigned_duplicate_reference_screen_identity(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    measurement = repo / "design/reference/measurement"
    saved_contract_path = measurement / "saved-grid.json"
    saved_contract = json.loads(saved_contract_path.read_text(encoding="utf-8"))
    saved_contract["screenId"] = "topics"
    saved_contract_path.write_text(json.dumps(saved_contract), encoding="utf-8")
    manifest_path, manifest, saved_record = _manifest_record(
        repo, "design/reference/derived/saved-grid-reference.png"
    )
    saved_record["screenId"] = "topics"
    manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
    git(repo, "add", ".")
    git(repo, "commit", "-m", "duplicate protected screen identity")

    with pytest.raises(CanonicalCheckoutError, match="protected screenId"):
        verify_checkout(repo)


def test_verify_checkout_rejects_permuted_valid_reference_screen_identities(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    measurement = repo / "design/reference/measurement"
    topics_path = measurement / "topics-home.json"
    saved_path = measurement / "saved-grid.json"
    topics = json.loads(topics_path.read_text(encoding="utf-8"))
    saved = json.loads(saved_path.read_text(encoding="utf-8"))
    topics["screenId"], saved["screenId"] = saved["screenId"], topics["screenId"]
    topics_path.write_text(json.dumps(topics), encoding="utf-8")
    saved_path.write_text(json.dumps(saved), encoding="utf-8")

    manifest_path = repo / "design/reference/derived/materialization-manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    by_path = {item["path"]: item for item in manifest["assets"]}
    by_path["design/reference/derived/topics-home-reference.png"]["screenId"] = "saved"
    by_path["design/reference/derived/saved-grid-reference.png"]["screenId"] = "topics"
    manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
    git(repo, "add", ".")
    git(repo, "commit", "-m", "permute protected canonical screen identities")

    with pytest.raises(CanonicalCheckoutError, match="protected screenId"):
        verify_checkout(repo)


def test_verify_checkout_rejects_missing_protected_reference_contract(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    missing = repo / "design/reference/measurement/saved-grid.json"
    missing.unlink()
    git(repo, "add", "-u")
    git(repo, "commit", "-m", "remove protected reference contract")

    with pytest.raises(CanonicalCheckoutError, match="required canonical reference contract is missing"):
        verify_checkout(repo)


def test_verify_checkout_rejects_unregistered_reference_like_contract(tmp_path: Path) -> None:
    repo, _, _ = build_repo(tmp_path)
    measurement = repo / "design/reference/measurement"
    source = json.loads((measurement / "topics-home.json").read_text(encoding="utf-8"))
    (measurement / "rogue-reference.json").write_text(json.dumps(source), encoding="utf-8")
    git(repo, "add", ".")
    git(repo, "commit", "-m", "add unregistered reference contract")

    with pytest.raises(CanonicalCheckoutError, match="unregistered canonical reference contract"):
        verify_checkout(repo)


def test_verify_checkout_rejects_untracked_canonical_asset(tmp_path: Path) -> None:
    repo, _, media_path = build_repo(tmp_path)
    git(repo, "rm", "--cached", str(media_path.relative_to(repo)))

    with pytest.raises(CanonicalCheckoutError, match="not tracked"):
        verify_checkout(repo)
