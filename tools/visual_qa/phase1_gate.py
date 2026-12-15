from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from typing import Any

from tools.visual_qa.canonical_identity import (
    PROTECTED_CAPTURE_PROFILE,
    protected_canonical_reference,
)
from tools.visual_qa.capture_identity import load_capture_identity
from tools.visual_qa.gate import GateThresholds, evaluate_gate
from tools.visual_qa.ui_tree import evaluate_files


_REPO_ROOT = Path(__file__).resolve().parents[2]
_REFERENCE_MANIFEST = _REPO_ROOT / "design/reference/derived/materialization-manifest.json"
_CAPTURE_PROFILE = _REPO_ROOT / "design/reference/measurement/capture-profile.json"


def _input_sha256(path: Path) -> str:
    try:
        return hashlib.sha256(path.read_bytes()).hexdigest()
    except OSError as exc:
        raise ValueError(
            f"visual-gate input changed during phase1 evaluation: {path}"
        ) from exc


def _snapshot_input_hashes(paths: dict[str, Path]) -> dict[str, str]:
    return {name: _input_sha256(path) for name, path in paths.items()}


def _require_inputs_unchanged(paths: dict[str, Path], expected: dict[str, str]) -> None:
    changed: list[str] = []
    for name, path in paths.items():
        try:
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
        except OSError:
            changed.append(name)
            continue
        if digest != expected[name]:
            changed.append(name)
    if changed:
        raise ValueError(
            "visual-gate inputs changed during phase1 evaluation: " + ", ".join(changed)
        )


def _canonical_reference_identity(declared: str) -> dict[str, str]:
    """Resolve one canonical reference against an immutable protected root.

    The checked-in materialization manifest remains independently auditable
    evidence, but it is not allowed to redefine canonical bytes or screen
    identity. Both manifest claims must agree with the immutable protected
    registry before acceptance can proceed.
    """
    protected = protected_canonical_reference(declared)
    if not _REFERENCE_MANIFEST.is_file():
        raise ValueError(
            f"canonical reference manifest is missing at {_REFERENCE_MANIFEST}; "
            "the gate must fail closed"
        )
    payload = json.loads(_REFERENCE_MANIFEST.read_text(encoding="utf-8"))
    assets = payload.get("assets")
    if not isinstance(assets, list):
        raise ValueError("canonical reference manifest assets must be a list")
    matches = [
        item
        for item in assets
        if isinstance(item, dict)
        and item.get("kind") == "reference"
        and item.get("path") == declared
    ]
    if len(matches) != 1:
        if not matches:
            raise ValueError(
                f"{declared} is not a registered canonical reference in "
                f"{_REFERENCE_MANIFEST.name}"
            )
        raise ValueError(f"canonical reference {declared} is registered more than once")

    record = matches[0]
    digest = record.get("sha256")
    if not isinstance(digest, str) or not digest:
        raise ValueError(f"canonical reference {declared} is registered with no sha256")
    screen_id = record.get("screenId")
    if not isinstance(screen_id, str) or not screen_id:
        raise ValueError(f"canonical reference {declared} is registered with no screenId")
    if digest != protected.sha256:
        raise ValueError(
            f"canonical reference {declared} manifest sha256 contradicts protected identity: "
            f"{digest} != {protected.sha256}"
        )
    if screen_id != protected.screen_id:
        raise ValueError(
            f"canonical reference {declared} manifest screenId contradicts protected identity: "
            f"{screen_id!r} != {protected.screen_id!r}"
        )
    return {"sha256": protected.sha256, "screenId": protected.screen_id}


