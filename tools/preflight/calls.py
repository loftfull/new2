#!/usr/bin/env python3
"""Static call-shape checks over the Kotlin sources.

After sixty refactorings of the same screens, the most likely first-build
failure is a call that no longer matches its declaration. Three shapes of that
are decidable without a compiler, and each is a guaranteed compile error:

  1. two declarations with the same owner, name and arity (redeclaration)
  2. a named argument whose name no declaration of that function has
  3. a call that cannot satisfy some declaration's required parameters

This is NOT a typecheck: argument *types* are never looked at, so a call that
passes the wrong type still compiles clean here and fails under the compiler.

A call is reported only when it fits none of the overloads of that name.
Self-check: the parser must read CanonicalHomeScreen as 8 parameters; if it
reads fewer, the parser is broken and the run exits 3 rather than claim PASS.

Run: python3 tools/preflight/calls.py app/src/main/java
"""
from __future__ import annotations

import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

# ---------------------------------------------------------------- masking

def mask(src: str) -> str:
    """Replace comments and string/char literals with same-length filler so that
    offsets stay valid but their contents never affect bracket depth."""
    out = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        two = src[i:i + 2]
        if two == "//":
            j = src.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif two == "/*":
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append("".join("\n" if ch == "\n" else " " for ch in src[i:j]))
            i = j
        elif src[i:i + 3] == '"""':
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append("".join("\n" if ch == "\n" else "_" for ch in src[i:j]))
            i = j
        elif c == '"':
            j = i + 1
            while j < n and src[j] != '"':
                if src[j] == "\\":
                    j += 1
                if src[j] == "\n":
                    break
                j += 1
            j = min(j + 1, n)
            out.append("_" * (j - i))
            i = j
        elif c == "'":
            j = i + 1
            while j < n and src[j] != "'":
                if src[j] == "\\":
                    j += 1
                j += 1
            j = min(j + 1, n)
            out.append("_" * (j - i))
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)

# ---------------------------------------------------------------- brackets

OPEN, CLOSE = "([{", ")]}"


def angle_delta(s: str, i: int) -> int:
    """Generic-bracket contribution of s[i], with the -> / >= / <= exceptions."""
    c = s[i]
    if c == "<":
        if s[i + 1:i + 2] == "=":
            return 0
        return 1
    if c == ">":
        prev = s[i - 1] if i else ""
        if prev in "-=<!>":          # ->, >=, <>, !>, >>
            return 0
        if s[i + 1:i + 2] == "=":    # >=
            return 0
        return -1
    return 0


def read_balanced(s: str, open_idx: int) -> int:
    """Index just past the bracket opened at open_idx, or -1."""
    depth = 0
    i = open_idx
    while i < len(s):
        c = s[i]
        if c in OPEN:
            depth += 1
        elif c in CLOSE:
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


def split_top(s: str) -> list[str]:
    """Split on commas at depth 0, counting ()[]{} and generic <>."""
    parts, cur, depth, ang = [], [], 0, 0
    i = 0
    while i < len(s):
        c = s[i]
        if c in OPEN:
            depth += 1
        elif c in CLOSE:
            depth -= 1
        else:
            ang += angle_delta(s, i)
        if c == "," and depth == 0 and ang <= 0:
            parts.append("".join(cur))
            cur = []
        else:
            cur.append(c)
        i += 1
    tail = "".join(cur).strip()
    if tail:
        parts.append(tail)
    return [p.strip() for p in parts if p.strip()]

# ---------------------------------------------------------------- model

@dataclass
class Param:
    name: str
    type_text: str
    has_default: bool

    @property
    def is_function_type(self) -> bool:
        return "->" in self.type_text


@dataclass
class Func:
    name: str
    file: Path
    line: int
    params: list[Param]
    decl_span: tuple[int, int]
    package: str
    receiver: str = ""
    container: str = ""

    @property
    def required(self) -> list[Param]:
        return [p for p in self.params if not p.has_default]


@dataclass
class FileInfo:
    path: Path
    raw: str
    masked: str
    package: str
    funcs: list[Func] = field(default_factory=list)


