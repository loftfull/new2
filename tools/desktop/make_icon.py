#!/usr/bin/env python3
"""Render the app's launcher icon into a Windows .ico for the desktop shortcut.

The shortcut must not carry a decorative icon invented beside the app. This
reads the real sources - the adaptive icon's background colour from
res/values/colors.xml and the foreground paths from
res/drawable/ic_launcher_foreground.xml - and rasterises them, so the button on
the desktop is the same mark Android will draw on the launcher.

Only the path commands the project's own vector actually uses are supported
(M, m, L, l, H, h, V, v, Z, z). An unsupported command is a hard error rather
than a silently dropped shape: a wrong icon would misrepresent the app.

Stdlib only - zlib for the PNG payloads, struct for the ICO container. No
imaging library is available in the environment this was written in, and adding
one to render two polygons would not be worth the dependency.

Run: python3 tools/desktop/make_icon.py
Writes: tools/desktop/inspira.ico
"""
from __future__ import annotations

import re
import struct
import sys
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FOREGROUND = ROOT / "app/src/main/res/drawable/ic_launcher_foreground.xml"
ADAPTIVE = ROOT / "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml"
COLORS = ROOT / "app/src/main/res/values/colors.xml"
OUT = ROOT / "tools/desktop/inspira.ico"

SIZES = (16, 32, 48, 64, 128, 256)
SUPERSAMPLE = 4


def parse_color(text: str) -> tuple[int, int, int, int]:
    t = text.strip().lstrip("#")
    if len(t) == 6:
        r, g, b = (int(t[i:i + 2], 16) for i in (0, 2, 4))
        return r, g, b, 255
    if len(t) == 8:                                    # Android is #AARRGGBB
        a, r, g, b = (int(t[i:i + 2], 16) for i in (0, 2, 4, 6))
        return r, g, b, a
    raise ValueError(f"не распознан цвет: {text!r}")


def background_color() -> tuple[int, int, int, int]:
    adaptive = ADAPTIVE.read_text(encoding="utf-8")
    m = re.search(r'<background[^>]*android:drawable="@color/(\w+)"', adaptive)
    if not m:
        raise SystemExit("adaptive icon не ссылается на @color для фона")
    name = m.group(1)
    colors = COLORS.read_text(encoding="utf-8")
    cm = re.search(rf'<color name="{name}">([^<]+)</color>', colors)
    if not cm:
        raise SystemExit(f"цвет @color/{name} не объявлен в colors.xml")
    return parse_color(cm.group(1))


def parse_vector() -> tuple[float, float, list[tuple[tuple[int, int, int, int], list[tuple[float, float]]]]]:
    text = FOREGROUND.read_text(encoding="utf-8")
    vw = float(re.search(r'android:viewportWidth="([\d.]+)"', text).group(1))
    vh = float(re.search(r'android:viewportHeight="([\d.]+)"', text).group(1))
    shapes = []
    for block in re.findall(r"<path\b(.*?)/>", text, re.S):
        fill = re.search(r'android:fillColor="([^"]+)"', block)
        data = re.search(r'android:pathData="([^"]+)"', block)
        if not (fill and data):
            raise SystemExit("у <path> нет fillColor или pathData")
        shapes.append((parse_color(fill.group(1)), path_to_polygon(data.group(1))))
    if not shapes:
        raise SystemExit("в векторе нет ни одного <path>")
    return vw, vh, shapes


TOKEN = re.compile(r"([MmLlHhVvZz])|(-?\d*\.?\d+)")


def path_to_polygon(d: str) -> list[tuple[float, float]]:
    pts: list[tuple[float, float]] = []
    x = y = 0.0
    cmd = ""
    nums: list[float] = []
    tokens = [(m.group(1), m.group(2)) for m in TOKEN.finditer(d)]

    def flush() -> None:
        nonlocal x, y, nums
        if not cmd:
            if nums:
                raise SystemExit(f"числа без команды в pathData: {d!r}")
            return
        if cmd in "Mm":
            for i in range(0, len(nums), 2):
                dx, dy = nums[i], nums[i + 1]
                x, y = (dx, dy) if cmd == "M" else (x + dx, y + dy)
                pts.append((x, y))
        elif cmd in "Ll":
            for i in range(0, len(nums), 2):
                dx, dy = nums[i], nums[i + 1]
                x, y = (dx, dy) if cmd == "L" else (x + dx, y + dy)
                pts.append((x, y))
        elif cmd in "Hh":
            for dx in nums:
                x = dx if cmd == "H" else x + dx
                pts.append((x, y))
        elif cmd in "Vv":
            for dy in nums:
                y = dy if cmd == "V" else y + dy
                pts.append((x, y))
        elif cmd in "Zz":
            if nums:
                raise SystemExit("у Z есть аргументы")
        else:
            raise SystemExit(
                f"команда {cmd!r} в pathData не поддерживается этим рендерером; "
                "расширьте make_icon.py, не подменяйте иконку")
        nums = []

    for letter, number in tokens:
        if letter:
            flush()
            cmd = letter
        else:
            nums.append(float(number))
    flush()
    return pts


