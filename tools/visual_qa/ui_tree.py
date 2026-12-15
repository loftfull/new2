from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import json
import math
from pathlib import Path
from typing import Any, Iterable


_ALLOWED_BOUND_KINDS = {"layout", "diagnostic"}
_ALLOWED_SOURCE_TYPES = {
    "canonical-layout-boundary",
    "exact-canonical-media-frame",
    "canonical-diagnostic-region",
}
_LAYOUT_SOURCE_TYPES = {"canonical-layout-boundary", "exact-canonical-media-frame"}
_ALLOWED_AUTHORITY_SCOPES = {"screen-specific", "shared-cross-screen"}
_REQUIRED_MEASUREMENT_FIELDS = {
    "sourceType",
    "canonicalReference",
    "measurementPath",
    "method",
    "implementationIndependent",
}
_MAX_TOLERANCE_PX = 4
_ROBORAZZI_UI_TREE_SCHEMA_VERSION = 1
_NOT_RENDERED_VISIBILITY = {"invisible", "gone"}


@dataclass(frozen=True)
class UiBoundsEvidence:
    expectation_id: str
    selector: dict[str, str]
    expected_bounds: tuple[int, int, int, int]
    actual_bounds: tuple[int, int, int, int] | None
    deltas: tuple[int, int, int, int] | None
    tolerance_px: int
    bound_kind: str
    visibility: str | None
    authoritative: bool
    authority_scope: str | None
    measurement_evidence: dict[str, Any] | None
    passed: bool


def _walk(node: dict[str, Any]) -> Iterable[dict[str, Any]]:
    yield node
    for child in node.get("children", []):
        yield from _walk(child)


def _property_matches(node: dict[str, Any], key: str, value: str) -> bool:
    if key == "testTag":
        candidate = node.get("testTag")
    else:
        candidate = node.get("properties", {}).get(key)
    if isinstance(candidate, list):
        return value in [str(item) for item in candidate]
    return str(candidate) == value if candidate is not None else False


def _node_visibility(node: dict[str, Any]) -> str | None:
    """Return Roborazzi's non-rendered marker, or None for normal visible nodes.

    Roborazzi 1.74.0 omits the key for visible nodes and emits only
    ``invisible`` or ``gone`` for nodes that are not rendered. Anything else is
    unsupported schema drift and must fail closed.
    """
    if "visibility" not in node:
        return None
    value = node["visibility"]
    if not isinstance(value, str) or value not in _NOT_RENDERED_VISIBILITY:
        raise ValueError(
            f"Roborazzi UI-tree node declares unrecognised visibility {value!r}; "
            "1.74.0 emits only 'invisible' or 'gone' and omits the key when visible"
        )
    return value


def _validate_tree_schema_version(tree: dict[str, Any]) -> None:
    value = tree.get("schemaVersion")
    if (
        isinstance(value, bool)
        or not isinstance(value, int)
        or value != _ROBORAZZI_UI_TREE_SCHEMA_VERSION
    ):
        raise ValueError(
            "Roborazzi UI-tree schemaVersion must exactly match the pinned supported version "
            f"{_ROBORAZZI_UI_TREE_SCHEMA_VERSION}"
        )


def _validate_capture_scale(tree: dict[str, Any]) -> float:
    capture = tree.get("capture")
    if not isinstance(capture, dict) or "scale" not in capture:
        raise ValueError("Roborazzi UI-tree capture.scale is missing or invalid")
    value = capture["scale"]
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError("Roborazzi UI-tree capture.scale must be a positive finite number")
    numeric = float(value)
    if not math.isfinite(numeric) or numeric <= 0:
        raise ValueError("Roborazzi UI-tree capture.scale must be a positive finite number")
    return numeric


def _validate_capture_dimension(tree: dict[str, Any], field: str) -> int:
    capture = tree.get("capture")
    if not isinstance(capture, dict) or field not in capture:
        raise ValueError(f"Roborazzi UI-tree capture.{field} is missing or invalid")
    value = capture[field]
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError(f"Roborazzi UI-tree capture.{field} must be a positive finite integer")
    numeric = float(value)
    if not math.isfinite(numeric) or not numeric.is_integer() or numeric <= 0:
        raise ValueError(f"Roborazzi UI-tree capture.{field} must be a positive finite integer")
    return int(numeric)


