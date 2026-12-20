"""Deterministic design preview of the shipped Recovery catalogue screen.

This renderer reproduces the production "Библиотека" screen of the Recovery
application as an SVG, using the real design tokens and the real drawable
assets that ship in the repository:

* colours are parsed out of ``RecoveryTheme.kt`` and ``CatalogGlass.kt`` so the
  preview cannot drift away from the app;
* the geometry follows ``RecoveryCatalog.kt`` (brand row, topic rail, source
  rail, sticky controls, two-column material grid) and ``RecoveryApp.kt``
  (five-destination bottom bar);
* the vector glyphs are the same 24x24 stroked paths the app draws at runtime.

The preview is a *design aid*, not evidence. The authoritative visual evidence
for this project is the Roborazzi ACTUAL capture produced by
``:app:recordRoborazziDebug`` and checked by ``tools/visual_qa/phase1_gate.py``.
No file produced here may ever be uploaded to ``design/reference``.

Usage::

    python3 tools/render/production_home_preview.py --out build/preview/home.svg
    node tools/render/svg_to_png.mjs build/preview/home.svg build/preview/home.png
"""

from __future__ import annotations

import argparse
import base64
import io
import re
import sys
from dataclasses import dataclass
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from tools.visual_qa.media_resources import find_drawable  # noqa: E402
RECOVERY_THEME = ROOT / "app/src/main/java/com/inspira/app/recovery/RecoveryTheme.kt"
CATALOG_GLASS = ROOT / "app/src/main/java/com/inspira/app/recovery/CatalogGlass.kt"

# Locked capture profile (design/reference/measurement/capture-profile.json):
# "canonical-phone-xhdpi-v2" -> w384dp-h740dp-xhdpi -> 768x1480 app content.
VIEWPORT_DP = 384.0
VIEWPORT_HEIGHT_DP = 740.0
RENDER_SCALE = 2.0

# Roboto vertical metrics, used to place Compose-style text baselines.
FONT_ASCENT = 0.9277
FONT_DESCENT = 0.2441


class PreviewError(ValueError):
    """Raised when a token or asset the preview depends on cannot be found."""


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


#: Compose named colours used by the production palette.
COMPOSE_NAMED_COLORS = {
    "Black": "#000000",
    "DarkGray": "#444444",
    "Gray": "#888888",
    "LightGray": "#CCCCCC",
    "White": "#FFFFFF",
    "Red": "#FF0000",
    "Green": "#00FF00",
    "Blue": "#0000FF",
    "Yellow": "#FFFF00",
    "Cyan": "#00FFFF",
    "Magenta": "#FF00FF",
    "Transparent": "#000000",
}


def argb_to_hex(literal: str) -> str:
    """Convert a Compose ``Color(0xAARRGGBB)`` literal into an SVG ``#RRGGBB``.

    The alpha byte is dropped on purpose: every colour the production theme
    declares is fully opaque, and keeping the byte would make the SVG literal
    an eight digit value that renderers read as ``#RRGGBBAA``.
    """
    digits = literal[2:] if literal.lower().startswith("0x") else literal
    if len(digits) != 8:
        raise PreviewError(f"unsupported colour literal: {literal}")
    alpha = int(digits[:2], 16)
    if alpha != 0xFF:
        raise PreviewError(f"preview expects an opaque colour, got {literal}")
    return f"#{digits[2:]}"


def parse_palette(theme_source: str) -> dict[str, str]:
    """Read the HubPalette colour tokens out of the production theme."""
    block = re.search(r"internal object HubPalette\s*\{(.*?)\n\}", theme_source, re.S)
    if block is None:
        raise PreviewError("HubPalette not found in RecoveryTheme.kt")

    palette: dict[str, str] = {}

    for match in re.finditer(
        r"val\s+(\w+)\s*=\s*Color\((0x[0-9A-Fa-f]{8})\)", block.group(1)
    ):
        palette[match.group(1)] = argb_to_hex(match.group(2))

    for match in re.finditer(r"val\s+(\w+)\s*=\s*Color\.(\w+)", block.group(1)):
        name, named = match.group(1), match.group(2)
        if named not in COMPOSE_NAMED_COLORS:
            raise PreviewError(f"unsupported named colour in HubPalette: {name} = {named}")
        palette[name] = COMPOSE_NAMED_COLORS[named]

    if not palette:
        raise PreviewError("HubPalette declares no colours")
    return palette


