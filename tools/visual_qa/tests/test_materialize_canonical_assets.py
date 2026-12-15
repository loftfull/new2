from __future__ import annotations

from hashlib import sha1, sha256
from io import BytesIO
import json
from pathlib import Path
import zipfile

from PIL import Image
import pytest

import tools.visual_qa.materialize_canonical_assets as materializer_module
from tools.visual_qa.materialize_canonical_assets import materialize_canonical_assets


SCREEN_CONTRACT = "topics-home.json"


def _png_bytes(size=(24, 24), color=(30, 90, 150)) -> bytes:
    image = Image.new("RGB", size, color)
    out = BytesIO()
    image.save(out, format="PNG", optimize=True)
    return out.getvalue()


def _derived_bytes(source: bytes, box: tuple[int, int, int, int]) -> bytes:
    with Image.open(BytesIO(source)) as image:
        crop = image.convert("RGB").crop(box)
        out = BytesIO()
        crop.save(out, format="PNG", optimize=True)
        return out.getvalue()


def _git_blob_sha(data: bytes) -> str:
    return sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()


def _fixture_repo(
    tmp_path: Path,
    *,
    bad_media_hash: bool = False,
    bad_integrity_git_blob: bool = False,
):
    source = _png_bytes()
    archive = tmp_path / "canonical.zip"
    with zipfile.ZipFile(archive, "w") as zf:
        zf.writestr("ref.png", source)

    measurement = tmp_path / "repo/design/reference/measurement"
    measurement.mkdir(parents=True)

    reference = _derived_bytes(source, (2, 3, 18, 19))
    screen = {
        "schemaVersion": 2,
        "screenId": "topics",
        "source": {
            "fileName": "ref.png",
            "sha256": sha256(source).hexdigest(),
            "widthPx": 24,
            "heightPx": 24,
        },
        "derivedReferenceSha256": sha256(reference).hexdigest(),
        "crop": {"xPx": 2, "yPx": 3, "widthPx": 16, "heightPx": 16},
    }
    (measurement / SCREEN_CONTRACT).write_text(json.dumps(screen), encoding="utf-8")

    app = _derived_bytes(source, (1, 1, 21, 21))
    media = _derived_bytes(app, (4, 5, 12, 14))
    media_sha = sha256(media).hexdigest()
    if bad_media_hash:
        media_sha = "0" * 64
    media_contract = {
        "schemaVersion": 1,
        "screenId": "fixture",
        "sourceReference": {
            "fileName": "ref.png",
            "sha256": sha256(source).hexdigest(),
            "appCrop": {"xPx": 1, "yPx": 1, "widthPx": 20, "heightPx": 20},
        },
        "slices": [{
            "materialId": "example",
            "resourceName": "fixture_media",
            "xPx": 4,
            "yPx": 5,
            "widthPx": 8,
            "heightPx": 9,
            "derivedPngSha256": media_sha,
        }],
    }
    (measurement / "fixture-media.json").write_text(json.dumps(media_contract), encoding="utf-8")

    integrity = {
        "schemaVersion": 1,
        "assets": [{
            "surface": "fixture",
            "materialId": "example",
            "resourceName": "fixture_media",
            "fileName": "fixture_media.png",
            "byteLength": len(media),
            "sha256": sha256(media).hexdigest(),
            "gitBlobSha1": (
                "0" * 40 if bad_integrity_git_blob else _git_blob_sha(media)
            ),
        }],
    }
    (measurement / "media-binary-integrity.json").write_text(
        json.dumps(integrity), encoding="utf-8"
    )
    return archive, tmp_path / "repo", reference, media


def test_materializes_verified_reference_and_media_with_integrity_manifest(tmp_path: Path):
    archive, repo, expected_reference, expected_media = _fixture_repo(tmp_path)

    manifest = materialize_canonical_assets(
        archive,
        repo,
        screen_contract_names=[SCREEN_CONTRACT],
        media_contract_names=["fixture-media.json"],
    )

    ref_path = repo / "design/reference/derived/topics-home-reference.png"
    media_path = repo / "app/src/main/res/drawable-nodpi/fixture_media.png"

    assert ref_path.read_bytes() == expected_reference
    assert media_path.read_bytes() == expected_media
    assert manifest["schemaVersion"] == 1
    assert {item["kind"] for item in manifest["assets"]} == {"reference", "media"}

    by_kind = {item["kind"]: item for item in manifest["assets"]}
    assert by_kind["reference"]["screenId"] == "topics"
    assert by_kind["reference"]["sha256"] == sha256(expected_reference).hexdigest()
    assert by_kind["reference"]["gitBlobSha1"] == _git_blob_sha(expected_reference)
    assert by_kind["media"]["sha256"] == sha256(expected_media).hexdigest()
    assert by_kind["media"]["gitBlobSha1"] == _git_blob_sha(expected_media)

    on_disk_manifest = json.loads(
        (repo / "design/reference/derived/materialization-manifest.json").read_text(encoding="utf-8")
    )
    assert on_disk_manifest == manifest