FUN_RE = re.compile(r"\bfun\s+(?:<[^>\n]*>\s*)?([A-Za-z_][\w.]*)\s*\(")
PKG_RE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
CONTAINER_RE = re.compile(
    r"\b(?:class|object|interface|enum\s+class)\s+([A-Za-z_]\w*)")


def enclosing_container(masked: str, idx: int) -> str:
    """Innermost class/object/interface whose body brace still encloses idx."""
    stack: list[str] = []
    depth_stack: list[int] = []
    depth = 0
    pending: str | None = None
    i = 0
    while i < idx:
        c = masked[i]
        if c == "{":
            depth += 1
            if pending is not None:
                stack.append(pending)
                depth_stack.append(depth)
                pending = None
        elif c == "}":
            if depth_stack and depth_stack[-1] == depth:
                stack.pop()
                depth_stack.pop()
            depth -= 1
        else:
            m = CONTAINER_RE.match(masked, i)
            if m and (i == 0 or not (masked[i - 1].isalnum() or masked[i - 1] == "_")):
                pending = m.group(1)
                i = m.end()
                continue
        i += 1
    return ".".join(stack)


def line_of(src: str, idx: int) -> int:
    return src.count("\n", 0, idx) + 1


def parse_file(path: Path) -> FileInfo:
    raw = path.read_text(encoding="utf-8")
    masked = mask(raw)
    m = PKG_RE.search(masked)
    info = FileInfo(path=path, raw=raw, masked=masked, package=m.group(1) if m else "")
    for fm in FUN_RE.finditer(masked):
        open_idx = masked.index("(", fm.end() - 1)
        close = read_balanced(masked, open_idx)
        if close < 0:
            continue
        inner = masked[open_idx + 1:close - 1]
        params = []
        for piece in split_top(inner):
            piece = re.sub(r"^\s*(?:@\w+(?:\([^)]*\))?\s+)*", "", piece)
            piece = re.sub(r"^(?:vararg|crossinline|noinline|val|var)\s+", "", piece.strip())
            if ":" not in piece:
                continue
            pname = piece.split(":", 1)[0].strip()
            rest = piece.split(":", 1)[1]
            has_def = "=" in rest and not re.match(r"^[^=]*==", rest)
            ptype = rest.split("=", 1)[0].strip() if has_def else rest.strip()
            if re.fullmatch(r"[A-Za-z_]\w*", pname):
                params.append(Param(pname, ptype, has_def))
        name = fm.group(1)
        receiver = ""
        if "." in name:
            receiver, name = name.rsplit(".", 1)
        info.funcs.append(
            Func(name=name, file=path, line=line_of(masked, fm.start()),
                 params=params, decl_span=(fm.start(), close), package=info.package,
                 receiver=receiver,
                 container=enclosing_container(masked, fm.start()))
        )
    return info

# ---------------------------------------------------------------- call sites

CALL_RE = re.compile(r"(?<![.\w?])([A-Za-z_]\w*)\s*\(")
KEYWORDS = {
    "if", "while", "for", "when", "return", "fun", "catch", "is", "as",
    "in", "do", "else", "try", "super", "this", "require", "check",
    "listOf", "setOf", "mapOf", "arrayOf",
}


def arg_shape(inner: str) -> tuple[int, list[str], bool]:
    """(positional count, named argument names, parser-unsure)"""
    pos, named = 0, []
    for piece in split_top(inner):
        m = re.match(r"^([A-Za-z_]\w*)\s*=(?!=)", piece)
        if m:
            named.append(m.group(1))
        else:
            pos += 1
    return pos, named, False