def parse_glass_colors(glass_source: str) -> dict[str, str]:
    """Read the catalogue background colours out of CatalogGlass.kt."""
    frost = re.search(r"internal val catalogFrost\s*=\s*Color\((0x[0-9A-Fa-f]{8})\)", glass_source)
    if frost is None:
        raise PreviewError("catalogFrost not found in CatalogGlass.kt")
    frost_color = argb_to_hex(frost.group(1))

    page = re.search(
        r"internal val catalogPage\s*=\s*Brush\.verticalGradient\(listOf\((.*)\)\)\s*$",
        glass_source,
        re.MULTILINE,
    )
    if page is None:
        raise PreviewError("catalogPage gradient not found in CatalogGlass.kt")

    known = {"catalogFrost": frost_color}
    stops: list[str] = []
    for token in re.split(r",(?![^()]*\))", page.group(1)):
        token = token.strip()
        if not token:
            continue
        literal = re.fullmatch(r"Color\((0x[0-9A-Fa-f]{8})\)", token)
        if literal:
            stops.append(argb_to_hex(literal.group(1)))
        elif token in known:
            stops.append(known[token])
        else:
            raise PreviewError(f"unsupported catalogPage gradient stop: {token}")
    if len(stops) < 3:
        raise PreviewError("catalogPage gradient stops not found in CatalogGlass.kt")
    return {"frost": frost_color, "page": stops}


# --------------------------------------------------------------------------- #
# SVG helpers
# --------------------------------------------------------------------------- #


def _escape(text: str) -> str:
    return (
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")
    )


@dataclass
class Svg:
    width: float
    height: float
    parts: list[str]
    defs: list[str]
    counter: int = 0

    def add(self, markup: str) -> None:
        self.parts.append(markup)

    def define(self, markup: str) -> None:
        self.defs.append(markup)

    def clip_rect(self, x: float, y: float, w: float, h: float, rx: float) -> str:
        self.counter += 1
        name = f"clip{self.counter}"
        self.define(
            f'<clipPath id="{name}"><rect x="{x:.3f}" y="{y:.3f}" width="{w:.3f}" '
            f'height="{h:.3f}" rx="{rx:.3f}"/></clipPath>'
        )
        return name

    def render(self) -> str:
        defs = "\n".join(self.defs)
        body = "\n".join(self.parts)
        return (
            f'<svg xmlns="http://www.w3.org/2000/svg" '
            f'xmlns:xlink="http://www.w3.org/1999/xlink" '
            f'width="{self.width:.0f}" height="{self.height:.0f}" '
            f'viewBox="0 0 {self.width / RENDER_SCALE:.3f} {self.height / RENDER_SCALE:.3f}">'
            f"<defs>{defs}</defs>{body}</svg>"
        )


def rect(
    x: float,
    y: float,
    w: float,
    h: float,
    rx: float = 0.0,
    fill: str = "none",
    stroke: str | None = None,
    stroke_width: float = 0.0,
    opacity: float | None = None,
) -> str:
    extra = f' opacity="{opacity}"' if opacity is not None else ""
    stroke_attr = (
        f' stroke="{stroke}" stroke-width="{stroke_width}"' if stroke and stroke_width else ""
    )
    return (
        f'<rect x="{x:.3f}" y="{y:.3f}" width="{w:.3f}" height="{h:.3f}" rx="{rx:.3f}" '
        f'fill="{fill}"{stroke_attr}{extra}/>'
    )


def text(
    x: float,
    y: float,
    content: str,
    size: float,
    fill: str,
    weight: str = "400",
    anchor: str = "start",
    extra: str = "",
) -> str:
    return (
        f'<text x="{x:.3f}" y="{y:.3f}" font-family="Roboto" font-size="{size:.2f}" '
        f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}"{extra}>'
        f"{_escape(content)}</text>"
    )