def test_bad_contract_fails_before_publishing_any_binary(tmp_path: Path):
    archive, repo, _, _ = _fixture_repo(tmp_path, bad_media_hash=True)

    with pytest.raises(ValueError, match="derived media hash mismatch"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT],
            media_contract_names=["fixture-media.json"],
        )

    assert not (repo / "design/reference/derived/topics-home-reference.png").exists()
    assert not (repo / "app/src/main/res/drawable-nodpi/fixture_media.png").exists()
    assert not (repo / "design/reference/derived/materialization-manifest.json").exists()


def test_locked_media_triple_mismatch_fails_before_publishing_any_binary(tmp_path: Path):
    archive, repo, _, _ = _fixture_repo(tmp_path, bad_integrity_git_blob=True)

    with pytest.raises(ValueError, match="locked media integrity mismatch"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT],
            media_contract_names=["fixture-media.json"],
        )

    assert not (repo / "design/reference/derived/topics-home-reference.png").exists()
    assert not (repo / "app/src/main/res/drawable-nodpi/fixture_media.png").exists()
    assert not (repo / "design/reference/derived/materialization-manifest.json").exists()


def test_post_persistence_corruption_is_detected_and_rolled_back(tmp_path: Path, monkeypatch):
    archive, repo, _, _ = _fixture_repo(tmp_path)
    real_copyfile = materializer_module.shutil.copyfile

    def corrupting_copyfile(src, dst):
        result = real_copyfile(src, dst)
        if str(dst).endswith(".png"):
            Path(dst).write_bytes(b"corrupt-after-copy")
        return result

    monkeypatch.setattr(materializer_module.shutil, "copyfile", corrupting_copyfile)

    with pytest.raises(ValueError, match="post-persistence integrity mismatch"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT],
            media_contract_names=["fixture-media.json"],
        )

    assert not (repo / "design/reference/derived/topics-home-reference.png").exists()
    assert not (repo / "app/src/main/res/drawable-nodpi/fixture_media.png").exists()
    assert not (repo / "design/reference/derived/materialization-manifest.json").exists()


def test_duplicate_source_basename_in_archive_is_rejected(tmp_path: Path):
    archive, repo, _, _ = _fixture_repo(tmp_path)
    source = _png_bytes()
    with zipfile.ZipFile(archive, "a") as zf:
        zf.writestr("nested/ref.png", source)

    with pytest.raises(ValueError, match="expected exactly one"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT],
            media_contract_names=[],
        )


def test_duplicate_reference_screen_identity_fails_before_publishing_any_binary(tmp_path: Path):
    archive, repo, _, _ = _fixture_repo(tmp_path)

    with pytest.raises(ValueError, match="duplicate canonical reference screenId"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT, SCREEN_CONTRACT],
            media_contract_names=[],
        )

    assert not (repo / "design/reference/derived/topics-home-reference.png").exists()
    assert not (repo / "design/reference/derived/materialization-manifest.json").exists()


def test_permuted_valid_reference_screen_identity_fails_before_publishing(tmp_path: Path):
    archive, repo, _, _ = _fixture_repo(tmp_path)
    measurement = repo / "design/reference/measurement"
    topics = json.loads((measurement / SCREEN_CONTRACT).read_text(encoding="utf-8"))
    saved = dict(topics)
    topics["screenId"] = "saved"
    saved["screenId"] = "topics"
    (measurement / SCREEN_CONTRACT).write_text(json.dumps(topics), encoding="utf-8")
    (measurement / "saved-grid.json").write_text(json.dumps(saved), encoding="utf-8")

    with pytest.raises(ValueError, match="protected screenId"):
        materialize_canonical_assets(
            archive,
            repo,
            screen_contract_names=[SCREEN_CONTRACT, "saved-grid.json"],
            media_contract_names=[],
        )

    assert not (repo / "design/reference/derived/topics-home-reference.png").exists()
    assert not (repo / "design/reference/derived/saved-grid-reference.png").exists()
    assert not (repo / "design/reference/derived/materialization-manifest.json").exists()
