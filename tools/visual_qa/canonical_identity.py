from __future__ import annotations

from dataclasses import dataclass
from types import MappingProxyType


@dataclass(frozen=True)
class ProtectedCanonicalReference:
    contract_name: str
    screen_id: str
    sha256: str


@dataclass(frozen=True)
class ProtectedCaptureProfile:
    profile_id: str
    sdk: int
    qualifiers: str
    width_dp: int
    height_dp: int
    density_dpi: int
    content_width_px: int
    content_height_px: int


# Independent acceptance root for the exact Robolectric environment used to
# measure and certify Phase-1 geometry. capture-profile.json remains persisted,
# human-readable evidence, but it may not redefine this root by changing both
# itself and a generated UI-tree consistently.
PROTECTED_CAPTURE_PROFILE = ProtectedCaptureProfile(
    profile_id="canonical-phone-xhdpi-v2",
    sdk=35,
    qualifiers="w384dp-h740dp-xhdpi",
    width_dp=384,
    height_dp=740,
    density_dpi=320,
    content_width_px=768,
    content_height_px=1480,
)

# Compatibility alias for existing geometry tests; the full profile above is the
# actual acceptance authority.
PROTECTED_CAPTURE_DIMENSIONS = (
    PROTECTED_CAPTURE_PROFILE.content_width_px,
    PROTECTED_CAPTURE_PROFILE.content_height_px,
)


PROTECTED_CANONICAL_REFERENCES = MappingProxyType(
    {
        "design/reference/derived/topics-home-reference.png": ProtectedCanonicalReference(
            "topics-home.json",
            "topics",
            "1d3437a053380d0cd18876e10d5e9d3eb8a72a0096e97f62ae0f23df87ba5118",
        ),
        "design/reference/derived/saved-grid-reference.png": ProtectedCanonicalReference(
            "saved-grid.json",
            "saved",
            "9e73bf01919c283ff8fe09cf3b24426ea22d29437c8195d0d24163a797971e89",
        ),
        "design/reference/derived/tags-library-reference.png": ProtectedCanonicalReference(
            "tags-library.json",
            "tags",
            "10226bf374b49e6de6b214403e9a2a7f502a69777997b34a575d701050bae649",
        ),
        "design/reference/derived/search-results-reference.png": ProtectedCanonicalReference(
            "search-results.json",
            "search",
            "be611493d56c1084b1c56ef904756266fe9dcff69d7848c6048f29d8d701b4df",
        ),
        "design/reference/derived/material-detail-reference.png": ProtectedCanonicalReference(
            "material-detail.json",
            "material-detail",
            "5990b5c7fd2240b3403813d76377d2661f1fef3b8440e7ebf40a3d0e30bfa59c",
        ),
    }
)

PROTECTED_REFERENCE_SCREEN_IDS = MappingProxyType(
    {
        identity.contract_name: identity.screen_id
        for identity in PROTECTED_CANONICAL_REFERENCES.values()
    }
)

PROTECTED_CAPTURE_TEST_IDS = MappingProxyType(
    {
        "topics": "com.inspira.app.CanonicalHomeActualCaptureTest#captureCanonicalHomeActual",
        "saved": "com.inspira.app.CanonicalSavedActualCaptureTest#captureCanonicalSavedActual",
        "tags": "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureTagsActual",
        "search": "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureSearchActual",
        "material-detail": "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureMaterialDetailActual",
    }
)


def protected_screen_id(contract_name: str) -> str:
    try:
        return PROTECTED_REFERENCE_SCREEN_IDS[contract_name]
    except KeyError as exc:
        raise ValueError(
            f"unregistered canonical reference contract: {contract_name}"
        ) from exc


def protected_canonical_reference(reference_path: str) -> ProtectedCanonicalReference:
    try:
        return PROTECTED_CANONICAL_REFERENCES[reference_path]
    except KeyError as exc:
        raise ValueError(
            f"{reference_path} is not a registered canonical reference"
        ) from exc


def protected_capture_test_id(screen_id: str) -> str:
    try:
        return PROTECTED_CAPTURE_TEST_IDS[screen_id]
    except KeyError as exc:
        raise ValueError(f"unregistered protected capture screenId: {screen_id}") from exc