def baseline(top: float, font_size: float, line_height: float) -> float:
    """Baseline of the first line inside a Compose line box."""
    content = (FONT_ASCENT + FONT_DESCENT) * font_size
    return top + (line_height - content) / 2 + FONT_ASCENT * font_size


#: Roboto faces used for measurement; the preview renders with the same family.
FONT_FILES = {
    "400": "400Regular/Roboto_400Regular.ttf",
    "500": "500Medium/Roboto_500Medium.ttf",
    "700": "700Bold/Roboto_700Bold.ttf",
}
FONT_ROOT = ROOT / "node_modules/@expo-google-fonts/roboto"
_MEASURE_SCALE = 8
_font_cache: dict[tuple[str, float], object] = {}


def _font(weight: str, size: float):
    """Load the Roboto face used for text measurement."""
    key = (weight, round(size, 2))
    if key in _font_cache:
        return _font_cache[key]
    from PIL import ImageFont

    path = FONT_ROOT / FONT_FILES.get(weight, FONT_FILES["400"])
    if not path.is_file():
        raise PreviewError(
            f"Roboto face not found: {path}\n"
            "Install it with: npm install @expo-google-fonts/roboto"
        )
    font = ImageFont.truetype(str(path), int(round(size * _MEASURE_SCALE)))
    _font_cache[key] = font
    return font


def measure(content: str, size: float, weight: str = "400") -> float:
    """Width of a single text run, in dp."""
    font = _font(weight, size)
    return font.getlength(content) / _MEASURE_SCALE


def wrap(content: str, size: float, weight: str, max_width: float, max_lines: int) -> list[str]:
    """Wrap and ellipsize text the way Compose does for a fixed-width card."""
    words = content.split()
    if not words:
        return []
    lines: list[str] = []
    current = words[0]
    for word in words[1:]:
        candidate = f"{current} {word}"
        if measure(candidate, size, weight) <= max_width:
            current = candidate
        else:
            lines.append(current)
            current = word
            if len(lines) == max_lines:
                break
    if len(lines) < max_lines:
        lines.append(current)

    # Ellipsize the last line when the content did not fit completely.
    if len(lines) == max_lines:
        consumed = sum(len(line) for line in lines)
        if consumed < len(content.replace(" ", "")) - 1 or measure(lines[-1], size, weight) > max_width:
            while lines[-1] and measure(lines[-1] + "…", size, weight) > max_width:
                lines[-1] = lines[-1][:-1].rstrip()
            lines[-1] = lines[-1].rstrip() + "…"
    return lines


def data_uri(path: Path) -> str:
    """Embed an asset as a PNG data URI (WebP is converted for SVG renderers)."""
    from PIL import Image

    with Image.open(path) as image:
        image = image.convert("RGB")
        buffer = io.BytesIO()
        image.save(buffer, format="PNG", optimize=True)
    encoded = base64.b64encode(buffer.getvalue()).decode("ascii")
    return f"data:image/png;base64,{encoded}"


def image(svg: Svg, path: Path, x: float, y: float, w: float, h: float, rx: float) -> None:
    clip = svg.clip_rect(x, y, w, h, rx)
    svg.add(
        f'<image x="{x:.3f}" y="{y:.3f}" width="{w:.3f}" height="{h:.3f}" '
        f'clip-path="url(#{clip})" preserveAspectRatio="xMidYMid slice" '
        f'href="{data_uri(path)}"/>'
    )


# --------------------------------------------------------------------------- #
# Vector glyphs, mirrored from RecoveryCatalog.kt Glyph()
# --------------------------------------------------------------------------- #

GLYPH_STROKE = 1.6


