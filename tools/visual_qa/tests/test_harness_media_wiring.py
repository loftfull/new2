"""The Gradle wiring that keeps the harness media out of the APK.

The media of the historical fidelity harness lives in ``app/src/harness/res``.
That source set belongs to the ``harness`` build type, so the harness
variant merges the media into its own resources while no distributable APK
contains it.

The wiring is easy to break silently: a renamed build type, a capture task
that runs against the wrong variant or a media file that drifts back into the
shipped source set all show up much later, in a broken fidelity gate. These
checks keep the wiring visible in the repository instead.
"""

from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app"
GRADLE = APP / "build.gradle.kts"
WORKFLOW = ROOT / ".github/workflows/recovery-android.yml"
FOUNDATION_WORKFLOW = ROOT / ".github/workflows/android-foundation.yml"
LOCAL_RUNNER = ROOT / "tools/visual_qa/local_phase1.py"

HARNESS_RESOURCES = APP / "src/harness/res/drawable-nodpi"
SHIPPED_RESOURCES = APP / "src/main/res/drawable-nodpi"


def test_the_harness_build_type_owns_the_harness_media() -> None:
    """A build type of its own is what keeps the media out of the APK."""
    gradle = GRADLE.read_text(encoding="utf-8")
    assert 'create("harness")' in gradle
    assert 'initWith(getByName("debug"))' in gradle
    # The variant has to inherit the debug configuration, otherwise the
    # harness would measure a different build than the product.
    assert 'matchingFallbacks += "debug"' in gradle


def test_the_harness_media_lives_in_the_harness_source_set() -> None:
    """The media of the reference screens must not sit in the shipped set."""
    harness = sorted(path.name for path in HARNESS_RESOURCES.iterdir() if path.is_file())
    assert harness, "the harness source set holds no media"
    shipped = {path.name for path in SHIPPED_RESOURCES.iterdir() if path.is_file()}
    assert not set(harness) & shipped


def test_only_the_harness_variant_runs_the_tests() -> None:
    """A unit test takes the resources of the tested variant.

    The product variants do not carry the media of the reference, so their
    unit tests would compile against an R class without it and would render
    the reference screens without their pictures. Only the harness variant
    may run the tests.
    """
    gradle = GRADLE.read_text(encoding="utf-8")
    # AGP 9 took `enableUnitTest` away from the plain variant builder, so the
    # tests of a host are switched through the map of the host tests now.
    assert "it.enableUnitTest" not in gradle
    assert 'selector().withBuildType("debug")' in gradle
    assert 'selector().withBuildType("release")' in gradle
    assert gradle.count("?.enable = false") == 2
    assert "HostTestBuilder.UNIT_TEST_TYPE" in gradle


def test_the_capture_runs_against_the_harness_variant() -> None:
    """A capture of the debug variant would show the screens without media."""
    workflow = WORKFLOW.read_text(encoding="utf-8")
    assert ":app:recordRoborazziHarness" in workflow
    assert ":app:recordRoborazziDebug" not in workflow
    assert "testHarnessUnitTest" in workflow

    foundation = FOUNDATION_WORKFLOW.read_text(encoding="utf-8")
    assert ":app:recordRoborazziHarness" in foundation
    assert ":app:testHarnessUnitTest" in foundation

    runner = LOCAL_RUNNER.read_text(encoding="utf-8")
    assert ":app:recordRoborazziHarness" in runner
    assert ":app:testHarnessUnitTest" in runner


def test_the_shipped_application_never_asks_for_the_harness_media() -> None:
    """The product may not reach into the media of the harness."""
    production = "\n".join(
        path.read_text(encoding="utf-8")
        for path in sorted((APP / "src/main/java").rglob("*.kt"))
    )
    for path in sorted(HARNESS_RESOURCES.iterdir()):
        name = path.stem
        assert f"R.drawable.{name}" not in production, name
        assert f'"{name}"' not in production, name
