from __future__ import annotations

import hashlib
import json
from pathlib import Path
from types import SimpleNamespace

import numpy as np
from PIL import Image
import pytest

from tools.visual_qa import phase1_gate


HOME_CAPTURE_TEST = "com.inspira.app.CanonicalHomeActualCaptureTest#captureCanonicalHomeActual"
LOCKED_PROFILE = {
    "profileId": "canonical-phone-xhdpi-v2",
    "sdk": 35,
    "widthDp": 384,
    "heightDp": 740,
    "densityDpi": 320,
    "runtimeQualifiers": "en-rUS-w384dp-h740dp-xhdpi-v35",
}


def _png(path: Path, value: int = 255) -> None:
    Image.fromarray(np.full((40, 40, 3), value, dtype=np.uint8), "RGB").save(path)


def _tree(path: Path) -> None:
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "capture": {"imageWidth": 768, "imageHeight": 1480, "scale": 1.0},
                "root": {
                    "type": "view",
                    "bounds": [0, 0, 768, 1480],
                    "children": [
                        {
                            "type": "compose",
                            "properties": {"ContentDescription": "Темы"},
                            "bounds": [0, 30, 10, 40],
                        }
                    ],
                },
            }
        ),
        encoding="utf-8",
    )


def _expect(path: Path, *, screen_id: str | None = "topics") -> None:
    payload = {
        "schemaVersion": 2,
        "uiTreeExpectations": [
            {
                "id": "topics-nav",
                "selector": {"ContentDescription": "Темы"},
                "expectedBounds": [0, 30, 10, 40],
                "tolerancePx": 4,
                "boundKind": "layout",
                "measurementEvidence": {
                    "sourceType": "canonical-layout-boundary",
                    "canonicalReference": "ref.png",
                    "measurementPath": "synthetic#topics-nav",
                    "method": "synthetic independently bound layout fixture",
                    "implementationIndependent": True,
                    "authorityScope": "screen-specific",
                },
            }
        ],
    }
    if screen_id is not None:
        payload["screenId"] = screen_id
    path.write_text(json.dumps(payload), encoding="utf-8")


def _register_reference(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
    reference: Path,
    *,
    screen_id: str = "topics",
) -> None:
    digest = hashlib.sha256(reference.read_bytes()).hexdigest()
    manifest = tmp_path / "materialization-manifest.json"
    manifest.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "assets": [
                    {
                        "kind": "reference",
                        "path": "ref.png",
                        "screenId": screen_id,
                        "sha256": digest,
                    }
                ],
            }
        ),
        encoding="utf-8",
    )
    monkeypatch.setattr(phase1_gate, "_REFERENCE_MANIFEST", manifest)
    monkeypatch.setattr(
        phase1_gate,
        "protected_canonical_reference",
        lambda declared: SimpleNamespace(
            contract_name="synthetic.json", screen_id=screen_id, sha256=digest
        )
        if declared == "ref.png"
        else (_ for _ in ()).throw(
            ValueError(f"{declared} is not a registered canonical reference")
        ),
    )


def _capture_identity(
    path: Path,
    actual: Path,
    tree: Path,
    *,
    screen_id: str = "topics",
    actual_path: str | None = None,
    ui_tree_path: str | None = None,
    capture_test_id: str = HOME_CAPTURE_TEST,
    profile_overrides: dict | None = None,
) -> None:
    profile = {**LOCKED_PROFILE, **(profile_overrides or {})}
    path.write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "screenId": screen_id,
                **profile,
                "actualPath": actual_path or actual.name,
                "actualSha256": hashlib.sha256(actual.read_bytes()).hexdigest(),
                "uiTreePath": ui_tree_path or tree.name,
                "uiTreeSha256": hashlib.sha256(tree.read_bytes()).hexdigest(),
                "captureTestId": capture_test_id,
            }
        ),
        encoding="utf-8",
    )


def _fixture(monkeypatch: pytest.MonkeyPatch, tmp_path: Path):
    reference = tmp_path / "ref.png"
    actual = tmp_path / "act.png"
    tree = tmp_path / "tree.json"
    expectations = tmp_path / "expectations.json"
    capture_identity = tmp_path / "capture.json"
    _png(reference)
    _png(actual)
    _tree(tree)
    _expect(expectations)
    _register_reference(monkeypatch, tmp_path, reference)
    _capture_identity(capture_identity, actual, tree)
    return reference, actual, tree, expectations, capture_identity


def _run(paths, tmp_path: Path):
    reference, actual, tree, expectations, capture_identity = paths
    return phase1_gate.evaluate_phase1_gate(
        reference,
        actual,
        tree,
        expectations,
        tmp_path / "out",
        capture_identity=capture_identity,
    )


