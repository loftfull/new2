from __future__ import annotations

from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path
import zipfile

from PIL import Image
import pytest

import tools.visual_qa.promote_canonical_handoff as promoter_module
from tools.visual_qa.promote_canonical_handoff import promote_handoff, verify_handoff_archive


def _png_bytes(size=(8, 9), color=(70, 90, 120)) -> bytes:
    image = Image.new("RGB", size, color)
    out = BytesIO()
    image.save(out, format="PNG", optimize=True)
    return out.getvalue()


def _record(path: str, data: bytes, *, kind: str | None = None) -> dict:
    with Image.open(BytesIO(data)) as image:
        width, height = image.size
    return {
        "kind": kind or ("media" if path.startswith("app/") else "reference"),
        "path": path,
        "byteLength": len(data),
        "sha256": sha256(data).hexdigest(),
        "gitBlobSha1": sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest(),
        "widthPx": width,
        "heightPx": height,
    }


def _handoff(
    tmp_path: Path,
    *,
    tamper: bool = False,
    unsafe_path: str | None = None,
    fake_reference: bool = False,
    media_kind: str = "media",
    omit_media: bool = False,
) -> Path:
    ref = _png_bytes((16, 16), (9, 9, 9) if fake_reference else (1, 2, 3))
    media = _png_bytes((8, 9), (4, 5, 6))
    ref_path = unsafe_path or "design/reference/derived/topics-home-reference.png"
    records = [_record(ref_path, ref)]
    if not omit_media:
        records.append(
            _record(
                "app/src/main/res/drawable-nodpi/home_workspace.png",
                media,
                kind=media_kind,
            )
        )
    manifest = {"schemaVersion": 1, "assets": records}
    archive = tmp_path / "handoff.zip"
    with zipfile.ZipFile(archive, "w") as zf:
        zf.writestr("design/reference/derived/materialization-manifest.json", json.dumps(manifest))
        zf.writestr(ref_path, ref)
        if not omit_media:
            zf.writestr(
                "app/src/main/res/drawable-nodpi/home_workspace.png",
                media + (b"tamper" if tamper else b""),
            )
        # The real canonical handoff package contains this documentation sidecar.
        # It is allowed input metadata only and must never be promoted into app resources.
        zf.writestr("CANONICAL_ASSET_HANDOFF.md", "instructions")
    return archive


def _write_canonical_contracts(repo: Path, *, bad_media_git_blob: bool = False) -> None:
    reference = _png_bytes((16, 16), (1, 2, 3))
    media = _png_bytes((8, 9), (4, 5, 6))
    media_record = _record(
        "app/src/main/res/drawable-nodpi/home_workspace.png", media
    )
    measurement = repo / "design/reference/measurement"
    measurement.mkdir(parents=True, exist_ok=True)

    (measurement / "topics-home.json").write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": "topics",
                "derivedReferenceSha256": sha256(reference).hexdigest(),
                "crop": {"xPx": 0, "yPx": 0, "widthPx": 16, "heightPx": 16},
            }
        ),
        encoding="utf-8",
    )
    (measurement / "media-binary-integrity.json").write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "assets": [
                    {
                        "surface": "home",
                        "materialId": "workspace",
                        "resourceName": "home_workspace",
                        "fileName": "home_workspace.png",
                        "byteLength": media_record["byteLength"],
                        "sha256": media_record["sha256"],
                        "gitBlobSha1": (
                            "0" * 40
                            if bad_media_git_blob
                            else media_record["gitBlobSha1"]
                        ),
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def test_valid_handoff_promotes_exact_bytes_and_manifest(tmp_path: Path):
    archive = _handoff(tmp_path)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)
    archive_sha = sha256(archive.read_bytes()).hexdigest()

    manifest = promote_handoff(archive, repo, expected_zip_sha256=archive_sha)

    assert len(manifest["assets"]) == 2
    for record in manifest["assets"]:
        data = (repo / record["path"]).read_bytes()
        assert len(data) == record["byteLength"]
        assert sha256(data).hexdigest() == record["sha256"]
        assert _record(record["path"], data)["gitBlobSha1"] == record["gitBlobSha1"]
    assert (repo / "design/reference/derived/materialization-manifest.json").exists()
    assert not (repo / "CANONICAL_ASSET_HANDOFF.md").exists()


def test_tampered_asset_fails_before_any_repo_publication(tmp_path: Path):
    archive = _handoff(tmp_path, tamper=True)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)

    with pytest.raises(ValueError, match="byte length mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_locked_media_triple_mismatch_is_rejected_before_publication(tmp_path: Path):
    archive = _handoff(tmp_path)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo, bad_media_git_blob=True)

    with pytest.raises(ValueError, match="locked media integrity mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_self_consistent_noncanonical_reference_is_rejected(tmp_path: Path):
    archive = _handoff(tmp_path, fake_reference=True)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)

    with pytest.raises(ValueError, match="canonical reference contract mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_kind_cannot_bypass_locked_media_contract(tmp_path: Path):
    archive = _handoff(tmp_path, media_kind="reference")
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)

    with pytest.raises(ValueError, match="canonical asset kind mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_incomplete_canonical_handoff_is_rejected(tmp_path: Path):
    archive = _handoff(tmp_path, omit_media=True)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)

    with pytest.raises(ValueError, match="canonical handoff asset set mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_post_persistence_corruption_is_detected_and_rolled_back(tmp_path: Path, monkeypatch):
    archive = _handoff(tmp_path)
    repo = tmp_path / "repo"
    _write_canonical_contracts(repo)
    real_copyfile = promoter_module.shutil.copyfile

    def corrupting_copyfile(src, dst):
        result = real_copyfile(src, dst)
        if str(dst).endswith(".png"):
            Path(dst).write_bytes(b"corrupt-after-copy")
        return result

    monkeypatch.setattr(promoter_module.shutil, "copyfile", corrupting_copyfile)

    with pytest.raises(ValueError, match="post-persistence integrity mismatch"):
        promote_handoff(archive, repo)

    assert not (repo / "design/reference/derived").exists()
    assert not (repo / "app/src/main/res").exists()


def test_archive_sha_mismatch_is_rejected(tmp_path: Path):
    archive = _handoff(tmp_path)
    with pytest.raises(ValueError, match="archive SHA-256 mismatch"):
        verify_handoff_archive(archive, expected_zip_sha256="0" * 64)


def test_path_traversal_is_rejected(tmp_path: Path):
    archive = _handoff(tmp_path, unsafe_path="../outside.png")
    with pytest.raises(ValueError, match="unsafe handoff asset path"):
        verify_handoff_archive(archive)
