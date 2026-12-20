"""The Kotlin half of the trial.

The trial runs the rules of the application by lifting them out of the
production sources. This writes the other half: a test in the production
module that runs the same thirty links through the same functions, on a
machine that has the Android toolchain.

The test is generated from the corpus, so the two halves cannot drift
apart: the contract test checks that the generated file still names every
link of the corpus.
"""

from __future__ import annotations

import json
from pathlib import Path


TRIALS = Path(__file__).resolve().parent
REPO_ROOT = TRIALS.parents[1]
CORPUS_PATH = TRIALS / "corpus.json"
TARGET = REPO_ROOT / "app/src/test/java/com/inspira/app/recovery/LinkRoutingTrialTest.kt"

HEADER = '''package com.inspira.app.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The trial of the link routing, on the machine of the application.
 *
 * Thirty real links from Instagram and YouTube - the same thirty the
 * trial of `tools/trials` uses - run through the rules of the
 * application. The rules decide what the application makes of a link:
 * which source it is, which publication it is, and which address it will
 * fetch. A link that a person pastes in any of its forms has to lead to
 * the same publication.
 *
 * The corpus was gathered from the live pages, so a change in the rules
 * that breaks one of these links is a change that breaks the application.
 */
class LinkRoutingTrialTest {
'''

FOOTER = '''
    @Test fun everyLinkOfTheCorpusIsRoutedTheWayTheCorpusSays() {
        var checked = 0
        for (case in CASES) {
            val identity = instagramPostIdentity(case.url)
            val video = youtubeVideoId(case.url)
            assertEquals(case.source, sourceName(case.url))
            assertEquals(case.isInstagram, identity != null)
            assertEquals(case.isYouTube, video != null)
            if (case.isInstagram) {
                assertEquals(case.route, identity?.first)
                assertEquals(case.code, identity?.second)
                assertEquals(case.canonical, canonicalUrl(case.url))
            } else {
                assertEquals(case.video, video)
            }
            checked++
        }
        assertEquals(30, checked)
    }

    @Test fun aShortLinkAndAPlainLinkLeadToTheSameVideo() {
        assertEquals(youtubeVideoId("https://youtu.be/dQw4w9WgXcQ"), youtubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(
            canonicalUrl("https://youtu.be/dQw4w9WgXcQ"),
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        )
    }

    @Test fun aVideoWithoutCookiesIsStillAVideoOfYouTube() {
        assertEquals("YouTube", sourceName("https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk"))
        assertEquals("kJQP7kiw5Fk", youtubeVideoId("https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk"))
    }

    @Test fun aTrackedLinkFetchesTheSameAddressAsAPlainOne() {
        assertEquals(
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link"),
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/"),
        )
        assertEquals(
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link"),
            "https://www.instagram.com/p/DgqSvVqn29N/",
        )
    }

    @Test fun theMobileHostAndThePlainHostAreTheSamePost() {
        assertEquals(
            instagramPostIdentity("https://m.instagram.com/p/DhBKaFJpZRz/")?.second,
            instagramPostIdentity("https://www.instagram.com/p/DhBKaFJpZRz/")?.second,
        )
    }
}
'''


def escape(value: str) -> str:
    return value.replace("\\", "\\\\").replace('"', '\\"')


def build() -> str:
    corpus = json.loads(CORPUS_PATH.read_text(encoding="utf-8"))
    lines = [HEADER]
    lines.append("    private data class TrialCase(")
    lines.append("        val key: String,")
    lines.append("        val url: String,")
    lines.append("        val source: String,")
    lines.append("        val isInstagram: Boolean,")
    lines.append("        val isYouTube: Boolean,")
    lines.append("        val route: String,")
    lines.append("        val code: String,")
    lines.append("        val video: String,")
    lines.append("        val canonical: String,")
    lines.append("    )")
    lines.append("")
    lines.append("    private val CASES = listOf(")
    for link in corpus["links"]:
        expect = link["expect"]
        lines.append(
            "        TrialCase("
            f'"{link["key"]}", '
            f'"{escape(link["url"])}", '
            f'"{expect["source"]}", '
            f'{str(link["platform"] == "Instagram").lower()}, '
            f'{str(link["platform"] == "YouTube").lower()}, '
            f'"{expect.get("instagramRoute", "")}", '
            f'"{link["capture"] if link["platform"] == "Instagram" else ""}", '
            f'"{expect.get("youtubeId", "")}", '
            f'"{expect.get("canonical", "")}"'
            "),"
        )
    lines.append("    )")
    lines.append(FOOTER)
    return "\n".join(lines)


def main() -> None:
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    TARGET.write_text(build(), encoding="utf-8")
    print(f"kotlin trial test written: {TARGET}")


if __name__ == "__main__":
    main()
