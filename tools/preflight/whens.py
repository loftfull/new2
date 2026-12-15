#!/usr/bin/env python3
"""Non-exhaustive `when` expressions over project enums.

A `when` used as an expression must cover every branch or carry an `else`;
when the subject is an enum the compiler requires every entry. Enum entries
have been added to this project's enums more than once (SavedLibraryFilter
gained WITH_COMMENTS, TagOverviewMode was introduced), and each addition turns
every exhaustive `when` over that enum into a compile error.

Only project-declared enums are checked, and a `when` is checked only when the
branch labels identify exactly one project enum. Anything less certain is left
alone rather than guessed at.

Of 24 `when` sites on this branch, 12 are in expression position and 9 identify
a project enum; the other three are over String or over the sealed
ContentState, which this check does not read.

Mutation-tested: deleting the SavedLibraryFilter.VIDEO branch from
filterSavedLibrary turns the run red.

Run: python3 tools/preflight/whens.py app/src/main/java
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from calls import mask, read_balanced, split_top  # noqa: E402

ENUM = re.compile(r"\benum\s+class\s+([A-Za-z_]\w*)")
EXPR_BEFORE = re.compile(r"(?:[=(,]|->|\breturn|\bis)\s*$")


def enum_entries(masked: str, start: int) -> tuple[str, set[str]] | None:
    """Entries of the enum whose `enum class` keyword starts at `start`."""
    brace = masked.find("{", start)
    if brace < 0:
        return None
    end = read_balanced(masked, brace)
    if end < 0:
        return None
    body = masked[brace + 1:end - 1]
    head = body.split(";", 1)[0]
    entries = set()
    for piece in split_top(head):
        m = re.match(r"^([A-Z][A-Z0-9_]*)\s*(?:\(|$)", piece.strip())
        if m:
            entries.add(m.group(1))
    return (ENUM.match(masked, start).group(1), entries) if entries else None


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/java")
    files = sorted(root.rglob("*.kt"))
    parsed = [(f, mask(f.read_text(encoding="utf-8"))) for f in files]

    enums: dict[str, set[str]] = {}
    for _, masked in parsed:
        for m in ENUM.finditer(masked):
            got = enum_entries(masked, m.start())
            if got:
                enums[got[0]] = got[1]
    entry_owner: dict[str, set[str]] = {}
    for name, entries in enums.items():
        for e in entries:
            entry_owner.setdefault(e, set()).add(name)

    print(f"файлов: {len(files)}   проектных enum: {len(enums)}")
    for name in sorted(enums):
        print(f"  {name}: {len(enums[name])} -> {sorted(enums[name])}")

    problems = []
    checked = 0
    for f, masked in parsed:
        for wm in re.finditer(r"(?<![.\w])when\s*\(", masked):
            before = masked[max(0, wm.start() - 80):wm.start()]
            if not EXPR_BEFORE.search(before):
                continue
            subj_open = masked.index("(", wm.end() - 1)
            subj_end = read_balanced(masked, subj_open)
            brace = masked.find("{", subj_end)
            if subj_end < 0 or brace < 0 or masked[subj_end:brace].strip():
                continue
            body_end = read_balanced(masked, brace)
            if body_end < 0:
                continue
            body = masked[brace + 1:body_end - 1]
            labels, depth, cur = [], 0, []
            i = 0
            while i < len(body):
                c = body[i]
                if c in "([{":
                    depth += 1
                elif c in ")]}":
                    depth -= 1
                if depth == 0 and body[i:i + 2] == "->":
                    labels.append("".join(cur).strip())
                    cur = []
                    # skip this branch's result
                    j = i + 2
                    while j < len(body) and body[j] in " \t":
                        j += 1
                    if j < len(body) and body[j] == "{":
                        j = read_balanced(body, j)
                    else:
                        d2 = 0
                        while j < len(body):
                            if body[j] in "([{":
                                d2 += 1
                            elif body[j] in ")]}":
                                d2 -= 1
                            elif body[j] == "\n" and d2 == 0:
                                break
                            j += 1
                    i = j
                    continue
                cur.append(c)
                i += 1
            raw = [l.strip() for lab in labels for l in lab.split(",") if l.strip()]
            if any(l == "else" for l in raw):
                continue
            # A qualified label names its enum outright; a bare one narrows the
            # candidates. ALL belongs to both SavedLibraryFilter and
            # SearchScope, and SAVED to both InspiraDestination and
            # CanonicalMediaSurface, so a union over leaf names resolves
            # nothing - intersection, with the qualifier preferred, does.
            cands: set[str] | None = None
            flat = []
            for label in raw:
                leaf = label.rsplit(".", 1)[-1]
                flat.append(leaf)
                if "." in label:
                    qual = label.rsplit(".", 2)[-2]
                    here = {qual} if qual in enums else entry_owner.get(leaf, set())
                else:
                    here = entry_owner.get(leaf, set())
                cands = here if cands is None else (cands & here)
            if not cands or len(cands) != 1:
                continue
            enum_name = cands.pop()
            if not set(flat) <= enums[enum_name]:
                continue
            checked += 1
            missing = sorted(enums[enum_name] - set(flat))
            if missing:
                line = masked.count("\n", 0, wm.start()) + 1
                problems.append((f, line, enum_name, missing))

    print(f"\n=== неполные when-выражения (проверено {checked}) ===")
    if not problems:
        print("нет")
    for f, line, enum_name, missing in problems:
        print(f"  {f}:{line}  when по {enum_name}: не покрыты {', '.join(missing)}")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