def test_correctly_bound_reference_actual_tree_and_expectations_can_pass(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
):
    passed, payload = _run(_fixture(monkeypatch, tmp_path), tmp_path)
    assert passed is True
    assert payload["screenId"] == "topics"
    assert payload["identityBound"] is True
    assert payload["captureIdentity"]["screenId"] == "topics"
    for field, expected in LOCKED_PROFILE.items():
        assert payload["captureIdentity"][field] == expected


def test_missing_capture_identity_remains_diagnostic_but_cannot_certify(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
):
    reference, actual, tree, expectations, _identity = _fixture(monkeypatch, tmp_path)
    passed, payload = phase1_gate.evaluate_phase1_gate(
        reference, actual, tree, expectations, tmp_path / "out-unbound"
    )
    assert passed is False
    assert payload["status"] == "failed"
    assert payload["identityBound"] is False
    assert payload["captureIdentity"] is None
    assert payload["raster"]["passed"] is True
    assert payload["geometry"]["passed"] is True


def test_swapped_capture_screen_id_fails_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path):
    paths = list(_fixture(monkeypatch, tmp_path))
    _capture_identity(paths[4], paths[1], paths[2], screen_id="saved")
    with pytest.raises(ValueError, match="screenId"):
        _run(tuple(paths), tmp_path)


def test_capture_sidecar_path_must_resolve_to_supplied_actual_and_tree(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
):
    paths = list(_fixture(monkeypatch, tmp_path))
    other = tmp_path / "other.png"
    _png(other)
    _capture_identity(paths[4], paths[1], paths[2], actual_path=other.name)
    with pytest.raises(ValueError, match="actualPath"):
        _run(tuple(paths), tmp_path)


def test_capture_sidecar_hash_binds_exact_actual_bytes(monkeypatch: pytest.MonkeyPatch, tmp_path: Path):
    paths = list(_fixture(monkeypatch, tmp_path))
    _png(paths[1], value=254)
    with pytest.raises(ValueError, match="actualSha256"):
        _run(tuple(paths), tmp_path)


@pytest.mark.parametrize(
    ("field", "wrong"),
    [
        ("profileId", "canonical-phone-mdpi-v1"),
        ("sdk", 34),
        ("widthDp", 360),
        ("heightDp", 800),
        ("densityDpi", 160),
        ("runtimeQualifiers", "en-rUS-w384dp-h740dp-mdpi-v35"),
    ],
)
def test_capture_sidecar_runtime_profile_must_match_the_protected_profile(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
    field: str,
    wrong,
):
    paths = list(_fixture(monkeypatch, tmp_path))
    _capture_identity(paths[4], paths[1], paths[2], profile_overrides={field: wrong})
    with pytest.raises(ValueError, match=field):
        _run(tuple(paths), tmp_path)


def test_missing_expectation_screen_id_fails_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path):
    paths = list(_fixture(monkeypatch, tmp_path))
    _expect(paths[3], screen_id=None)
    with pytest.raises(ValueError, match="screenId"):
        _run(tuple(paths), tmp_path)


def test_reference_manifest_screen_id_must_match_expectation(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
):
    paths = list(_fixture(monkeypatch, tmp_path))
    _register_reference(monkeypatch, tmp_path, paths[0], screen_id="saved")
    with pytest.raises(ValueError, match="screenId"):
        _run(tuple(paths), tmp_path)


def test_missing_capture_test_id_fails_closed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path):
    paths = list(_fixture(monkeypatch, tmp_path))
    payload = json.loads(paths[4].read_text(encoding="utf-8"))
    payload.pop("captureTestId")
    paths[4].write_text(json.dumps(payload), encoding="utf-8")
    with pytest.raises(ValueError, match="captureTestId"):
        _run(tuple(paths), tmp_path)


def test_bound_inputs_cannot_change_after_identity_validation(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
):
    paths = list(_fixture(monkeypatch, tmp_path))
    reference, actual, tree, _expectations, identity = paths
    _png(actual, value=254)
    _capture_identity(identity, actual, tree)
    original_evaluate_gate = phase1_gate.evaluate_gate

    def mutate_actual_then_score(reference_path, actual_path, output_dir, *, thresholds):
        Path(actual_path).write_bytes(Path(reference_path).read_bytes())
        return original_evaluate_gate(reference_path, actual_path, output_dir, thresholds=thresholds)

    monkeypatch.setattr(phase1_gate, "evaluate_gate", mutate_actual_then_score)

    with pytest.raises(ValueError, match="changed during phase1 evaluation"):
        _run(tuple(paths), tmp_path)