def _require_locked_capture_profile(ui_tree: Path) -> None:
    """Refuse a UI tree captured outside the protected Robolectric profile.

    The human-readable capture-profile.json is evidence, not the acceptance root.
    It must agree with the immutable profile in canonical_identity.py for profile
    id, SDK, qualifiers and app-content dimensions. The UI-tree must then carry
    those exact output dimensions at resizeScale 1.0. Runtime dp/density evidence
    is independently checked in the capture-identity sidecar.
    """
    if not _CAPTURE_PROFILE.is_file():
        raise ValueError(
            f"capture profile is missing at {_CAPTURE_PROFILE}; the gate cannot "
            "establish which capture geometry is acceptable and must fail closed"
        )

    profile = json.loads(_CAPTURE_PROFILE.read_text(encoding="utf-8"))
    robolectric = profile.get("robolectric")
    if not isinstance(profile, dict) or not isinstance(robolectric, dict):
        raise ValueError("capture profile has no valid protected capture profile structure")

    protected = PROTECTED_CAPTURE_PROFILE
    declared = {
        "schemaVersion": profile.get("schemaVersion"),
        "profileId": profile.get("profileId"),
        "sdk": robolectric.get("sdk"),
        "qualifiers": robolectric.get("qualifiers"),
        "expectedContentWidthPx": robolectric.get("expectedContentWidthPx"),
        "expectedContentHeightPx": robolectric.get("expectedContentHeightPx"),
    }
    expected = {
        "schemaVersion": 1,
        "profileId": protected.profile_id,
        "sdk": protected.sdk,
        "qualifiers": protected.qualifiers,
        "expectedContentWidthPx": protected.content_width_px,
        "expectedContentHeightPx": protected.content_height_px,
    }
    mismatches = [field for field, value in declared.items() if value != expected[field]]
    if mismatches:
        raise ValueError(
            "capture profile contradicts protected capture profile: "
            + ", ".join(
                f"{field}={declared[field]!r} expected {expected[field]!r}"
                for field in mismatches
            )
        )

    tree_payload = json.loads(ui_tree.read_text(encoding="utf-8"))
    capture = tree_payload.get("capture")
    if not isinstance(capture, dict):
        raise ValueError(
            "Roborazzi UI tree carries no capture block; its capture profile "
            "cannot be established and geometry must fail closed"
        )
    if "imageWidth" not in capture or "imageHeight" not in capture:
        raise ValueError(
            "Roborazzi UI tree capture declares no imageWidth/imageHeight; its "
            "capture profile cannot be established and geometry must fail closed"
        )
    try:
        actual = (int(capture["imageWidth"]), int(capture["imageHeight"]))
    except (TypeError, ValueError) as exc:
        raise ValueError(
            "Roborazzi UI tree capture imageWidth/imageHeight are invalid"
        ) from exc
    locked_dimensions = (protected.content_width_px, protected.content_height_px)
    if actual != locked_dimensions:
        raise ValueError(
            f"Roborazzi UI tree was captured at {actual[0]}x{actual[1]}, which is "
            f"not the locked capture profile {locked_dimensions[0]}x{locked_dimensions[1]}; "
            "expectations are authored for the locked profile and a differently "
            "captured tree must not be silently aligned"
        )

    if "scale" not in capture:
        raise ValueError(
            "Roborazzi UI tree capture declares no scale; the rendered content "
            "cannot be distinguished from a resized image and geometry must "
            "fail closed"
        )
    try:
        scale = float(capture["scale"])
    except (TypeError, ValueError) as exc:
        raise ValueError("Roborazzi UI tree capture scale is invalid") from exc
    if scale != 1.0:
        raise ValueError(
            f"Roborazzi UI tree was recorded with resizeScale {scale}, so its "
            f"{actual[0]}x{actual[1]} image is a resized capture rather than the "
            "locked app-content box; capture-profile.json forbids stretching or "
            "auto-scaling a capture into the acceptance profile"
        )


def _require_matching_screen(reference: Path, expectations: Path) -> str:
    """Bind expectation screenId and supplied reference to protected identity."""
    payload = json.loads(expectations.read_text(encoding="utf-8"))
    screen_id = payload.get("screenId")
    if not isinstance(screen_id, str) or not screen_id:
        raise ValueError("UI-tree expectations must declare a non-empty screenId")

    declared = {
        item["measurementEvidence"]["canonicalReference"]
        for item in payload.get("uiTreeExpectations", [])
        if isinstance(item, dict)
        and isinstance(item.get("measurementEvidence"), dict)
        and item["measurementEvidence"].get("canonicalReference")
    }
    if len(declared) != 1:
        raise ValueError(
            f"UI-tree expectations declare {len(declared)} canonical references; "
            "one screen contract must name exactly one"
        )
    declared_path = next(iter(declared))
    identity = _canonical_reference_identity(declared_path)
    actual_sha = hashlib.sha256(reference.read_bytes()).hexdigest()
    if actual_sha != identity["sha256"]:
        raise ValueError(
            f"visual gate reference {reference.name} content does not match canonical "
            f"reference {declared_path}: sha256 {actual_sha} != {identity['sha256']}"
        )
    if screen_id != identity["screenId"]:
        raise ValueError(
            f"UI-tree expectation screenId {screen_id!r} does not match canonical "
            f"reference screenId {identity['screenId']!r}"
        )
    return screen_id


