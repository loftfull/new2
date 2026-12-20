"""Guards for the image resources that ship inside the APK.

The historical fidelity harness renders with slices of the immutable accepted
reference. Those slices used to be materialized into
``app/src/main/res/drawable-nodpi`` and were therefore packaged into every
APK, although the shipped application shows only part of them. They now live
in ``app/src/harness/res``, which the harness variant merges into its own
resources and no distributable APK contains.

``AGENTS.md`` requires "no fixtures in runtime". The checks below make that
requirement measurable: the harness media may not grow, a resource that
nobody references at all fails the build, and harness media that finds its
way back into the shipped source set fails the build as well.
"""

from pathlib import Path

from tools.audit.resource_audit import classify


ROOT = Path(__file__).resolve().parents[3]

# The media that the shipped application really uses: the collection cover
# presets and the topic covers.
PRODUCTION_MEDIA = {
    "home_morning",
    "home_mountains",
    "home_sketches",
    "home_workspace",
    "topic_cover_ai",
    "topic_cover_all",
    "topic_cover_audio",
    "topic_cover_car",
    "topic_cover_design",
    "topic_cover_film",
    "topic_cover_finance",
    "topic_cover_food",
    "topic_cover_health",
    "topic_cover_home",
    "topic_cover_inbox",
    "topic_cover_learning",
    "topic_cover_nature",
    "topic_cover_news",
    "topic_cover_photo",
    "topic_cover_planning",
    "topic_cover_prompts",
    "topic_cover_science",
    "topic_cover_security",
    "topic_cover_shopping",
    "topic_cover_sport",
    "topic_cover_travel",
}

# The media of the historical fidelity harness. It reaches the harness
# variant and no distributable APK.
HARNESS_MEDIA = {
    "detail_good_design",
    "detail_minimalism",
    "detail_workspace_hero",
    "home_good_design",
    "home_small_steps",
    "saved_good_design",
    "saved_morning_coffee",
    "saved_mountains",
    "saved_pasta",
    "saved_sketches",
    "saved_workspace",
    "search_good_design",
    "search_morning_coffee",
    "search_workspace",
    "tags_good_design",
    "tags_minimalism",
    "tags_workspace",
}

# The budget of the harness media. It may shrink, never grow.
MAX_HARNESS_RESOURCES = 17
MAX_HARNESS_BYTES = 1604 * 1024
MAX_TOOLING_RESOURCES = 0
MAX_TOOLING_BYTES = 0


def _report():
    return classify(ROOT)


def test_every_shipped_image_is_referenced_by_somebody() -> None:
    """Dead weight in the APK is a failure, not a rounding error."""
    report = _report()
    assert not report.unused, [item.name for item in report.unused]


def test_production_media_is_exactly_the_shipped_product_material() -> None:
    """The media the application shows may only change together with the UI."""
    report = _report()
    assert {item.name for item in report.production} == PRODUCTION_MEDIA


def test_harness_media_is_exactly_the_reference_media() -> None:
    """The harness media is the media of the historical reference screens."""
    report = _report()
    assert {item.name for item in report.harness} == HARNESS_MEDIA


def test_harness_media_budget_does_not_grow() -> None:
    """New fixtures must not quietly enlarge the harness."""
    report = _report()
    assert len(report.harness) <= MAX_HARNESS_RESOURCES
    assert sum(item.bytes for item in report.harness) <= MAX_HARNESS_BYTES


def test_tooling_only_media_budget_does_not_grow() -> None:
    """Reference slices are pinned by the manifest and may not multiply."""
    report = _report()
    assert len(report.tooling) <= MAX_TOOLING_RESOURCES
    assert sum(item.bytes for item in report.tooling) <= MAX_TOOLING_BYTES


def test_harness_media_is_not_used_by_the_shipped_application() -> None:
    """A resource of the harness must not become product material by accident."""
    report = _report()
    harness = {item.name for item in report.harness}
    tooling = {item.name for item in report.tooling}
    assert not harness & PRODUCTION_MEDIA
    assert not tooling & PRODUCTION_MEDIA
    assert not harness & tooling


def test_harness_media_does_not_ride_along_in_the_apk() -> None:
    """Only the shipped source set is packaged into every APK."""
    report = _report()
    assert not report.shipped_debt, [item.name for item in report.shipped_debt]
    assert report.ok


def test_the_harness_media_lives_in_the_harness_source_set() -> None:
    """The media must reach the harness variant and nothing else."""
    report = _report()
    for item in report.harness:
        assert item.source_sets == ["harness"], (item.name, item.source_sets)
        assert item.files[0].startswith("app/src/harness/res/")
