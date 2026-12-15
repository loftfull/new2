from __future__ import annotations

import hashlib
import json
from pathlib import Path
from typing import Any

from tools.visual_qa.canonical_identity import (
    PROTECTED_CAPTURE_PROFILE,
    protected_capture_test_id,
)


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _required_string(payload: dict[str, Any], field: str) -> str:
    value = payload.get(field)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"capture identity {field} must be a non-empty string")
    return value


def _required_int(payload: dict[str, Any], field: str) -> int:
    value = payload.get(field)
    if isinstance(value, bool) or not isinstance(value, int):
        raise ValueError(f"capture identity {field} must be an integer")
    return value


def _require_runtime_profile(payload: dict[str, Any]) -> dict[str, int | str]:
    profile_id = _required_string(payload, "profileId")
    sdk = _required_int(payload, "sdk")
    width_dp = _required_int(payload, "widthDp")
    height_dp = _required_int(payload, "heightDp")
    density_dpi = _required_int(payload, "densityDpi")
    runtime_qualifiers = _required_string(payload, "runtimeQualifiers")

    expected = PROTECTED_CAPTURE_PROFILE
    checks = (
        ("profileId", profile_id, expected.profile_id),
        ("sdk", sdk, expected.sdk),
        ("widthDp", width_dp, expected.width_dp),
        ("heightDp", height_dp, expected.height_dp),
        ("densityDpi", density_dpi, expected.density_dpi),
    )
    for field, actual, wanted in checks:
        if actual != wanted:
            raise ValueError(
                f"capture identity {field} {actual!r} does not match protected "
                f"capture profile value {wanted!r}"
            )

    required_qualifiers = set(expected.qualifiers.split("-"))
    observed_qualifiers = set(runtime_qualifiers.split("-"))
    missing_qualifiers = sorted(required_qualifiers - observed_qualifiers)
    if missing_qualifiers:
        raise ValueError(
            "capture identity runtimeQualifiers does not contain the protected "
            f"qualifier components: {', '.join(missing_qualifiers)}"
        )

    if width_dp * density_dpi != expected.content_width_px * 160:
        raise ValueError("capture identity widthDp/densityDpi does not derive protected width")
    if height_dp * density_dpi != expected.content_height_px * 160:
        raise ValueError("capture identity heightDp/densityDpi does not derive protected height")

    return {
        "profileId": profile_id,
        "sdk": sdk,
        "widthDp": width_dp,
        "heightDp": height_dp,
        "densityDpi": density_dpi,
        "runtimeQualifiers": runtime_qualifiers,
    }


def _resolve_bound_file(sidecar: Path, raw: str, supplied: Path, field: str) -> None:
    if raw in {".", ".."} or "/" in raw or "\\" in raw:
        raise ValueError(f"capture identity {field} must be an adjacent file basename")
    resolved = (sidecar.parent / raw).resolve()
    if resolved != supplied.resolve():
        raise ValueError(
            f"capture identity {field} resolves to {resolved}, not supplied {supplied.resolve()}"
        )


def load_capture_identity(
    sidecar: str | Path,
    actual: str | Path,
    ui_tree: str | Path,
    *,
    expected_screen_id: str,
) -> dict[str, Any]:
    sidecar = Path(sidecar)
    actual = Path(actual)
    ui_tree = Path(ui_tree)
    try:
        payload = json.loads(sidecar.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise ValueError(f"capture identity sidecar is unreadable: {sidecar}") from exc
    if not isinstance(payload, dict) or payload.get("schemaVersion") != 1:
        raise ValueError("capture identity schemaVersion must be 1")

    screen_id = _required_string(payload, "screenId")
    if screen_id != expected_screen_id:
        raise ValueError(
            f"capture identity screenId {screen_id!r} does not match expected {expected_screen_id!r}"
        )

    runtime_profile = _require_runtime_profile(payload)

    capture_test_id = _required_string(payload, "captureTestId")
    expected_test_id = protected_capture_test_id(expected_screen_id)
    if capture_test_id != expected_test_id:
        raise ValueError(
            f"capture identity captureTestId {capture_test_id!r} does not match protected test {expected_test_id!r}"
        )

    actual_path = _required_string(payload, "actualPath")
    ui_tree_path = _required_string(payload, "uiTreePath")
    _resolve_bound_file(sidecar, actual_path, actual, "actualPath")
    _resolve_bound_file(sidecar, ui_tree_path, ui_tree, "uiTreePath")

    expected_actual_sha = _required_string(payload, "actualSha256")
    expected_tree_sha = _required_string(payload, "uiTreeSha256")
    actual_sha = _sha256(actual)
    tree_sha = _sha256(ui_tree)
    if actual_sha != expected_actual_sha:
        raise ValueError(
            f"capture identity actualSha256 {expected_actual_sha} does not match supplied ACTUAL {actual_sha}"
        )
    if tree_sha != expected_tree_sha:
        raise ValueError(
            f"capture identity uiTreeSha256 {expected_tree_sha} does not match supplied UI tree {tree_sha}"
        )

    return {
        "schemaVersion": 1,
        "screenId": screen_id,
        **runtime_profile,
        "actualPath": actual_path,
        "actualSha256": actual_sha,
        "uiTreePath": ui_tree_path,
        "uiTreeSha256": tree_sha,
        "captureTestId": capture_test_id,
    }
