"""The contract of the build script of the application.

The build of the application never ran on the runner for weeks, so the build
script itself was never compiled by CI. Two changes of the Android Gradle
plugin broke it, and both are pinned here:

* AGP 9 took `enableUnitTest` away from the plain variant builder. The tests
  of a host are switched through the map of the host tests now, the way the
  sample "disableTests" of Google's gradle-recipes does it;
* AGP 9 creates the unit test components only for the tested build type. The
  fidelity harness is a build type of its own, so the components of every
  build type have to be created, and the product variants are switched off in
  the build script.
"""

from __future__ import annotations

from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
PROPERTIES = (ROOT / "gradle.properties").read_text(encoding="utf-8")


def test_the_unit_tests_are_switched_the_way_agp_9_asks_for() -> None:
    """`enableUnitTest` is not on the variant builder any more."""
    assert "it.enableUnitTest" not in GRADLE
    assert "HasHostTestsBuilder" in GRADLE
    assert "HostTestBuilder.UNIT_TEST_TYPE" in GRADLE


def test_the_host_tests_of_the_product_variants_are_switched_off() -> None:
    """The product variants must not run the tests of the harness."""
    for build_type in ("debug", "release"):
        assert f'selector().withBuildType("{build_type}")' in GRADLE
    assert GRADLE.count("?.enable = false") == 2


def test_the_components_of_every_build_type_are_created() -> None:
    """The harness is a build type of its own and needs its own component."""
    assert "android.onlyEnableUnitTestForTheTestedBuildType=false" in PROPERTIES


def test_the_harness_keeps_its_own_build_type() -> None:
    """The media of the reference belongs to the harness variant alone."""
    assert 'create("harness")' in GRADLE
    assert 'initWith(getByName("debug"))' in GRADLE
    assert 'matchingFallbacks += "debug"' in GRADLE


def test_the_workflow_asks_for_the_tasks_of_the_harness() -> None:
    """The build has to produce what the checks compare against."""
    workflow = (
        ROOT / ".github/workflows/recovery-android.yml"
    ).read_text(encoding="utf-8")
    assert ":app:recordRoborazziHarness" in workflow
    assert ":app:assembleDebug" in workflow
    assert ":app:lintDebug" in workflow
