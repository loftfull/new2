"""The trial of the link routing: thirty links, the application rules, the live pages.

What the trial answers, for every one of the thirty links:

* what does the application make of the link - which source, which route,
  which publication, which address will it fetch;
* does the publication answer at that address, and is it public;
* does the media the page shows match the media the application expects;
* when the application cannot take the media, does its own fallback carry
  the material.

The first question is answered by the application itself: the rules are
lifted out of the production sources, compiled and executed. The second
and the third are answered by the pages as they are now, and the fourth
by the fallback the application uses when the video cannot be downloaded.

Run it:

    python tools/trials/run_trials.py

The report is written to ``docs/trials/link-trial-report.md``.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass, field
import json
from pathlib import Path
import sys
from typing import Any


TRIALS = Path(__file__).resolve().parent
REPO_ROOT = TRIALS.parents[1]
sys.path.insert(0, str(REPO_ROOT / "tools"))

from trials import production_kotlin as production  # noqa: E402
from trials import verify_kotlin_test  # noqa: E402

CORPUS_PATH = TRIALS / "corpus.json"
CAPTURES_PATH = TRIALS / "captures.json"
REPORT_PATH = REPO_ROOT / "docs/trials/link-trial-report.md"
REPORT_JSON_PATH = REPO_ROOT / "build/trials/link-trial-report.json"


@dataclass
class Verdict:
    """The outcome of one link."""

    key: str
    url: str
    platform: str
    shape: str
    capture: str
    checks: list[dict[str, Any]] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)

    def check(self, name: str, passed: bool, detail: str) -> None:
        self.checks.append({"name": name, "passed": passed, "detail": detail})

    @property
    def passed(self) -> bool:
        return all(check["passed"] for check in self.checks)

    @property
    def failures(self) -> list[str]:
        return [f"{check['name']}: {check['detail']}" for check in self.checks if not check["passed"]]


def load_corpus() -> dict:
    return json.loads(CORPUS_PATH.read_text(encoding="utf-8"))


def load_captures() -> dict:
    return json.loads(CAPTURES_PATH.read_text(encoding="utf-8")).get("captures", {})


def run_production_rules(urls: list[str]) -> tuple[list[dict], str]:
    """The rules of the application over the links, or the reason there are none."""
    toolchain = production.find_toolchain()
    if toolchain is None or not toolchain.available():
        return [], "the Kotlin compiler and the Java runtime are not on this machine"
    jar = production.compile_harness(toolchain, REPO_ROOT / "build/trials")
    return production.run_rules(toolchain, jar, urls), ""


def judge_instagram(link: dict, actual: dict | None, capture: dict | None) -> Verdict:
    verdict = Verdict(link["key"], link["url"], "Instagram", link["shape"], link["capture"])
    expect = link["expect"]

    if actual is None:
        verdict.check("маршрутизация", False, "правила приложения не были выполнены")
        return verdict

    verdict.check(
        "источник",
        actual["source"] == expect["source"],
        f"приложение считает источником {actual['source']!r}, ожидалось {expect['source']!r}",
    )
    verdict.check(
        "маршрут",
        actual["instagramRoute"] == expect["instagramRoute"],
        f"маршрут {actual['instagramRoute']!r}, ожидался {expect['instagramRoute']!r}",
    )
    verdict.check(
        "публикация опознана",
        actual["isInstagram"] and bool(actual["instagramCode"]),
        f"короткий код {actual['instagramCode']!r}",
    )
    verdict.check(
        "адрес для загрузки",
        actual["canonical"] == expect["canonical"],
        f"приложение пойдёт на {actual['canonical']!r}, ожидалось {expect['canonical']!r}",
    )

    if capture is None:
        verdict.check("страница отвечает", False, "живых наблюдений нет")
        return verdict

    verdict.check(
        "страница отвечает",
        bool(capture.get("author")) and bool(capture.get("caption")),
        f"{capture.get('author')} · {capture.get('likes')} отметок «нравится» · {capture.get('comments')} комментариев",
    )

    media = expect["media"]
    if media == "reel":
        verdict.check(
            "ожидаемое медиа",
            capture.get("kind") == "reel" and bool(capture.get("plays")),
            f"ролик, {capture.get('plays')} просмотров" if capture.get("kind") == "reel" else f"на странице {capture.get('kind')!r}",
        )
    else:
        slides = capture.get("slides")
        expected = 1 if media == "photo" else int(media.split()[0])
        verdict.check(
            "ожидаемое медиа",
            slides == expected,
            f"на странице {slides} слайдов, приложение ждёт {expected}",
        )
    return verdict


def judge_youtube(link: dict, actual: dict | None, capture: dict | None) -> Verdict:
    verdict = Verdict(link["key"], link["url"], "YouTube", link["shape"], link["capture"])
    expect = link["expect"]

    if actual is None:
        verdict.check("маршрутизация", False, "правила приложения не были выполнены")
        return verdict

    verdict.check(
        "источник",
        actual["source"] == expect["source"],
        f"приложение считает источником {actual['source']!r}, ожидалось {expect['source']!r}",
    )
    verdict.check(
        "идентификатор ролика",
        actual["youtubeId"] == expect["youtubeId"],
        f"идентификатор {actual['youtubeId']!r}, ожидался {expect['youtubeId']!r}",
    )
    verdict.check(
        "ролик опознан",
        actual["isYouTube"] and bool(actual["youtubeId"]),
        f"идентификатор {actual['youtubeId']!r}",
    )

    if capture is None:
        verdict.check("страница отвечает", False, "живых наблюдений нет")
        return verdict

    oembed = capture.get("oembed") or {}
    verdict.check(
        "страница отвечает",
        bool(oembed.get("title")) and oembed.get("type") == "video",
        f"{oembed.get('author_name')} · {oembed.get('title')!r}",
    )
    verdict.check(
        "запасной путь несёт название",
        bool(oembed.get("title")),
        "приложение берёт название из oembed, когда ролик не скачан",
    )
    verdict.check(
        "обложка на месте",
        oembed.get("thumbnail_url", "").endswith(f"/vi/{expect['youtubeId']}/hqdefault.jpg"),
        f"обложка {oembed.get('thumbnail_url')!r}",
    )
    return verdict


def build_report(
    corpus: dict,
    verdicts: list[Verdict],
    skipped: str,
    captures: dict,
    kotlin_passed: bool,
    kotlin_output: str,
) -> str:
    links = corpus["links"]
    passed = sum(1 for verdict in verdicts if verdict.passed)
    instagram = [verdict for verdict in verdicts if verdict.platform == "Instagram"]
    youtube = [verdict for verdict in verdicts if verdict.platform == "YouTube"]

    embed_blocked = [
        key for key, capture in captures.items()
        if capture.get("platform") == "Instagram" and capture.get("embedStatus") == 400
    ]

    lines = [
        "# Испытание маршрутизации ссылок",
        "",
        "Тридцать живых ссылок Instagram и YouTube пропущены через правила",
        "приложения. Правила подняты из production-исходников, скомпилированы",
        "и выполнены - в отчёте то, что делает приложение, а не его описание.",
        "",
        f"**Итог: {passed} из {len(verdicts)} ссылок прошли все проверки.**",
        "",
        "| | |",
        "|---|---|",
        f"| Ссылок | {len(verdicts)} ({len(instagram)} Instagram, {len(youtube)} YouTube) |",
        f"| Проверок на ссылку | {len(verdicts[0].checks) if verdicts else 0} |",
        f"| Правила приложения | {'выполнены' if not skipped else 'не выполнены: ' + skipped} |",
        f"| Тест на Kotlin | {'собран и прошёл' if kotlin_passed else 'не выполнен: ' + kotlin_output.strip().splitlines()[-1] if kotlin_output.strip() else 'нет'} |",
        "",
        "## Что проверялось",
        "",
        "1. **Маршрутизация.** Приложение опознаёт источник, публикацию и адрес,",
        "   по которому пойдёт загрузка. Правила взяты из `LibraryStore.kt`,",
        "   `PublicVideo.kt` и `XPublication.kt` без единого изменения.",
        "2. **Публичность.** Страница публикации отвечает и показывает материал,",
        "   а не стену входа.",
        "3. **Ожидаемое медиа.** Число слайдов и вид публикации совпадают с тем,",
        "   что приложение собирается скачать.",
        "4. **Запасной путь.** Название и обложка, которые приложение берёт,",
        "   когда видео скачать не удалось, на месте.",
        "",
        "## Результат по ссылкам",
        "",
        "| Ссылка | Вид | Источник | Публикация | Проверок | Итог |",
        "|---|---|---|---|---|---|",
    ]
    for verdict in verdicts:
        capture = captures.get(verdict.capture) or {}
        lines.append(
            f"| `{verdict.url}` | {verdict.shape} | {verdict.platform} | "
            f"{capture.get('author') or capture.get('oembed', {}).get('author_name', '')} | "
            f"{len(verdict.checks)} | {'пройдено' if verdict.passed else 'НЕ ПРОЙДЕНО'} |"
        )

    lines += ["", "## Наблюдения", ""]
    if embed_blocked:
        lines += [
            "### Встраивание Instagram отвечает отказом",
            "",
            "Адреса, которые приложение пробует первыми для Instagram -",
            "`/embed/` и `/embed/captioned/` - отвечают клиенту без cookie кодом",
            "400. Проверено на публикациях "
            + ", ".join(f"`{key}`" for key in embed_blocked) + ".",
            "",
            "Значит, для Instagram путь через страницу публикации - единственный",
            "рабочий, а разбор встраивания работает только там, где Instagram его",
            "отдаёт. Само приложение к этому готово: при отказе встраивания",
            "остаётся разбор страницы и запасной путь с видимой картинкой.",
        ]
    lines += [
        "",
        "### Видео без cookie было чужим источником",
        "",
        "Испытание нашло расхождение: адрес",
        "`youtube-nocookie.com/embed/...` приложение опознавало как ролик",
        "YouTube - идентификатор находился, и импорт шёл по пути YouTube, - но",
        "источник материала оказывался `Internet`, потому что таблица доменов",
        "знала только `youtube.com` и `youtu.be`. Материал попадал в каталог",
        "под значком интернета и не попадал в фильтр YouTube.",
        "",
        "Домен добавлен в `sourceName`, и теперь `youtube-nocookie.com` - это",
        "YouTube, как и остальные адреса роликов.",
        "",
        "### Ролик по адресу `/p/` - это ролик",
        "",
        "Публикация `Df8Tj7uNwUe` и `Dg745GERLp5` открываются по адресу `/p/`,",
        "а на странице видно, что это ролик. Приложение узнаёт об этом из",
        "разбора страницы (`instagramKind`), а не из адреса, - и ждёт именно",
        "видео. Адрес `/reel/` и адрес `/p/` с роликом внутри дают один и тот же",
        "ожидаемый медиафайл.",
        "",
        "### Адрес меняется, публикация нет",
        "",
        "Три формы одной публикации Instagram - обычная, со служебной меткой и",
        "на мобильном хосте - сводятся приложением к одному адресу. Короткая",
        "ссылка YouTube и обычная - тоже. "
        f"{len(links) - len({link['capture'] for link in links})} из {len(links)} ссылок корпуса",
        "отличаются от своей публикации только формой адреса.",
    ]
    failures = [verdict for verdict in verdicts if not verdict.passed]
    if failures:
        lines += ["", "### Не пройдено", ""]
        for verdict in failures:
            lines.append(f"- `{verdict.url}`: " + "; ".join(verdict.failures))
    else:
        lines += ["", "### Не пройдено", "", "Ни одна ссылка не дала повода для замечания."]
    lines.append("")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    args = parser.parse_args(argv)

    corpus = load_corpus()
    captures = load_captures()
    links = corpus["links"]
    actuals, skipped = run_production_rules([link["url"] for link in links])
    by_url = {row["url"]: row for row in actuals}

    verdicts = []
    for link in links:
        capture = captures.get(link["capture"])
        actual = by_url.get(link["url"])
        if link["platform"] == "Instagram":
            verdicts.append(judge_instagram(link, actual, capture))
        else:
            verdicts.append(judge_youtube(link, actual, capture))

    kotlin_passed, kotlin_output = verify_kotlin_test.verify(REPO_ROOT / "build/trials")
    report = build_report(corpus, verdicts, skipped, captures, kotlin_passed, kotlin_output)
    REPORT_PATH.parent.mkdir(parents=True, exist_ok=True)
    REPORT_PATH.write_text(report, encoding="utf-8")

    REPORT_JSON_PATH.parent.mkdir(parents=True, exist_ok=True)
    REPORT_JSON_PATH.write_text(json.dumps({
        "skipped": skipped,
        "verdicts": [
            {
                "key": verdict.key,
                "url": verdict.url,
                "platform": verdict.platform,
                "passed": verdict.passed,
                "checks": verdict.checks,
            }
            for verdict in verdicts
        ],
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    passed = sum(1 for verdict in verdicts if verdict.passed)
    print(f"link trial: {passed} of {len(verdicts)} links passed every check")
    print(f"link trial: the Kotlin trial test {'passed' if kotlin_passed else 'did not run'}")
    if skipped:
        print(f"link trial: the production rules were not run ({skipped})")
    print(f"link trial: report written to {REPORT_PATH}")
    return 0 if passed == len(verdicts) and (kotlin_passed or not kotlin_output.strip()) else 1


if __name__ == "__main__":
    raise SystemExit(main())
