#!/usr/bin/env python3
"""Static checks for the .cmd scripts, which cannot be executed where they are
written (Linux container, no cmd, no PowerShell).

Three defects shipped in build-apk.cmd before it was ever run, two of them
structural, so these are checked rather than trusted:

  1. every `goto :label` / `call :label` target exists
  2. no `goto` out of a parenthesised block with statements still after it -
     the jump abandons them. A `goto` that IS the block's last statement is the
     normal idiom (an early exit, or the only way to break a `for` loop), and
     flagging it was this linter's own false positive on all four sites in
     build-apk.cmd, found by reading them rather than by trusting the rule
  3. CRLF line endings, and no BOM (cmd echoes a BOM as stray characters)

A .ps1 is checked for the opposite BOM rule: Windows PowerShell 5.1 reads a
BOM-less script in the system ANSI codepage and mangles non-ASCII text.

This proves structure, not behaviour. Only a Windows machine proves behaviour.

Run: python3 tools/preflight/batch_lint.py [paths...]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULTS = ["build-apk.cmd", "tools/desktop/Inspira.cmd",
            "tools/desktop/install-desktop-shortcut.cmd",
            "tools/desktop/install-desktop-shortcut.ps1"]
BOM = b"\xef\xbb\xbf"
LABEL = re.compile(r"\b(?:goto|call)\s+:(\w+)")


def strip_escapes(line: str) -> str:
    """cmd escapes a literal paren as ^( - those must not count as brackets."""
    return re.sub(r"\^.", "", line)


def check(path: Path) -> list[str]:
    out: list[str] = []
    raw = path.read_bytes()
    is_ps1 = path.suffix.lower() == ".ps1"

    if is_ps1 and not raw.startswith(BOM):
        out.append("нет BOM: PowerShell 5.1 прочитает кириллицу в ANSI и испортит её")
    if not is_ps1 and raw.startswith(BOM):
        out.append("есть BOM: cmd напечатает его мусором в первой строке")

    body = raw[len(BOM):] if raw.startswith(BOM) else raw
    if b"\r\n" not in body:
        out.append("нет ни одной строки CRLF")
    elif b"\n" in body.replace(b"\r\n", b""):
        out.append("смешанные переводы строк: есть LF без CR")

    if is_ps1:
        return out

    text = body.decode("utf-8").replace("\r\n", "\n")
    lines = text.split("\n")
    labels = {
        l.strip()[1:].split()[0]
        for l in lines
        if l.strip().startswith(":") and not l.strip().startswith("::") and len(l.strip()) > 1
    }
    def executable(line: str) -> bool:
        t = line.strip()
        return bool(t) and not t.upper().startswith("REM") and not t.startswith("::")

    codes = [strip_escapes(l) for l in lines]
    depths = []
    depth = 0
    for code in codes:
        depths.append(depth)
        if executable(code):
            depth = max(0, depth + code.count("(") - code.count(")"))

    for i, (line, code) in enumerate(zip(lines, codes), 1):
        if not executable(line):
            continue
        for m in LABEL.finditer(code):
            if m.group(1) not in labels:
                out.append(f"строка {i}: метки :{m.group(1)} не существует")
        if depths[i - 1] > 0 and re.search(r"\bgoto\s+:", code):
            level = depths[i - 1]
            # Statements left in the block after the jump are what makes the
            # jump a bug; a goto that closes out the block is the idiom.
            for j in range(i, len(codes)):
                if not executable(codes[j]):
                    continue
                if depths[j] < level:
                    break
                stripped = codes[j].strip()
                if stripped.lstrip(") ").strip() == "":
                    continue
                out.append(f"строка {i}: goto изнутри блока, после него ещё есть "
                           f"операторы (строка {j + 1})")
                break
    depth = depths[-1] if depths else 0
    for code in codes[-1:]:
        if executable(code):
            depth = max(0, depth + code.count("(") - code.count(")"))
    if depth != 0:
        out.append(f"несбалансированные скобки: остаток {depth}")
    return out


def main() -> int:
    targets = sys.argv[1:] or DEFAULTS
    bad = 0
    for name in targets:
        p = (ROOT / name) if not Path(name).is_absolute() else Path(name)
        if not p.exists():
            print(f"{name}: НЕТ ФАЙЛА")
            bad += 1
            continue
        problems = check(p)
        print(f"{name}: {'OK' if not problems else 'ПРОБЛЕМЫ'}")
        for x in problems:
            print(f"    {x}")
        bad += bool(problems)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