def evaluate_phase1_gate(
    reference: str | Path,
    actual: str | Path,
    ui_tree: str | Path,
    expectations: str | Path,
    output_dir: str | Path,
    *,
    capture_identity: str | Path | None = None,
    thresholds: GateThresholds = GateThresholds(),
) -> tuple[bool, dict[str, Any]]:
    """Run the complete fail-closed Phase-1 acceptance gate for one screen.

    Direct Python callers may omit capture_identity for diagnostic/calibration
    analysis, but such a run can never certify release acceptance. The CLI and
    workflow require the sidecar.
    """
    output_dir = Path(output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    required = {
        "reference": Path(reference),
        "actual": Path(actual),
        "uiTree": Path(ui_tree),
        "expectations": Path(expectations),
    }
    missing = [name for name, path in required.items() if not path.is_file()]
    if missing:
        raise FileNotFoundError(
            f"missing required visual-gate inputs: {', '.join(missing)}"
        )

    guarded_inputs = dict(required)
    capture_identity_path: Path | None = None
    if capture_identity is not None:
        capture_identity_path = Path(capture_identity)
        if not capture_identity_path.is_file():
            raise FileNotFoundError(
                f"missing required visual-gate input: captureIdentity "
                f"({capture_identity_path})"
            )
        guarded_inputs["captureIdentity"] = capture_identity_path

    input_hashes = _snapshot_input_hashes(guarded_inputs)
    screen_id = _require_matching_screen(
        required["reference"], required["expectations"]
    )

    _require_locked_capture_profile(required["uiTree"])

    bound_capture: dict[str, Any] | None = None
    identity_bound = False
    if capture_identity_path is not None:
        bound_capture = load_capture_identity(
            capture_identity_path,
            required["actual"],
            required["uiTree"],
            expected_screen_id=screen_id,
        )
        identity_bound = True
    _require_inputs_unchanged(guarded_inputs, input_hashes)

    raster_passed, raster_payload = evaluate_gate(
        required["reference"],
        required["actual"],
        output_dir / "raster",
        thresholds=thresholds,
    )
    _require_inputs_unchanged(guarded_inputs, input_hashes)

    geometry_passed, geometry_payload = evaluate_files(
        required["uiTree"],
        required["expectations"],
        output_dir / "ui-tree.json",
    )
    _require_inputs_unchanged(guarded_inputs, input_hashes)

    if "acceptanceGrade" not in raster_payload:
        raise ValueError(
            "raster payload carries no acceptanceGrade; the raster verdict "
            "cannot be trusted for acceptance"
        )
    acceptance_grade = bool(raster_payload["acceptanceGrade"])
    if "provenanceBlocked" not in geometry_payload:
        raise ValueError(
            "geometry payload carries no provenanceBlocked; the geometry verdict "
            "cannot be trusted for acceptance"
        )
    provenance_blocked = bool(geometry_payload["provenanceBlocked"])
    passed = (
        raster_passed
        and geometry_passed
        and acceptance_grade
        and not provenance_blocked
        and identity_bound
    )

    if provenance_blocked:
        status = "provenance_blocked"
    elif not acceptance_grade:
        status = "non_acceptance_raster"
    else:
        status = "passed" if passed else "failed"

    payload = {
        "schemaVersion": 4,
        "screenId": screen_id,
        "status": status,
        "passed": passed,
        "acceptanceGrade": acceptance_grade,
        "provenanceBlocked": provenance_blocked,
        "identityBound": identity_bound,
        "captureIdentity": bound_capture,
        "raster": raster_payload,
        "geometry": geometry_payload,
    }
    (output_dir / "phase1-gate.json").write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    return passed, payload


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=(
            "Run combined Inspira raster + reviewed-provenance + identity "
            "UI-tree parity gate"
        )
    )
    parser.add_argument("--reference", required=True)
    parser.add_argument("--actual", required=True)
    parser.add_argument("--ui-tree", required=True)
    parser.add_argument("--expectations", required=True)
    parser.add_argument("--capture-identity", required=True)
    parser.add_argument("--output-dir", required=True)
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    passed, payload = evaluate_phase1_gate(
        args.reference,
        args.actual,
        args.ui_tree,
        args.expectations,
        args.output_dir,
        capture_identity=args.capture_identity,
    )
    print(json.dumps(payload, ensure_ascii=False))
    return 0 if passed else 2


if __name__ == "__main__":
    raise SystemExit(main())
