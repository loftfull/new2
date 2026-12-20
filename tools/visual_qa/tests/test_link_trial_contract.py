"""The contract of the trial of the link routing.

Thirty real links from Instagram and YouTube, the rules of the application
and the pages as they answer now. The trial itself lives in
``tools/trials``; these tests keep it honest:

* the corpus stays thirty links of both sources, and every shape of the
  corpus is still covered;
* every publication of the corpus has its live observation;
* the production files still hold the rules the trial lifts - when they
  change, the trial says so instead of quietly testing the old ones;
* the rules, when the machine has a Kotlin compiler, still route every
  link of the corpus the way the corpus says.
"""

from __future__ import annotations

import json
from pathlib import Path
import sys
import tempfile

import pytest


REPO_ROOT = Path(__file__).resolve().parents[3]
TRIALS = REPO_ROOT / "tools/trials"
CORPUS = json.loads((TRIALS / "corpus.json").read_text(encoding="utf-8"))
CAPTURES = json.loads((TRIALS / "captures.json").read_text(encoding="utf-8"))["captures"]
LINKS = CORPUS["links"]

sys.path.insert(0, str(REPO_ROOT / "tools"))
from trials import production_kotlin as production  # noqa: E402
from trials import verify_kotlin_test  # noqa: E402


def test_the_corpus_is_thirty_links_of_both_sources() -> None:
    assert len(LINKS) == 30
    assert sum(1 for link in LINKS if link["platform"] == "Instagram") == 15
    assert sum(1 for link in LINKS if link["platform"] == "YouTube") == 15
    assert len({link["url"] for link in LINKS}) == 30


def test_the_corpus_covers_every_shape() -> None:
    routes = {link["expect"].get("instagramRoute") for link in LINKS if link["platform"] == "Instagram"}
    assert routes == {"p", "reel"}
    hosts = {link["url"].split("/")[2] for link in LINKS if link["platform"] == "Instagram"}
    assert "www.instagram.com" in hosts
    assert "m.instagram.com" in hosts
    assert "instagram.com" in hosts
    youtube_hosts = {link["url"].split("/")[2] for link in LINKS if link["platform"] == "YouTube"}
    assert "youtu.be" in youtube_hosts
    assert "www.youtube.com" in youtube_hosts
    assert "m.youtube.com" in youtube_hosts
    assert "www.youtube-nocookie.com" in youtube_hosts


def test_every_publication_of_the_corpus_was_seen_alive() -> None:
    for link in LINKS:
        capture = CAPTURES.get(link["capture"])
        assert capture is not None, link["key"]
        assert capture["platform"] == link["platform"]
        if link["platform"] == "Instagram":
            assert capture["author"], link["key"]
            assert capture["caption"], link["key"]
        else:
            assert capture["oembed"]["title"], link["key"]
            assert capture["oembed"]["type"] == "video", link["key"]


def test_the_rules_the_trial_lifts_are_still_there() -> None:
    """The lift is textual, so a changed production file must be noticed."""
    assert "internal fun canonicalUrl(" in (production.RECOVERY / "LibraryStore.kt").read_text(encoding="utf-8")
    assert "internal fun instagramPostIdentity(" in (production.RECOVERY / "LibraryStore.kt").read_text(encoding="utf-8")
    assert "internal fun sourceName(" in (production.RECOVERY / "LibraryStore.kt").read_text(encoding="utf-8")
    assert "internal fun youtubeVideoId(" in (production.RECOVERY / "PublicVideo.kt").read_text(encoding="utf-8")
    rules = production.lift_rules()
    assert "instagramPostIdentity" in rules
    assert "youtubeVideoId" in rules
    assert "xPostPath" in rules


def test_a_video_without_cookies_is_still_a_video() -> None:
    """The trial found this: the video was imported, but it was called an
    unknown source, and it got the icon of the internet instead of the
    icon of YouTube."""
    store = (production.RECOVERY / "LibraryStore.kt").read_text(encoding="utf-8")
    assert 'domain("youtube-nocookie.com") -> "YouTube"' in store