def _validate_runtime_bounds(raw: Any, label: str) -> tuple[int, int, int, int]:
    if not isinstance(raw, list) or len(raw) != 4:
        raise ValueError(f"{label} bounds must contain exactly four coordinates")

    normalized: list[int] = []
    for value in raw:
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise ValueError(f"{label} bounds coordinates must be finite integers")
        numeric = float(value)
        if not math.isfinite(numeric) or not numeric.is_integer():
            raise ValueError(f"{label} bounds coordinates must be finite integers")
        normalized.append(int(numeric))

    x0, y0, x1, y1 = normalized
    if x1 <= x0 or y1 <= y0:
        raise ValueError(f"{label} bounds must define a positive box")
    return tuple(normalized)


def _node_image_bounds(tree: dict[str, Any], node: dict[str, Any]) -> tuple[int, int, int, int]:
    raw = _validate_runtime_bounds(node.get("bounds"), "Roborazzi UI-tree node")
    root_bounds = _validate_runtime_bounds(
        tree["root"].get("bounds"), "Roborazzi UI-tree root"
    )
    scale = _validate_capture_scale(tree)
    origin_x, origin_y = root_bounds[0], root_bounds[1]
    return tuple(
        int(round(value))
        for value in (
            (raw[0] - origin_x) * scale,
            (raw[1] - origin_y) * scale,
            (raw[2] - origin_x) * scale,
            (raw[3] - origin_y) * scale,
        )
    )


def _validate_measurement_evidence(expectation: dict[str, Any]) -> None:
    expectation_id = str(expectation.get("id", "<unknown>"))
    bound_kind = expectation.get("boundKind")
    if bound_kind not in _ALLOWED_BOUND_KINDS:
        raise ValueError(
            f"UI-tree expectation {expectation_id} has invalid boundKind; expected layout or diagnostic"
        )

    evidence = expectation.get("measurementEvidence")
    if not isinstance(evidence, dict):
        raise ValueError(
            f"UI-tree expectation {expectation_id} measurementEvidence must be a structured object"
        )
    missing = sorted(_REQUIRED_MEASUREMENT_FIELDS - set(evidence))
    if missing:
        raise ValueError(
            f"UI-tree expectation {expectation_id} measurementEvidence is missing: {', '.join(missing)}"
        )
    if evidence.get("implementationIndependent") is not True:
        raise ValueError(
            f"UI-tree expectation {expectation_id} measurementEvidence must be implementation-independent"
        )
    for key in ("canonicalReference", "measurementPath", "method"):
        value = evidence.get(key)
        if not isinstance(value, str) or not value.strip():
            raise ValueError(
                f"UI-tree expectation {expectation_id} measurementEvidence.{key} must be non-empty"
            )

    source_type = evidence.get("sourceType")
    if source_type not in _ALLOWED_SOURCE_TYPES:
        raise ValueError(
            f"UI-tree expectation {expectation_id} measurementEvidence.sourceType is unsupported"
        )
    if bound_kind == "layout":
        if source_type not in _LAYOUT_SOURCE_TYPES:
            raise ValueError(
                f"UI-tree expectation {expectation_id} layout authority lacks canonical layout measurementEvidence"
            )
        authority_scope = evidence.get("authorityScope")
        if authority_scope not in _ALLOWED_AUTHORITY_SCOPES:
            raise ValueError(
                f"UI-tree expectation {expectation_id} measurementEvidence.authorityScope must be screen-specific or shared-cross-screen"
            )
        if source_type == "exact-canonical-media-frame" and authority_scope != "screen-specific":
            raise ValueError(
                f"UI-tree expectation {expectation_id} exact media layout evidence must be screen-specific"
            )
    if bound_kind == "diagnostic" and source_type != "canonical-diagnostic-region":
        raise ValueError(
            f"UI-tree expectation {expectation_id} diagnostic bounds require canonical-diagnostic-region measurementEvidence"
        )