def glyph(kind: str, x: float, y: float, size: float, color: str) -> str:
    """Render one of the app's 24x24 stroked glyphs."""
    scale = size / 24.0
    strokes: list[str] = []
    fills: list[str] = []

    def line(x1: float, y1: float, x2: float, y2: float) -> None:
        strokes.append(
            f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{color}" '
            f'stroke-width="{GLYPH_STROKE}" stroke-linecap="round"/>'
        )

    def circle(cx: float, cy: float, r: float) -> None:
        strokes.append(
            f'<circle cx="{cx}" cy="{cy}" r="{r}" fill="none" stroke="{color}" '
            f'stroke-width="{GLYPH_STROKE}"/>'
        )

    def path(d: str) -> None:
        strokes.append(
            f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{GLYPH_STROKE}" '
            f'stroke-linejoin="round"/>'
        )

    def filled(d: str) -> None:
        fills.append(f'<path d="{d}" fill="{color}"/>')

    if kind == "search":
        circle(10, 10, 7)
        line(15, 15, 22, 22)
    elif kind == "add":
        line(12, 3, 12, 21)
        line(3, 12, 21, 12)
    elif kind == "home":
        path("M2 11 L12 2 L22 11 L22 22 L15 22 L15 14 L9 14 L9 22 L2 22 Z")
    elif kind == "folder":
        path("M2 6 L9 6 L12 9 L22 9 L22 21 L2 21 Z")
    elif kind == "star":
        path("M12 1 L15 9 L23 12 L15 15 L12 23 L9 15 L1 12 L9 9 Z")
    elif kind == "more":
        for dot_y in (5, 12, 19):
            filled(f"M12 {dot_y - 1.6} a1.6 1.6 0 1 0 0.01 0 Z")
    elif kind == "tune":
        for line_y, stop in ((6, 8), (12, 16), (18, 10)):
            line(3, line_y, stop - 2.5, line_y)
            line(stop + 2.5, line_y, 21, line_y)
            circle(stop, line_y, 2.3)
    elif kind == "feed":
        path("M3 4 h18 v16 h-18 Z")
        line(7, 9, 18, 9)
        line(7, 14, 18, 14)
        filled("M5 7.7 a1.3 1.3 0 1 0 0.01 0 Z")
        filled("M5 12.7 a1.3 1.3 0 1 0 0.01 0 Z")
    elif kind == "list":
        for row_y in (3, 10, 17):
            path(f"M2 {row_y} h4 v4 h-4 Z")
            line(10, row_y + 2, 23, row_y + 2)
    elif kind in ("grid2", "grid3"):
        count = 2 if kind == "grid2" else 3
        cell = 8 if count == 2 else 4.5
        gap = 2.5
        start = (24 - count * cell - (count - 1) * gap) / 2
        for gx in range(count):
            for gy in range(count):
                cx = start + gx * (cell + gap)
                cy = start + gy * (cell + gap)
                path(f"M{cx} {cy} h{cell} v{cell} h-{cell} Z")
    else:
        raise PreviewError(f"unsupported glyph: {kind}")

    body = "".join(fills) + "".join(strokes)
    return (
        f'<g transform="translate({x:.3f},{y:.3f}) scale({scale:.5f})">{body}</g>'
    )


# --------------------------------------------------------------------------- #
# Screen composition
# --------------------------------------------------------------------------- #


@dataclass
class Card:
    """One catalogue card.

    ``title`` is optional on purpose: the production rule in
    ``showCatalogDescription`` is that an entry which already carries a
    catalogue title does not additionally render its description.
    """

    title: str | None
    description: str
    source: str
    image: str
    badge: str | None = None


@dataclass
class TopicTile:
    label: str
    cover: str
    base: str
    active: bool = False


