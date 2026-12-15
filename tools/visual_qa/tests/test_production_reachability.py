"""Guards that keep the shipped application free of unreachable code and fixtures.

These tests are the executable form of the rule the repository already states in
AGENTS.md ("Implement genuine persistent catalog/import/offline reader, no
fixtures in runtime") and in ARCHITECTURE.md ("MainActivity routes only
RecoveryApp. Historical reference UI remains compiled but is not the production
runtime root.").

Historically the rule was documented but not enforced: the historical reference
UI and its mock catalogue sat in ``app/src/main``, were compiled into every APK,
and the whole visual-QA apparatus measured a screen the user never saw. The
guards below turn the rule into a build-time contract with a ratchet, so the
drift cannot silently return.
"""

from pathlib import Path

from tools.visual_qa.production_reachability import (
    PRODUCTION_ROOT_PACKAGE,
    PRODUCTION_RUNTIME_PACKAGE,
    ReachabilityError,
    analyze,
    is_fixture_declaration,
    parse_kotlin_file,
)


ROOT = Path(__file__).resolve().parents[3]
MAIN_SOURCE = ROOT / "app/src/main/java"
TEST_SOURCE = ROOT / "app/src/test/java"
MAIN_ACTIVITY = MAIN_SOURCE / "com/inspira/app/MainActivity.kt"


def _report():
    try:
        return analyze(ROOT)
    except ReachabilityError as error:  # pragma: no cover - configuration guard
        raise AssertionError(str(error)) from error


def test_production_entry_reaches_the_shipped_runtime_package() -> None:
    """MainActivity must be able to reach the package that renders the product."""
    report = _report()
    assert PRODUCTION_ROOT_PACKAGE in report.reachable_packages
    assert PRODUCTION_RUNTIME_PACKAGE in report.reachable_packages


def test_main_activity_routes_to_recovery_app_not_to_the_historical_harness() -> None:
    main_activity = MAIN_ACTIVITY.read_text(encoding="utf-8")
    assert "RecoveryApp(" in main_activity
    assert "InspiraRoot(" not in main_activity
    assert "com.inspira.app.ui" not in main_activity


def test_production_source_set_contains_no_unreachable_files() -> None:
    """Ratchet: every file in app/src/main must be reachable from MainActivity.

    The budget is zero. Unreachable production code is compiled into the APK,
    inflates the download and hides the real size of the product.
    """
    report = _report()
    assert report.unreachable_main_files == [], (
        "unreachable files in the production source set: "
        f"{report.unreachable_main_files}"
    )
    assert report.unreachable_main_lines == 0


def test_production_source_set_contains_no_mock_or_fixture_declarations() -> None:
    """Ratchet: mock catalogues must never ship in the production artifact."""
    report = _report()
    assert report.production_fixtures == [], (
        "fixture declarations in the production source set: "
        f"{report.production_fixtures}"
    )


def test_historical_reference_ui_lives_in_the_test_source_set_only() -> None:
    """The fidelity harness must stay compilable but must not ship."""
    for package in ("ui", "data", "domain"):
        assert not (MAIN_SOURCE / "com/inspira/app" / package).exists(), (
            f"com.inspira.app.{package} must not live in app/src/main"
        )
        assert (TEST_SOURCE / "com/inspira/app" / package).is_dir(), (
            f"com.inspira.app.{package} must remain available in app/src/test"
        )


def test_mock_catalogue_repository_is_not_part_of_the_production_artifact() -> None:
    """The named mock catalogue must not exist under app/src/main."""
    matches = sorted(MAIN_SOURCE.rglob("ReferenceFixtureRepository.kt"))
    assert matches == [], f"mock catalogue still ships: {matches}"
    # It must still exist for the harness, otherwise the tests that use it
    # would silently stop covering anything.
    assert sorted(TEST_SOURCE.rglob("ReferenceFixtureRepository.kt"))


def test_fixture_marker_detection_matches_the_documented_names() -> None:
    for name in (
        "ReferenceFixtureRepository",
        "DemoCatalogue",
        "SampleMaterials",
        "MockLibrary",
        "StubArchive",
    ):
        assert is_fixture_declaration(name), name
    for name in (
        "RecoveryApp",
        "LibraryStore",
        "HubPalette",
        "InspiraTypography",
        "RecoveryTheme",
    ):
        assert not is_fixture_declaration(name), name


def test_production_package_imports_do_not_reach_the_harness_packages() -> None:
    """No production file may import the historical harness packages."""
    harness = ("com.inspira.app.ui", "com.inspira.app.data", "com.inspira.app.domain")
    offenders: list[str] = []
    for path in sorted(MAIN_SOURCE.rglob("*.kt")):
        source = parse_kotlin_file(path)
        for imported in source.imported_packages:
            if any(imported.startswith(prefix) for prefix in harness):
                offenders.append(f"{path} imports {imported}")
    assert offenders == [], offenders


def test_analysis_is_repeatable_and_reports_the_expected_shape() -> None:
    """The analyzer must describe the repository, not a cached snapshot."""
    first = _report()
    second = _report()
    assert first.to_dict() == second.to_dict()
    assert first.total_main_lines > 0
    assert first.total_test_lines > 0
    assert first.main_packages, "the production source set must not be empty"