def _validate_expected_bounds(expectation: dict[str, Any]) -> None:
    expectation_id = str(expectation.get("id", "<unknown>"))
    bounds = expectation.get("expectedBounds")
    if not isinstance(bounds, list) or len(bounds) != 4:
        raise ValueError(
            f"UI-tree expectation {expectation_id} expectedBounds must contain exactly four coordinates"
        )

    normalized: list[int] = []
    for value in bounds:
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise ValueError(
                f"UI-tree expectation {expectation_id} expectedBounds coordinates must be finite integers"
            )
        numeric = float(value)
        if not math.isfinite(numeric) or not numeric.is_integer():
            raise ValueError(
                f"UI-tree expectation {expectation_id} expectedBounds coordinates must be finite integers"
            )
        normalized.append(int(numeric))

    x0, y0, x1, y1 = normalized
    if x1 <= x0 or y1 <= y0:
        raise ValueError(
            f"UI-tree expectation {expectation_id} expectedBounds must define a positive box"
        )


def _validate_tolerance_px(expectation: dict[str, Any]) -> None:
    expectation_id = str(expectation.get("id", "<unknown>"))
    if "tolerancePx" not in expectation:
        raise ValueError(
            f"UI-tree expectation {expectation_id} tolerancePx is required for acceptance"
        )
    value = expectation["tolerancePx"]
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise ValueError(
            f"UI-tree expectation {expectation_id} tolerancePx must be a finite integer between 0 and {_MAX_TOLERANCE_PX}"
        )
    numeric = float(value)
    if (
        not math.isfinite(numeric)
        or not numeric.is_integer()
        or numeric < 0
        or numeric > _MAX_TOLERANCE_PX
    ):
        raise ValueError(
            f"UI-tree expectation {expectation_id} tolerancePx must be a finite integer between 0 and {_MAX_TOLERANCE_PX}"
        )


def _validate_expectations(expectations: list[dict[str, Any]]) -> None:
    """Validate every expectation without requiring authority that does not exist.

    A contract containing only diagnostic canonical evidence is a legitimate
    fail-closed state: evaluate_files() reports provenance_blocked and preserves
    diagnostic evidence. Final visual acceptance still requires at least one
    screen-specific authoritative layout expectation.
    """
    for expectation in expectations:
        _validate_expected_bounds(expectation)
        _validate_tolerance_px(expectation)
        _validate_measurement_evidence(expectation)


def evaluate_ui_tree_bounds(
    tree: dict[str, Any],
    expectations: list[dict[str, Any]],
) -> list[UiBoundsEvidence]:
    """Compare semantics nodes with expected rectangles.

    This low-level function intentionally remains usable by unit tests and
    diagnostic tooling without requiring the file-level provenance schema.
    `evaluate_files()` validates provenance before invoking it for acceptance.
    """
    nodes = list(_walk(tree["root"]))
    evidence: list[UiBoundsEvidence] = []

    for expectation in expectations:
        selector = expectation["selector"]
        if len(selector) != 1:
            raise ValueError("each UI-tree selector must contain exactly one key/value pair")
        key, value = next(iter(selector.items()))
        matches = [node for node in nodes if _property_matches(node, key, str(value))]
        if len(matches) > 1:
            raise ValueError(
                f"UI-tree expectation {expectation['id']} selector matches multiple UI-tree nodes; "
                "acceptance selectors must identify exactly one semantics node"
            )
        match = matches[0] if matches else None
        expected = tuple(int(v) for v in expectation["expectedBounds"])
        tolerance = int(expectation.get("tolerancePx", 4))
        bound_kind = str(expectation.get("boundKind", "layout"))
        authoritative = bound_kind == "layout"
        measurement_evidence = expectation.get("measurementEvidence")
        if not isinstance(measurement_evidence, dict):
            measurement_evidence = None
        authority_scope = None
        if authoritative and measurement_evidence is not None:
            raw_scope = measurement_evidence.get("authorityScope")
            if isinstance(raw_scope, str):
                authority_scope = raw_scope

        if match is None or "bounds" not in match:
            evidence.append(
                UiBoundsEvidence(
                    expectation_id=expectation["id"],
                    selector={key: str(value)},
                    expected_bounds=expected,
                    actual_bounds=None,
                    deltas=None,
                    tolerance_px=tolerance,
                    bound_kind=bound_kind,
                    visibility=None,
                    authoritative=authoritative,
                    authority_scope=authority_scope,
                    measurement_evidence=measurement_evidence,
                    passed=False,
                )
            )
            continue

        visibility = _node_visibility(match)
        actual = _node_image_bounds(tree, match)
        deltas = tuple(actual[i] - expected[i] for i in range(4))
        passed = visibility is None and all(abs(delta) <= tolerance for delta in deltas)
        evidence.append(
            UiBoundsEvidence(
                expectation_id=expectation["id"],
                selector={key: str(value)},
                expected_bounds=expected,
                actual_bounds=actual,
                deltas=deltas,
                tolerance_px=tolerance,
                bound_kind=bound_kind,
                visibility=visibility,
                authoritative=authoritative,
                authority_scope=authority_scope,
                measurement_evidence=measurement_evidence,
                passed=passed,
            )
        )

    return evidence


