from __future__ import annotations

import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image
import pytest

from tools.visual_qa import phase1_gate
from tools.visual_qa.canonical_identity import (
    PROTECTED_CANONICAL_REFERENCES,
    PROTECTED_CAPTURE_PROFILE,
)


ROOT = Path(__file__).resolve().parents[3]
CANONICAL = "design/reference/derived/material-detail-reference.png"
REFERENCE = ROOT / CANONICAL


def _expectations(path: Path, *, screen_id: str = "material-detail") -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 2,
                "screenId": screen_id,
                "uiTreeExpectations": [
                    {
                        "id": "detail-hero",
                        "selector": {"testTag": "detail-hero"},
                        "expectedBounds": [28, 93, 744, 475],
                        "tolerancePx": 4,
                        "boundKind": "layout",
                        "measurementEvidence": {
                            "sourceType": "exact-canonical-media-frame",
                            "canonicalReference": CANONICAL,
                            "measurementPath": "synthetic#detail-hero",
                            "method": "protected identity root adversarial fixture",
                            "implementationIndependent": True,
                            "authorityScope": "screen-specific",
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def _manifest(path: Path, *, digest: str, screen_id: str) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "assets": [
                    {
                        "kind": "reference",
                        "path": CANONICAL,
                        "screenId": screen_id,
                        "sha256": digest,
                    }
                ],
            }
        ),
        encoding="utf-8",
    )


def test_all_checked_in_references_match_independent_protected_hashes() -> None:
    assert len(PROTECTED_CANONICAL_REFERENCES) == 5
    for relative, protected in PROTECTED_CANONICAL_REFERENCES.items():
        reference = ROOT / relative
        assert reference.is_file(), relative
        assert hashlib.sha256(reference.read_bytes()).hexdigest() == protected.sha256, relative


def test_capture_profile_matches_independent_protected_profile() -> None:
    profile = json.loads(
        (ROOT / "design/reference/measurement/capture-profile.json").read_text(
            encoding="utf-8"
        )
    )
    robolectric = profile["robolectric"]
    assert profile["profileId"] == PROTECTED_CAPTURE_PROFILE.profile_id
    assert robolectric["sdk"] == PROTECTED_CAPTURE_PROFILE.sdk
    assert robolectric["qualifiers"] == PROTECTED_CAPTURE_PROFILE.qualifiers
    assert robolectric["expectedContentWidthPx"] == PROTECTED_CAPTURE_PROFILE.content_width_px
    assert robolectric["expectedContentHeightPx"] == PROTECTED_CAPTURE_PROFILE.content_height_px
    assert PROTECTED_CAPTURE_PROFILE.width_dp == 384
    assert PROTECTED_CAPTURE_PROFILE.height_dp == 740
    assert PROTECTED_CAPTURE_PROFILE.density_dpi == 320


@pytest.mark.parametrize(
    ("field", "wrong"),
    [
        ("profileId", "other-profile"),
        ("sdk", 34),
        ("qualifiers", "w360dp-h800dp-xhdpi"),
        ("expectedContentWidthPx", 360),
        ("expectedContentHeightPx", 640),
    ],
)
def test_capture_profile_json_cannot_self_consistently_redefine_protected_profile(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
    field: str,
    wrong,
) -> None:
    forged_profile = {
        "schemaVersion": 1,
        "profileId": PROTECTED_CAPTURE_PROFILE.profile_id,
        "robolectric": {
            "sdk": PROTECTED_CAPTURE_PROFILE.sdk,
            "qualifiers": PROTECTED_CAPTURE_PROFILE.qualifiers,
            "expectedContentWidthPx": PROTECTED_CAPTURE_PROFILE.content_width_px,
            "expectedContentHeightPx": PROTECTED_CAPTURE_PROFILE.content_height_px,
        },
    }
    target = forged_profile if field == "profileId" else forged_profile["robolectric"]
    target[field] = wrong
    forged_profile_path = tmp_path / "capture-profile.json"
    forged_profile_path.write_text(json.dumps(forged_profile), encoding="utf-8")

    forged_tree = tmp_path / "tree.json"
    forged_tree.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": {
                    "imageWidth": PROTECTED_CAPTURE_PROFILE.content_width_px,
                    "imageHeight": PROTECTED_CAPTURE_PROFILE.content_height_px,
                    "scale": 1.0,
                },
                "root": {
                    "type": "screen",
                    "bounds": [
                        0,
                        0,
                        PROTECTED_CAPTURE_PROFILE.content_width_px,
                        PROTECTED_CAPTURE_PROFILE.content_height_px,
                    ],
                    "children": [],
                },
            }
        ),
        encoding="utf-8",
    )
    monkeypatch.setattr(phase1_gate, "_CAPTURE_PROFILE", forged_profile_path)

    with pytest.raises(ValueError, match="protected capture profile"):
        phase1_gate._require_locked_capture_profile(forged_tree)


def test_manifest_and_expectation_cannot_self_consistently_rename_screen(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    expectations = tmp_path / "expectations.json"
    manifest = tmp_path / "manifest.json"
    _expectations(expectations, screen_id="saved")
    _manifest(
        manifest,
        digest=hashlib.sha256(REFERENCE.read_bytes()).hexdigest(),
        screen_id="saved",
    )
    monkeypatch.setattr(phase1_gate, "_REFERENCE_MANIFEST", manifest)

    with pytest.raises(ValueError, match="manifest screenId contradicts protected identity"):
        phase1_gate._require_matching_screen(REFERENCE, expectations)


def test_manifest_sha_cannot_self_consistently_authorize_substituted_reference(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    substitute = tmp_path / "substitute.png"
    Image.fromarray(np.full((40, 40, 3), 77, dtype=np.uint8), "RGB").save(substitute)
    expectations = tmp_path / "expectations.json"
    manifest = tmp_path / "manifest.json"
    _expectations(expectations)
    _manifest(
        manifest,
        digest=hashlib.sha256(substitute.read_bytes()).hexdigest(),
        screen_id="material-detail",
    )
    monkeypatch.setattr(phase1_gate, "_REFERENCE_MANIFEST", manifest)

    with pytest.raises(ValueError, match="manifest sha256 contradicts protected identity"):
        phase1_gate._require_matching_screen(substitute, expectations)