def fill_polygon(cov: list[list[int]], poly: list[tuple[float, float]],
                 side: int, scale: float) -> None:
    """Even-odd scanline fill into a supersampled coverage grid."""
    if len(poly) < 3:
        return
    edges = []
    for i in range(len(poly)):
        x0, y0 = poly[i]
        x1, y1 = poly[(i + 1) % len(poly)]
        if y0 != y1:
            edges.append((x0 * scale, y0 * scale, x1 * scale, y1 * scale))
    for py in range(side):
        yc = py + 0.5
        xs = []
        for x0, y0, x1, y1 in edges:
            if (y0 <= yc < y1) or (y1 <= yc < y0):
                xs.append(x0 + (yc - y0) * (x1 - x0) / (y1 - y0))
        xs.sort()
        for i in range(0, len(xs) - 1, 2):
            a = max(0, int(xs[i] + 0.5))
            b = min(side, int(xs[i + 1] + 0.5))
            row = cov[py]
            for px in range(a, b):
                row[px] = 1


def over(dst: tuple[int, int, int, int], src: tuple[int, int, int, int]
         ) -> tuple[int, int, int, int]:
    sa = src[3] / 255
    if sa >= 1:
        return src
    return tuple(round(src[i] * sa + dst[i] * (1 - sa)) for i in range(3)) + (255,)


def render(size: int, bg: tuple[int, int, int, int], vw: float, vh: float,
           shapes) -> bytes:
    side = size * SUPERSAMPLE
    scale = side / vw
    if vw != vh:
        raise SystemExit("неквадратный viewport не поддерживается")
    pix = [[bg for _ in range(side)] for _ in range(side)]
    for color, poly in shapes:
        cov = [[0] * side for _ in range(side)]
        fill_polygon(cov, poly, side, scale)
        for py in range(side):
            crow, prow = cov[py], pix[py]
            for px in range(side):
                if crow[px]:
                    prow[px] = over(prow[px], color)
    # box-downsample the supersampled image
    raw = bytearray()
    n = SUPERSAMPLE * SUPERSAMPLE
    for y in range(size):
        raw.append(0)                                   # PNG filter: none
        for x in range(size):
            r = g = b = a = 0
            for dy in range(SUPERSAMPLE):
                row = pix[y * SUPERSAMPLE + dy]
                for dx in range(SUPERSAMPLE):
                    p = row[x * SUPERSAMPLE + dx]
                    r += p[0]; g += p[1]; b += p[2]; a += p[3]
            raw += bytes((r // n, g // n, b // n, a // n))
    return png(size, size, bytes(raw))


def chunk(tag: bytes, data: bytes) -> bytes:
    return (struct.pack(">I", len(data)) + tag + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))


def png(width: int, height: int, raw: bytes) -> bytes:
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def ico(images: list[tuple[int, bytes]]) -> bytes:
    header = struct.pack("<HHH", 0, 1, len(images))
    offset = 6 + 16 * len(images)
    entries, payload = b"", b""
    for size, data in images:
        entries += struct.pack("<BBBBHHII",
                               0 if size >= 256 else size,
                               0 if size >= 256 else size,
                               0, 0, 1, 32, len(data), offset)
        payload += data
        offset += len(data)
    return header + entries + payload


def main() -> int:
    bg = background_color()
    vw, vh, shapes = parse_vector()
    print(f"viewport {vw:g}x{vh:g}, фон {bg}, фигур {len(shapes)}")
    images = [(s, render(s, bg, vw, vh, shapes)) for s in SIZES]
    OUT.write_bytes(ico(images))
    print(f"записано {OUT.relative_to(ROOT)}: {OUT.stat().st_size} байт, "
          f"размеры {', '.join(str(s) for s in SIZES)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