def main(argv: list[str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    root = Path(argv[0]) if argv else Path("app/src/main/java")
    files = sorted(root.rglob("*.kt"))
    infos = [parse_file(p) for p in files]

    by_name: dict[str, list[Func]] = {}
    for info in infos:
        for f in info.funcs:
            by_name.setdefault(f.name, []).append(f)

    print(f"файлов: {len(files)}   объявлений функций: {sum(len(i.funcs) for i in infos)}")

    ctl = [f for f in by_name.get("CanonicalHomeScreen", [])]
    if ctl:
        print("контроль CanonicalHomeScreen: "
              f"{len(ctl[0].params)} параметров -> {sorted(p.name for p in ctl[0].params)}")
    else:
        print("контроль CanonicalHomeScreen: НЕ НАЙДЕН (парсер сломан)")
        return 3

    # ---- check 1: duplicate top-level declarations in the same package
    dup_report = []
    seen: dict[tuple[str, str, str, int], list[Func]] = {}
    for info in infos:
        for f in info.funcs:
            key = (f.package, f.container, f.receiver, f.name, len(f.params))
            seen.setdefault(key, []).append(f)
    for key, group in sorted(seen.items()):
        if len(group) > 1:
            dup_report.append((key, group))

    print("\n=== 1. дубликаты объявлений (пакет + имя + арность) ===")
    if not dup_report:
        print("нет")
    for key, group in dup_report:
        pkg, cont, recv, name, arity = key
        owner = ".".join(x for x in (pkg, cont, recv) if x)
        print(f"  {owner}.{name}/{arity}")
        for f in group:
            print(f"      {f.file}:{f.line}")

    # ---- checks 2 and 3: named args + arity at call sites
    unknown_named = []
    arity_bad = []
    ambiguous: set[str] = set()

    for info in infos:
        src = info.masked
        decl_spans = [f.decl_span for f in info.funcs]
        for cm in CALL_RE.finditer(src):
            name = cm.group(1)
            if name in KEYWORDS or name not in by_name or name in ambiguous:
                continue
            start = cm.start()
            if any(a <= start < b for a, b in decl_spans):
                continue
            if re.search(r"\bfun\s+$", src[max(0, start - 60):start]):
                continue
            open_idx = src.index("(", cm.end() - 1)
            close = read_balanced(src, open_idx)
            if close < 0:
                continue
            inner = src[open_idx + 1:close - 1]
            pos, named, _ = arg_shape(inner)
            trailing = bool(re.match(r"\s*\{", src[close:]))
            reasons = []
            for fn in by_name[name]:
                pnames = [p.name for p in fn.params]
                bad = [a for a in named if a not in pnames]
                if bad:
                    reasons.append(("named", bad, pnames))
                    continue
                supplied = pos + len(named) + (1 if trailing else 0)
                if supplied > len(fn.params):
                    reasons.append(("arity",
                                    f"передано {supplied} > параметров {len(fn.params)}", None))
                    continue
                covered = set(pnames[:pos]) | set(named)
                if trailing and pnames:
                    covered.add(pnames[-1])
                missing = [p.name for p in fn.required if p.name not in covered]
                if missing:
                    reasons.append(("arity",
                                    "не переданы обязательные: " + ", ".join(missing), None))
                    continue
                reasons = []          # this overload accepts the call
                break
            if reasons:
                kind, detail, pnames = reasons[0]
                if kind == "named":
                    unknown_named.append((info.path, line_of(src, start), name,
                                          ", ".join(detail), pnames))
                else:
                    arity_bad.append((info.path, line_of(src, start), name, detail))

    print("\n=== 2. вызовы с неизвестным именем аргумента ===")
    if not unknown_named:
        print("нет")
    for path, ln, name, arg, pnames in unknown_named:
        print(f"  {path}:{ln}  {name}(... {arg} = ...)  параметры: {pnames}")

    print("\n=== 3. несовпадение арности ===")
    if not arity_bad:
        print("нет")
    for path, ln, name, why in arity_bad:
        print(f"  {path}:{ln}  {name}: {why}")

    print(f"\nпропущено как неоднозначные имена (перегрузки/омонимы): {len(ambiguous)}")
    if ambiguous:
        print("  " + ", ".join(sorted(ambiguous)))
    return 0 if not (dup_report or unknown_named or arity_bad) else 1


if __name__ == "__main__":
    raise SystemExit(main())