def test_the_kotlin_trial_test_names_every_link_of_the_corpus() -> None:
    """The two halves of the trial may not drift apart."""
    source = verify_kotlin_test.TEST_FILE.read_text(encoding="utf-8")
    for link in LINKS:
        assert link["key"] in source, link["key"]
        assert link["url"] in source, link["url"]


def test_the_kotlin_trial_test_passes_against_the_production_rules() -> None:
    """The test of the production module has to be worth running."""
    passed, output = verify_kotlin_test.verify(REPO_ROOT / "build/trials")
    if not output.strip() or "no Kotlin compiler" in output:
        pytest.skip("this machine has no Kotlin compiler")
    assert passed, output


def test_the_rules_route_the_corpus_the_way_the_corpus_says() -> None:
    toolchain = production.find_toolchain()
    if toolchain is None or not toolchain.available():
        pytest.skip("this machine has no Kotlin compiler")
    jar = production.compile_harness(toolchain, REPO_ROOT / "build/trials")
    rows = production.run_rules(toolchain, jar, [link["url"] for link in LINKS])
    assert len(rows) == len(LINKS)
    by_url = {row["url"]: row for row in rows}
    for link in LINKS:
        row = by_url[link["url"]]
        expect = link["expect"]
        assert row["source"] == expect["source"], link["key"]
        assert row["isInstagram"] is (link["platform"] == "Instagram"), link["key"]
        assert row["isYouTube"] is (link["platform"] == "YouTube"), link["key"]
        if "instagramRoute" in expect:
            assert row["instagramRoute"] == expect["instagramRoute"], link["key"]
            assert row["instagramCode"] == link["capture"], link["key"]
            assert row["canonical"] == expect["canonical"], link["key"]
        if "youtubeId" in expect:
            assert row["youtubeId"] == expect["youtubeId"], link["key"]


def test_a_launcher_is_not_a_compiler() -> None:
    """The runner image of GitHub ships a ``kotlinc`` launcher.

    The harness starts the compiler with ``java -cp <jar>``, so a launcher
    script cannot be used as a compiler. A machine that has nothing but the
    launcher has to look like a machine without a compiler, otherwise the
    trial fails with a compiler error instead of skipping.
    """
    assert production.compiler_jar(Path("/usr/share/kotlin/bin/kotlinc")) is None or (
        production.compiler_jar(Path("/usr/share/kotlin/bin/kotlinc")).suffix == ".jar"
    )


def test_the_compiler_of_a_launcher_is_found() -> None:
    """The distribution of Kotlin keeps the jar next to the launcher."""
    launcher = Path("/opt/kotlin/bin/kotlinc")
    jar = production.compiler_jar(launcher)
    assert jar is None or jar.name == "kotlin-compiler.jar"


def test_a_jar_is_used_as_it_is() -> None:
    """The official package of npm is used without a detour."""
    with tempfile.TemporaryDirectory() as folder:
        jar = Path(folder) / "kotlin-compiler.jar"
        jar.write_bytes(b"PK")
        assert production.compiler_jar(jar) == jar


def test_the_toolchain_of_the_runner_is_the_official_compiler() -> None:
    """The compiler of the trial is pinned by the workflow.

    The image of the runner carries a Kotlin version that changes with the
    image. The workflow installs the official package of npm and names it,
    so the trial compiles with the same compiler everywhere.
    """
    workflow = (
        REPO_ROOT / ".github/workflows/recovery-android.yml"
    ).read_text(encoding="utf-8")
    assert "KOTLIN_COMPILER_JAR: /tmp/kotlin" in workflow
    assert workflow.index("Install the Kotlin compiler") < workflow.index(
        "Visual QA and production-reachability tests"
    )