def build_preview() -> str:
    theme_source = _read(RECOVERY_THEME)
    glass_source = _read(CATALOG_GLASS)
    palette = parse_palette(theme_source)
    glass = parse_glass_colors(glass_source)

    ink = palette["Ink"]
    muted = palette["Muted"]
    accent = palette["Accent"]
    surface = palette["Surface"]
    soft = palette["Soft"]
    selected = palette["Selected"]
    border = palette["Border"]

    svg = Svg(
        width=VIEWPORT_DP * RENDER_SCALE,
        height=VIEWPORT_HEIGHT_DP * RENDER_SCALE,
        parts=[],
        defs=[],
    )

    # Page background: catalogPage vertical gradient.
    svg.define(
        f'<linearGradient id="page" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="{glass["page"][0]}"/>'
        f'<stop offset="0.5" stop-color="{glass["page"][1]}"/>'
        f'<stop offset="1" stop-color="{glass["page"][2]}"/>'
        f"</linearGradient>"
    )
    svg.define(
        f'<linearGradient id="glass" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="#ffffff" stop-opacity="0.66"/>'
        f'<stop offset="1" stop-color="{surface}" stop-opacity="0.65"/>'
        f"</linearGradient>"
    )
    svg.define(
        f'<linearGradient id="highlight" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="#3269A9"/>'
        f'<stop offset="1" stop-color="#28558B"/>'
        f"</linearGradient>"
    )
    svg.define(
        f'<linearGradient id="topicFade" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="#000000" stop-opacity="0"/>'
        f'<stop offset="1" stop-color="#000000" stop-opacity="0.62"/>'
        f"</linearGradient>"
    )

    svg.add(rect(0, 0, VIEWPORT_DP, VIEWPORT_HEIGHT_DP, 0, "url(#page)"))

    # ---------------------------------------------------------------- brand row
    header_height = 56.0
    svg.add(
        rect(3, 11, 34, 34, 10, "none")
    )
    svg.add(
        f'<g transform="translate(3,11) scale(34/48)">'
        f'<path d="M20,2Q24,0 28,2L42,10Q46,12 46,17V31Q46,36 42,38L28,46Q24,48 20,46L6,38Q2,36 2,31V17Q2,12 6,10Z" fill="#0873DE"/>'
        f'<path d="M20,2Q24,0 28,2L32,4V20L24,25L16,20V4Z" fill="#35AEF4"/>'
        f'<path d="M32,4L42,10Q46,12 46,17V23L32,30L24,25L32,20Z" fill="#1895EC"/>'
        f'<path d="M2,17Q2,12 6,10L16,4V20L24,25L16,30L2,23Z" fill="#005ABB"/>'
        f'<path d="M46,23V31Q46,36 42,38L34,43L24,37V25L32,30Z" fill="#0670D7"/>'
        f'<path d="M2,23L16,30L24,25V37L14,43L6,38Q2,36 2,31Z" fill="#168FF0"/>'
        f'<path d="M14,43L24,37L34,43L28,46Q24,48 20,46Z" fill="#239DF3"/>'
        f'<path d="M24,17L32,22V28L24,33L16,28V22Z" fill="#F0F8FF"/>'
        f'<path d="M16,22L24,27L32,22V28L24,33L16,28Z" fill="#CDE8FC"/>'
        f"</g>"
    )
    svg.add(text(46, baseline(8, 20, 23), "Knowledge Hub", 20, ink, "700"))
    svg.add(text(46, baseline(31, 11, 14), "Ваша интеллектуальная медиатека", 11, muted))
    svg.add(glyph("more", VIEWPORT_DP - 27, 14, 24, muted))

    # --------------------------------------------------------------- topic rail
    rail_y = header_height + 1
    tile_gap = 5.0
    tile_width = (VIEWPORT_DP - tile_gap * 3) / 4
    tile_height = min(max(tile_width * 1.13, 74.0), 124.0)
    topics = [
        TopicTile("Все темы", "topic_cover_all.webp", "#213F69", True),
        TopicTile("Дизайн", "topic_cover_design.webp", "#2C3E5C"),
        TopicTile("Путешествия", "topic_cover_travel.webp", "#2C3E5C"),
        TopicTile("Рецепты", "topic_cover_food.webp", "#2C3E5C"),
    ]
    for index, topic in enumerate(topics):
        x = index * (tile_width + tile_gap)
        svg.add(rect(x, rail_y, tile_width, tile_height, 11, topic.base))
        cover_path = find_drawable(ROOT, topic.cover)
        if cover_path is not None:
            image(svg, cover_path, x, rail_y, tile_width, tile_height, 11)
        svg.add(
            rect(
                x,
                rail_y,
                tile_width,
                tile_height,
                11,
                "none",
                selected if topic.active else "#ffffff",
                2 if topic.active else 1,
            )
        )
        svg.add(rect(x, rail_y + tile_height - 26, tile_width, 26, 0, "url(#topicFade)"))
        svg.add(
            text(
                x + tile_width / 2,
                baseline(rail_y + tile_height - 21, 12, 16),
                topic.label,
                12,
                "#FFFFFF",
                "500",
                "middle",
            )
        )

    rail_bottom = rail_y + tile_height + 6

    # -------------------------------------------------------------- source rail
    slot = 48.0
    source_y = rail_bottom + 2
    sources = [
        ("Все", "#213F69", "В", True),
        ("Instagram", "#E94677", "I", False),
        ("YouTube", "#FF0033", "Y", False),
        ("Pinterest", "#E60023", "P", False),
        ("X", "#000000", "X", False),
        ("Telegram", "#249BD7", "T", False),
        ("VC", "#000000", "vc", False),
        ("Internet", "#52647A", "I", False),
    ]
    badge = 28.0
    for index, (label, color, letter, active) in enumerate(sources):
        center = index * slot + slot / 2
        svg.add(
            f'<circle cx="{center:.3f}" cy="{source_y + 24:.3f}" r="{badge / 2:.3f}" fill="{color}"/>'
        )
        svg.add(
            text(
                center,
                baseline(source_y + 24 - 8, 13, 13),
                letter,
                13,
                "#FFFFFF",
                "700",
                "middle",
            )
        )
        if active:
            svg.add(
                rect(center - 10, source_y + 41, 20, 2, 1, accent)
            )

    # ------------------------------------------------------------ sticky controls
    controls_y = source_y + 48
    controls_height = 40.0
    svg.add(rect(0, controls_y, VIEWPORT_DP, controls_height, 0, glass["frost"]))
    svg.add(text(10, baseline(controls_y + 2, 12, 14), "Все темы", 12, ink, "500"))
    svg.add(text(10, baseline(controls_y + 17, 10, 13), "128 материалов", 10, muted))

    layout_icons = ("feed", "list", "grid2", "grid3")
    for index, icon in enumerate(layout_icons):
        icon_x = 200 + index * 36
        active = index == 3
        if active:
            svg.add(rect(icon_x + 3, controls_y + 6, 30, 28, 10, selected))
        svg.add(glyph(icon, icon_x + 9, controls_y + 11, 17, accent if active else muted))
    svg.add(rect(344, controls_y, 40, 40, 10, "none"))
    svg.add(glyph("tune", 353, controls_y + 11, 18, muted))

    # --------------------------------------------------------------- material grid
    grid_top = controls_y + controls_height
    gutter = 10.0
    column_gap = 7.0
    card_width = (VIEWPORT_DP - gutter * 2 - column_gap) / 2
    preview_height = card_width * 4 / 5

    cards = [
        Card(
            "Хороший дизайн — лучшее мышление",
            "Разбор того, почему визуальная ясность важнее декоративности.",
            "Instagram",
            "home_good_design.png",
        ),
        Card(
            "Горы учат видеть главное",
            "Небольшая заметка о внимательности и тишине.",
            "Instagram",
            "home_mountains.png",
        ),
        Card(
            "Утренние ритуалы и красивая подача",
            "Как начать день без спешки и лишних решений.",
            "YouTube",
            "home_morning.png",
            "12:40",
        ),
        Card(
            None,
            "Маленькие шаги — большие изменения.",
            "Pinterest",
            "home_small_steps.png",
        ),
        Card(
            "Эскизы и идеи для новых проектов",
            "Черновики, которые ждут своего часа.",
            "Pinterest",
            "home_sketches.png",
        ),
        Card(
            None,
            "Рабочее пространство, которое вдохновляет. Свет, порядок и всё, "
            "что помогает работать, а не отвлекаться.",
            "Instagram",
            "home_workspace.png",
        ),
    ]

    card_y = grid_top + 6
    bottom_height = 63.0
    bottom_limit = VIEWPORT_HEIGHT_DP - bottom_height
    title_size, title_line = 13.0, 16.0
    body_size, body_line = 14.0, 20.0
    meta_size, meta_line = 11.0, 14.0
    inner_width = card_width - 6 - 2

    # Measure every card first so a row can advance by its tallest member.
    measurements = []
    for card in cards:
        title_lines = (
            wrap(card.title, title_size, "500", inner_width, 3) if card.title else []
        )
        body_lines = (
            [] if card.title else wrap(card.description, body_size, "400", inner_width, 3)
        )
        body_height = len(title_lines) * title_line + len(body_lines) * body_line + meta_line
        measurements.append((card, title_lines, body_lines, preview_height + 3 + body_height + 4))

    row_top = card_y
    row_height = 0.0
    column = 0
    for card, title_lines, body_lines, card_height in measurements:
        x = gutter + column * (card_width + column_gap)
        y = row_top
        if y + card_height > bottom_limit:
            break

        svg.add(rect(x, y, card_width, card_height, 14, "url(#glass)"))
        card_image = find_drawable(ROOT, card.image)
        if card_image is not None:
            image(svg, card_image, x, y, card_width, preview_height, 14)
        svg.add(rect(x, y, card_width, card_height, 14, "none", "#ffffff", 1, 0.91))
        if card.badge:
            svg.add(rect(x + card_width - 46, y + preview_height - 24, 40, 17, 4, "#172438"))
            svg.add(
                text(
                    x + card_width - 26,
                    baseline(y + preview_height - 19, 9, 12),
                    card.badge,
                    9,
                    "#FFFFFF",
                    "500",
                    "middle",
                )
            )

        cursor = y + preview_height + 3
        for line in title_lines:
            svg.add(text(x + 6, baseline(cursor, title_size, title_line), line, title_size, ink, "500"))
            cursor += title_line
        for line in body_lines:
            svg.add(text(x + 6, baseline(cursor, body_size, body_line), line, body_size, muted))
            cursor += body_line
        svg.add(
            text(
                x + 6,
                baseline(cursor, meta_size, meta_line),
                f"{card.source} · 2 ч.",
                meta_size,
                muted,
            )
        )

        row_height = max(row_height, card_height)
        column += 1
        if column == 2:
            column = 0
            row_top += row_height + 6
            row_height = 0.0

    # ----------------------------------------------------------------- bottom bar
    bottom_top = VIEWPORT_HEIGHT_DP - bottom_height
    svg.add(rect(0, bottom_top, VIEWPORT_DP, bottom_height, 0, glass["frost"]))
    svg.add(rect(5, bottom_top + 4, VIEWPORT_DP - 10, 55, 26, "url(#glass)"))
    svg.add(rect(5, bottom_top + 4, VIEWPORT_DP - 10, 55, 26, "none", "#ffffff", 1, 0.91))

    destinations = (
        ("Библиотека", "home"),
        ("Коллекции", "folder"),
        ("Добавить", "add"),
        ("Поиск", "search"),
        ("AI", "star"),
    )
    column_width = (VIEWPORT_DP - 10 - 8) / 5
    for index, (label, icon) in enumerate(destinations):
        center = 5 + 4 + column_width * index + column_width / 2
        primary = icon == "add"
        active = label == "Библиотека"
        if primary:
            svg.add(
                f'<circle cx="{center:.3f}" cy="{bottom_top + 26:.3f}" r="25" fill="url(#highlight)"/>'
            )
            svg.add(
                f'<circle cx="{center:.3f}" cy="{bottom_top + 26:.3f}" r="25" fill="none" '
                f'stroke="#B9DCFF" stroke-width="1"/>'
            )
            svg.add(glyph(icon, center - 15, bottom_top + 11, 30, "#FFFFFF"))
            continue
        tint = accent if active else muted
        if active:
            svg.add(
                rect(center - 19.5, bottom_top + 6, 39, 26, 12, soft)
            )
        svg.add(glyph(icon, center - 10.5, bottom_top + 8.5, 21, tint))
        svg.add(
            text(center, baseline(bottom_top + 38, 12, 16), label, 12, tint, "500", "middle")
        )

    return svg.render()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("build/preview/production-home.svg"))
    args = parser.parse_args()

    svg = build_preview()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(svg, encoding="utf-8")
    print(f"wrote {args.out} ({len(svg)} bytes)")


if __name__ == "__main__":
    main()