def evaluate_files(
    tree_path: str | Path,
    expectations_path: str | Path,
    output_path: str | Path,
) -> tuple[bool, dict[str, Any]]:
    tree = json.loads(Path(tree_path).read_text(encoding="utf-8"))
    _validate_tree_schema_version(tree)
    root = tree.get("root")
    if not isinstance(root, dict):
        raise ValueError("Roborazzi UI-tree root is missing or invalid")
    _validate_capture_dimension(tree, "imageWidth")
    _validate_capture_dimension(tree, "imageHeight")
    _validate_capture_scale(tree)
    _validate_runtime_bounds(root.get("bounds"), "Roborazzi UI-tree root")

    nodes = list(_walk(root))
    if not any(node.get("type") == "compose" for node in nodes):
        raise ValueError(
            "Roborazzi UI-tree contains no Compose semantics; visual infrastructure is not usable"
        )

    expectations_payload = json.loads(Path(expectations_path).read_text(encoding="utf-8"))
    expectations = expectations_payload.get("uiTreeExpectations")
    if not isinstance(expectations, list) or not expectations:
        raise ValueError("UI-tree expectations are empty or invalid")
    _validate_expectations(expectations)

    evidence = evaluate_ui_tree_bounds(tree, expectations)
    authoritative = [item for item in evidence if item.authoritative]
    screen_specific_authoritative = [
        item for item in authoritative if item.authority_scope == "screen-specific"
    ]
    diagnostic = [item for item in evidence if not item.authoritative]
    provenance_blocked = not bool(screen_specific_authoritative)
    passed = (
        bool(authoritative)
        and not provenance_blocked
        and all(item.passed for item in authoritative)
    )
    status = "provenance_blocked" if provenance_blocked else ("passed" if passed else "failed")
    payload = {
        "schemaVersion": 3,
        "status": status,
        "passed": passed,
        "provenanceBlocked": provenance_blocked,
        "capture": tree.get("capture", {}),
        "authoritativeExpectationCount": len(authoritative),
        "screenSpecificAuthoritativeExpectationCount": len(screen_specific_authoritative),
        "diagnosticExpectationCount": len(diagnostic),
        "evidence": [asdict(item) for item in evidence],
    }
    Path(output_path).parent.mkdir(parents=True, exist_ok=True)
    Path(output_path).write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return passed, payload


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Check Roborazzi UI-tree bounds against reviewed reference provenance")
    parser.add_argument("--ui-tree", required=True)
    parser.add_argument("--expectations", required=True)
    parser.add_argument("--output", required=True)
    return parser.parse_args()


def main() -> int:
    args = _parse_args()
    passed, payload = evaluate_files(args.ui_tree, args.expectations, args.output)
    print(json.dumps(payload, ensure_ascii=False))
    return 0 if passed else 2


if __name__ == "__main__":
    raise SystemExit(main())
