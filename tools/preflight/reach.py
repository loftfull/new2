#!/usr/bin/env python3
"""Project symbols used in a file but not reachable from it.

A project-declared name is reachable from a file only if it is declared in the
same package, imported explicitly, or covered by a star import of its package.
Anything else is a guaranteed "Unresolved reference" from the compiler.

Only names the project itself declares are considered, so framework and stdlib
symbols never enter the check and cannot produce noise.

A name declared anywhere in the file, at any nesting level, is treated as
shadowing rather than as a usage: InspiraTypography declares a member `val Tag`
while com.inspira.app.domain declares a class `Tag`, and reading that member as
a usage of the domain class was this check's one false positive.

Mutation-tested: deleting `import com.inspira.app.data.SavedLibrarySort` from
InspiraApp.kt turns the run red.

Run: python3 tools/preflight/reach.py app/src/main/java
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from calls import mask  # noqa: E402

TOP_DECL = re.compile(
    r"^(?:@\w+(?:\([^)]*\))?\s*)*"
    r"(?:public |internal |private |open |abstract |sealed |data |value |enum |annotation |inline |expect |actual )*"
    r"(?:class|interface|object|fun|val|var|typealias)\s+"
    r"(?:<[^>\n]*>\s*)?([A-Za-z_]\w*)",
    re.M,
)
ANY_DECL = re.compile(
    r"^[ \t]*(?:@\w+(?:\([^)]*\))?\s*)*"
    r"(?:public |internal |private |protected |open |override |abstract |sealed |data |value |enum |annotation |inline |expect |actual |companion |const |lateinit )*"
    r"(?:class|interface|object|fun|val|var|typealias)\s+"
    r"(?:<[^>\n]*>\s*)?([A-Za-z_]\w*)",
    re.M,
)
PKG = re.compile(r"^\s*package\s+([\w.]+)", re.M)
IMPORT = re.compile(r"^\s*import\s+([\w.]+)(\.\*)?", re.M)
# Members are declared indented; top level starts at column 0.
TOP_LEVEL_ONLY = re.compile(r"^(?=\S)", re.M)


def top_level_decls(masked: str) -> set[str]:
    names = set()
    for m in TOP_DECL.finditer(masked):
        # only column-0 declarations are top level
        line_start = masked.rfind("\n", 0, m.start()) + 1
        if m.start() == line_start:
            names.add(m.group(1))
    return names


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/java")
    files = sorted(root.rglob("*.kt"))
    parsed = []
    owners: dict[str, set[str]] = {}       # name -> packages declaring it
    for f in files:
        masked = mask(f.read_text(encoding="utf-8"))
        pm = PKG.search(masked)
        pkg = pm.group(1) if pm else ""
        decls = top_level_decls(masked)
        # Any declaration in the file, at any nesting level, shadows the name
        # locally; treating it as a usage would be a false positive.
        local = {m.group(1) for m in ANY_DECL.finditer(masked)}
        for d in decls:
            owners.setdefault(d, set()).add(pkg)
        parsed.append((f, pkg, masked, decls | local))

    print(f"файлов: {len(files)}   проектных top-level имён: {len(owners)}")

    problems = []
    for f, pkg, masked, decls in parsed:
        imported: set[str] = set()
        star_pkgs: set[str] = set()
        for m in IMPORT.finditer(masked):
            path, star = m.group(1), m.group(2)
            if star:
                star_pkgs.add(path)
            else:
                imported.add(path.rsplit(".", 1)[1])
        body = masked[masked.find("\n", masked.rfind("import ")) + 1:] if "import " in masked else masked
        used = set(re.findall(r"(?<![.\w])([A-Za-z_]\w*)", body))
        for name in sorted(used & owners.keys()):
            if name in decls or name in imported:
                continue
            declaring = owners[name]
            if pkg in declaring:
                continue
            if declaring & star_pkgs:
                continue
            problems.append((f, name, sorted(declaring), pkg))

    print("\n=== проектные символы, недостижимые из файла ===")
    if not problems:
        print("нет")
    for f, name, declaring, pkg in problems:
        print(f"  {f}  использует {name}, объявлен в {declaring}, файл в пакете {pkg}")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
