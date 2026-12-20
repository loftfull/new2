"""Build a contact sheet of the current screens of the Recovery application.

The sheet puts the shipped screens of `com.inspira.app.recovery` side by
side, so that the current look of the application can be reviewed in one
image. It is a *design aid*, not evidence: the authoritative visual evidence
is the Roborazzi ACTUAL capture checked by `tools/visual_qa/phase1_gate.py`.

The sources are the screens that the repository already holds:

* the rendered preview of the shipped catalogue (`docs/previews/`), which is
  produced by `tools/render/production_home_preview.py` out of the live
  production code;
* the device screenshots of the released application and of the audit of
  `docs/RECOVERY_AUDIT_070.md`;
* the protected canonical references of `design/reference/derived/`, which
  are the visual contract of the product design.

Usage::

    python3 tools/render/app_screenshot_sheet.py --out docs/previews/current-app
"""

from __future__ import annotations

import argparse
import shutil
import sys
from dataclasses import dataclass
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[2]
FONT_ROOT = ROOT / "node_modules/@expo-google-fonts/roboto"

PAGE_BG = (233, 238, 245)
CARD_BG = (255, 255, 255)
TITLE_COLOR = (23, 37, 62)
CAPTION_COLOR = (91, 106, 130)
RULE_COLOR = (206, 214, 226)


@dataclass(frozen=True)
class Shot:
    """One screen of the sheet."""

    source: Path
    title: str
    caption: str


CURRENT_SHOTS = (
    Shot(
        ROOT / "docs/previews/production-home.png",
        "Библиотека",
        "рендер из живого production-кода",
    ),
    Shot(
        ROOT / "docs/release-0.79.4/topics.png",
        "Библиотека: выбранная тема",
        "снимок релиза 0.79.4",
    ),
    Shot(
        ROOT / "docs/audit-070/smart-collection.png",
        "Коллекции: умная коллекция",
        "аудит 070",
    ),
    Shot(
        ROOT / "docs/audit-070/inline-carousel.png",
        "Материал: карусель",
        "аудит 070",
    ),
    Shot(
        ROOT / "docs/audit-070/tags-service.png",
        "Фильтр тегов",
        "аудит 070",
    ),
    Shot(
        ROOT / "docs/audit-070/ai-probe.png",
        "Настройки AI",
        "аудит 070",
    ),
    Shot(
        ROOT / "docs/audit-070/reels-controls.png",
        "Reels: ошибка декодера",
        "аудит 070",
    ),
)

CONTRACT_SHOTS = (
    Shot(
        ROOT / "design/reference/derived/topics-home-reference.png",
        "Темы",
        "канонический эталон",
    ),
    Shot(
        ROOT / "design/reference/derived/saved-grid-reference.png",
        "Сохранённое",
        "канонический эталон",
    ),
    Shot(
        ROOT / "design/reference/derived/tags-library-reference.png",
        "Теги",
        "канонический эталон",
    ),
    Shot(
        ROOT / "design/reference/derived/search-results-reference.png",
        "Поиск",
        "канонический эталон",
    ),
    Shot(
        ROOT / "design/reference/derived/material-detail-reference.png",
        "Детали публикации",
        "канонический эталон",
    ),
)


def _font(weight: str, size: int) -> ImageFont.FreeTypeFont:
    faces = {
        "400": "400Regular/Roboto_400Regular.ttf",
        "500": "500Medium/Roboto_500Medium.ttf",
        "700": "700Bold/Roboto_700Bold.ttf",
    }
    path = FONT_ROOT / faces[weight]
    if not path.is_file():
        raise FileNotFoundError(
            f"Roboto face not found: {path}\n"
            "Install it with: npm install @expo-google-fonts/roboto"
        )
    return ImageFont.truetype(str(path), size)


def _fit(image: Image.Image, size: tuple[int, int]) -> Image.Image:
    """Scale the shot into the cell without distorting it."""
    copy = image.copy()
    copy.thumbnail(size, Image.LANCZOS)
    return copy


def build_sheet(
    shots: list[Shot],
    heading: str,
    subheading: str,
    out: Path,
    columns: int = 4,
    cell: tuple[int, int] = (330, 680),
    scale: int = 2,
) -> Path:
    """Render the shots into one contact sheet."""
    width = cell[0] * columns + 40 * (columns + 1)
    rows = (len(shots) + columns - 1) // columns
    height = 190 + rows * (cell[1] + 96) + 40

    canvas = Image.new("RGB", (width * scale, height * scale), PAGE_BG)
    draw = ImageDraw.Draw(canvas)
    title_font = _font("700", 34 * scale)
    subtitle_font = _font("400", 17 * scale)
    shot_title_font = _font("500", 18 * scale)
    shot_caption_font = _font("400", 14 * scale)

    draw.text((40 * scale, 44 * scale), heading, font=title_font, fill=TITLE_COLOR)
    draw.text((40 * scale, 92 * scale), subheading, font=subtitle_font, fill=CAPTION_COLOR)
    draw.line(
        [(40 * scale, 128 * scale), ((width - 40) * scale, 128 * scale)],
        fill=RULE_COLOR,
        width=max(1, scale),
    )

    for index, shot in enumerate(shots):
        if not shot.source.is_file():
            raise FileNotFoundError(f"missing screen: {shot.source}")
        row, column = divmod(index, columns)
        left = 40 + column * (cell[0] + 40)
        top = 190 + row * (cell[1] + 96)
        frame = Image.new("RGB", (cell[0] * scale, cell[1] * scale), CARD_BG)
        picture = _fit(Image.open(shot.source).convert("RGB"), (cell[0] * scale, cell[1] * scale))
        frame.paste(
            picture,
            ((frame.width - picture.width) // 2, (frame.height - picture.height) // 2),
        )
        canvas.paste(frame, (left * scale, top * scale))
        draw.rectangle(
            [
                (left * scale, top * scale),
                ((left + cell[0]) * scale - 1, (top + cell[1]) * scale - 1),
            ],
            outline=RULE_COLOR,
            width=max(1, scale),
        )
        draw.text(
            ((left + 4) * scale, (top + cell[1] + 14) * scale),
            shot.title,
            font=shot_title_font,
            fill=TITLE_COLOR,
        )
        draw.text(
            ((left + 4) * scale, (top + cell[1] + 42) * scale),
            shot.caption,
            font=shot_caption_font,
            fill=CAPTION_COLOR,
        )

    out.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out, optimize=True)
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--out",
        type=Path,
        default=ROOT / "docs/previews/current-app",
        help="the folder the sheet is written to",
    )
    args = parser.parse_args()
    out = args.out
    current = build_sheet(
        list(CURRENT_SHOTS),
        "Knowledge Hub Recovery — текущий вид приложения",
        "снимки экранов  com.inspira.app.recovery  ·  сборка 0.79.4-recovery",
        out / "overview-current-app.png",
    )
    contract = build_sheet(
        list(CONTRACT_SHOTS),
        "Дизайн-контракт продукта",
        "канонические эталоны  design/reference/derived/  ·  проверяются visual gate",
        out / "overview-design-contract.png",
        # The contract screens are large; a thumbnail sheet is enough to
        # show them side by side.
        scale=1,
    )
    print(f"wrote {current}")
    print(f"wrote {contract}")


if __name__ == "__main__":
    main()
