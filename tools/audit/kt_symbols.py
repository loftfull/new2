"""Static check of the package-local symbols used by the production source.

The repository is verified without a JDK and an Android SDK, so a Kotlin
typo - a renamed class, a missing helper, a misspelled constructor - would
only surface in CI. This module closes that gap for the part of the language
that can be checked reliably: a name that is used in a file, is not imported
and is not declared in that file has to be a declaration of the same package.

The check is deliberately narrow. It ignores

* names that are imported, and therefore resolved by the compiler;
* names that are declared in the same file;
* names of the Kotlin standard library and of the Android platform that are
  auto-imported or come from a wildcard import;
* members, because they are accessed through a receiver.

Run it directly::

    python -m tools.audit.kt_symbols --repo-root .
"""

from __future__ import annotations

import argparse
import json
import re
from dataclasses import dataclass, field
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
PRODUCTION = "app/src/main/java/com/inspira/app"
TESTS = "app/src/test/java/com/inspira/app"

DECLARATION = re.compile(
    r"\b(?:fun|class|object|interface|typealias|val|var)\s+"
    r"(?:<[^>]*>\s*)?"
    r"(?:[A-Za-z0-9_.<>]+\.)?"
    r"([A-Za-z_][A-Za-z0-9_]*)"
)
ENUM_BODY = re.compile(r"\{([^}]*)\}")
ENUM_CLASS = re.compile(r"^(\s*)(?:[\w]+\s+)*enum\s+class\s+([A-Za-z_][A-Za-z0-9_]*)")
ENUM_ENTRY = re.compile(r"^\s*([A-Z][A-Za-z0-9_]*)\s*(?:\(|,|;|$)")
ENUM_NAME = re.compile(r"(?<![\w.])([A-Z][A-Za-z0-9_]*)\s*\(")
USE = re.compile(r"(?<![.\w])([A-Z][A-Za-z0-9_]*)")

# Names the Kotlin standard library and the Android platform provide without
# an explicit import.
PRELUDE = {
    "Array", "Boolean", "Byte", "Char", "Double", "Float", "Int", "Long", "Nothing",
    "Number", "Short", "String", "Unit", "Any", "Comparable", "Enum", "Result",
    "Throwable", "Exception", "RuntimeException", "IllegalArgumentException",
    "IllegalStateException", "UnsupportedOperationException", "NullPointerException",
    "Annotation", "Deprecated", "Suppress", "JvmStatic", "JvmField", "JvmName",
    "Override", "OptIn", "Experimental", "Volatile", "Synchronized", "Transient",
    "Lazy", "Pair", "Triple", "Regex", "CharSequence", "IntArray", "ByteArray",
    "BooleanArray", "CharArray", "LongArray", "FloatArray", "DoubleArray",
    "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap", "Collection",
    "Iterable", "Sequence", "IntRange", "LongRange", "CharRange", "ClosedRange", "ClosedFloatingPointRange",
    "ArrayList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet", "StringBuilder",
    "Comparator", "Iterator", "ListIterator", "NumberFormatException", "Exception",
    "Kotlin", "Deprecated", "Function", "Comparator", "AutoCloseable", "Closeable",
    "JvmInline",
    "System", "Charsets", "StringBuilder", "Appendable", "StackTraceElement",
    "RegexOption", "Character", "LinkageError", "InterruptedException", "Thread",
    "T", "R", "K", "V", "E", "S", "A", "B", "N", "L", "M", "D", "C", "P", "Q",
    "IOException", "FileNotFoundException", "UncheckedIOException",
}

# Names that come from a platform dependency and are resolved through a
# wildcard import.
PLATFORM = {
    "Color", "Dp", "TextUnit", "TextStyle", "FontWeight", "FontFamily", "FontStyle",
    "Modifier", "Alignment", "Arrangement", "Orientation", "Density",
    "Context", "Intent", "Uri", "Bundle", "View", "ViewGroup", "Activity",
    "SharedPreferences", "Notification", "NotificationManager", "NotificationChannel",
    "PendingIntent", "IntentFilter", "AlertDialog", "Dialog", "Bitmap", "BitmapFactory",
    "Canvas", "Path", "Rect", "Size", "Offset", "CornerRadius", "ColorFilter",
    "Paint", "PorterDuff", "Matrix", "RectF", "Point", "PointF", "Drawable",
    "JSONObject", "JSONArray", "JSONException", "UriMatcher", "Display",
    "Settings", "Build", "Bundle", "Log", "Handler", "Looper", "Message",
    "UUID", "Locale", "Charset", "Base64", "Arrays", "Objects", "Math",
    "NotificationCompat", "WorkManager", "ForegroundInfo", "Constraints",
    "NetworkType", "BackoffPolicy", "ExistingWorkPolicy", "CoroutineWorker",
    "WorkerParameters", "Data", "CoroutineScope", "Job", "Dispatchers", "CancellationException",
    "TessBaseAPI", "PageSegMode", "OkHttpClient", "Request", "Response", "Dns",
    "Jsoup", "Element", "Node", "TextNode", "Document", "Selector", "Connection",
    "OutputStream", "InputStream", "File", "Files", "Path", "Paths", "StandardCopyOption",
    "FileOutputStream", "FileInputStream", "BufferedReader", "InputStreamReader",
    "FileReader", "FileWriter", "PrintWriter", "StringWriter", "IOException",
    "SimpleDateFormat", "DateTimeFormatter", "FormatStyle", "ZoneId", "Instant",
    "YearMonth", "LocalDate", "LocalDateTime", "Duration", "Period", "ChronoUnit",
    "Executors", "TimeUnit", "ExecutionException", "ConcurrentHashMap", "CopyOnWriteArrayList",
    "AtomicInteger", "AtomicBoolean", "AtomicReference", "Timer", "TimerTask",
    "OkHttp", "MultipartBody", "RequestBody", "FormBody", "HttpUrl", "ResponseBody",
    "Robolectric", "ActivityScenario", "ComposeContentTestRule",
    "OverlayClip", "ContentTransform", "SharedTransitionScope", "AnimatedContentScope",
    "BoxScope", "ColumnScope", "RowScope", "ButtonDefaults", "Checkbox", "FilledTonalButton",
    "IconButton", "MaterialTheme", "CompositionLocalProvider", "DatePickerDefaults",
    "DisplayMode", "DrawerState", "DrawerValue", "ExperimentalLayoutApi",
    "LocalRippleConfiguration", "ModalDrawerSheet", "ModalNavigationDrawer", "Scaffold",
    "SideEffect", "SnackbarDuration", "SnackbarHost", "SnackbarHostState", "SnackbarResult",
    "StaggeredGridCells", "StaggeredGridItemSpan", "Switch", "WindowInsets", "WindowInsetsSides",
    "OutlinedTextFieldDefaults", "TextFieldDefaults", "TabRowDefaults",
}


@dataclass
class SymbolReport:
    """The outcome of one symbol check."""

    checked_files: int = 0
    typos: list[str] = field(default_factory=list)
    unknown: list[str] = field(default_factory=list)
    structure: list[str] = field(default_factory=list)
    declared: int = 0

    @property
    def ok(self) -> bool:
        """Only a probable typo or a broken file fails the check."""
        return not self.typos and not self.structure

    def to_dict(self) -> dict:
        return {
            "ok": self.ok,
            "checkedFiles": self.checked_files,
            "declaredSymbols": self.declared,
            "typos": sorted(self.typos),
            "unknown": sorted(self.unknown),
            "structure": sorted(self.structure),
        }


def _strip(text: str) -> str:
    """Remove comments, string literals and string templates.

    A single pass is required: a URL inside a string looks like a comment and
    a quote inside a template looks like the end of a string.
    """
    out: list[str] = []
    index = 0
    size = len(text)
    while index < size:
        char = text[index]
        if char == '"':
            if text.startswith('"""', index):
                end = text.find('"""', index + 3)
                index = size if end == -1 else end + 3
            else:
                index = _skip_string(text, index)
            continue
        if char == "'":
            end = index + 1
            while end < size:
                if text[end] == "\\":
                    end += 2
                    continue
                if text[end] == "'":
                    end += 1
                    break
                end += 1
            index = end
            continue
        if text.startswith("//", index):
            end = text.find("\n", index)
            index = size if end == -1 else end
            continue
        if text.startswith("/*", index):
            end = text.find("*/", index + 2)
            index = size if end == -1 else end + 2
            continue
        out.append(char)
        index += 1
    return "".join(out)


def _skip_string(text: str, start: int) -> int:
    """Return the index behind the string literal that starts at ``start``."""
    size = len(text)
    index = start + 1
    while index < size:
        char = text[index]
        if char == "\\":
            index += 2
            continue
        if char == '"':
            return index + 1
        if text.startswith("${", index):
            depth = 1
            index += 2
            while index < size and depth:
                if text[index] == "{":
                    depth += 1
                elif text[index] == "}":
                    depth -= 1
                index += 1
            continue
        if char == "\n":
            return index
        index += 1
    return size


def _imports(source: str) -> set[str]:
    names = set()
    for match in re.finditer(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?", source, re.M):
        path, alias = match.group(1), match.group(2)
        names.add(alias or path.rsplit(".", 1)[-1])
    return names


def declared_symbols(source: str) -> set[str]:
    """Every top-level name a Kotlin file declares.

    Enum entries are included: they are resolved without an import, exactly
    like a top-level declaration.
    """
    names: set[str] = set()
    names |= _enum_entries(source)
    has_enum = "enum class" in source
    for line in source.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("//") or stripped.startswith("*"):
            continue
        for match in DECLARATION.finditer(line):
            names.add(match.group(1))
        if not has_enum:
            continue
        # Enum entries are resolved without an import, like a declaration.
        if "enum class" in line:
            for body in ENUM_BODY.findall(line):
                for candidate in body.split(","):
                    entry = candidate.strip().split("(")[0].strip()
                    if entry and entry[0].isupper():
                        names.add(entry)
            continue
        if line.startswith("    "):
            for match in ENUM_NAME.finditer(line):
                names.add(match.group(1))
    return names


def _wildcard_imports(source: str) -> bool:
    return bool(re.search(r"^import\s+[A-Za-z0-9_.]+\.\*", source, re.M))


def _enum_entries(source: str) -> set[str]:
    """Every entry of every enum of a file.

    An entry is resolved without an import, exactly like a top-level
    declaration, and the compiler resolves it in the scope of its enum.
    """
    names: set[str] = set()
    lines = source.splitlines()
    for index, line in enumerate(lines):
        match = ENUM_CLASS.match(line)
        if match is None:
            continue
        indent = len(match.group(1))
        for body in lines[index + 1:]:
            stripped = body.strip()
            if not stripped:
                continue
            if stripped.startswith("}") and len(body) - len(body.lstrip()) <= indent:
                break
            entry = ENUM_ENTRY.match(body)
            if entry is not None:
                names.add(entry.group(1))
    return names


BRACKETS = {")": "(", "]": "[", "}": "{"}


def unbalanced(text: str) -> str | None:
    """Return the first bracket that does not match, if there is one.

    The repository is verified without a Kotlin compiler, so a broken brace
    would only surface in CI. The check works on the source without comments
    and string literals, which is what the lexer of this module produces.
    """
    stack: list[str] = []
    for char in text:
        if char in "([{":
            stack.append(char)
        elif char in BRACKETS:
            if not stack or stack[-1] != BRACKETS[char]:
                return char
            stack.pop()
    return "{" if stack else None


def structure_errors(root: Path) -> list[str]:
    """Every Kotlin file whose brackets do not match.

    The Gradle scripts are Kotlin as well, and a broken brace in the build
    wiring would break every task of the project.
    """
    errors: list[str] = []
    sources = root / "app/src"
    files = sorted(sources.rglob("*.kt")) if sources.is_dir() else []
    files += sorted(root.glob("*.gradle.kts"))
    files += sorted((root / "app").glob("*.gradle.kts"))
    for path in files:
        try:
            text = _strip(path.read_text(encoding="utf-8"))
        except UnicodeDecodeError:
            continue
        broken = unbalanced(text)
        if broken is not None:
            errors.append(f"{path.relative_to(root).as_posix()}: unmatched {broken!r}")
    return errors


def detect_typo(name: str, prefixes: list[str]) -> str | None:
    """Return the project symbol a name most likely was meant to be.

    A typo is a short suffix of a known symbol. A platform name that merely
    starts with the same letters - "ColumnScope" against "Column" - is not a
    broken symbol, so the suffix has to stay short.
    """
    for prefix in prefixes:
        if not name.startswith(prefix) or name == prefix:
            continue
        suffix = len(name) - len(prefix)
        if suffix <= max(3, len(prefix) // 3):
            return prefix
        return None
    return None


def check(root: Path, only: list[str] | None = None) -> SymbolReport:
    """Check the package-local symbols used by the sources of the project.

    The production sources and the test sources are checked separately: a
    test lives in the same package as the production code it verifies, so it
    resolves the package-local names without an import. A renamed helper
    would break the test exactly like it breaks the production code.
    """
    report = SymbolReport()
    report.structure = structure_errors(root)
    production = root / PRODUCTION
    tests = root / TESTS
    if not production.is_dir():
        return report

    production_files = sorted(production.rglob("*.kt"))
    test_files = sorted(tests.rglob("*.kt")) if tests.is_dir() else []
    production_sources = {
        path: _strip(path.read_text(encoding="utf-8")) for path in production_files
    }
    test_sources = {
        path: _strip(path.read_text(encoding="utf-8")) for path in test_files
    }

    package_symbols: set[str] = set()
    for path, source in production_sources.items():
        package_symbols |= declared_symbols(source)
    test_symbols: set[str] = set()
    for path, source in test_sources.items():
        test_symbols |= declared_symbols(source)
    report.declared = len(package_symbols)

    # A name that starts with a known project symbol is almost certainly a
    # typo of it. This is the high-signal part of the check: it catches the
    # mistake a wildcard import would hide from the compiler.
    project_prefixes = sorted(
        (name for name in package_symbols | test_symbols if len(name) >= 8),
        key=len,
        reverse=True,
    )

    for path, source in production_sources.items():
        _scan(path, source, root, report, package_symbols, project_prefixes, only)

    # A test resolves the names of the production package and the names of
    # the other tests of the same package.
    known_for_tests = package_symbols | test_symbols
    for path, source in test_sources.items():
        _scan(path, source, root, report, known_for_tests, project_prefixes, only)

    return report


def _scan(
    path: Path,
    source: str,
    root: Path,
    report: SymbolReport,
    known: set[str],
    project_prefixes: list[str],
    only: list[str] | None,
) -> None:
    """Check one file against the symbols the package declares."""
    relative = path.relative_to(root).as_posix()
    if only and not any(part in relative for part in only):
        return
    report.checked_files += 1
    imported = _imports(source)
    local = declared_symbols(source)
    # A wildcard import brings in names this check cannot see. The names it
    # hides are not reported as unknown; a name that is a typo of a project
    # symbol is still reported, because no wildcard import can resolve it.
    wildcard = _wildcard_imports(source)
    for name in set(USE.findall(source)):
        if name in imported or name in local or name in known:
            continue
        if name in PRELUDE or name in PLATFORM:
            continue
        origin = detect_typo(name, project_prefixes)
        if origin is None:
            if not wildcard:
                report.unknown.append(f"{relative}: {name}")
        else:
            report.typos.append(f"{relative}: {name} looks like a typo of {origin}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path.cwd())
    parser.add_argument("--evidence", type=Path, default=None)
    parser.add_argument("--only", action="append", default=None,
                        help="check only the files whose path contains this fragment")
    args = parser.parse_args()

    report = check(args.repo_root.resolve(), args.only)
    payload = report.to_dict()

    if args.evidence is not None:
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(
            json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    print(
        f"symbol check: {report.checked_files} files, {report.declared} declared symbols, "
        f"{len(report.typos)} typos, {len(report.unknown)} unknown, "
        f"{len(report.structure)} broken"
    )
    for item in sorted(set(report.typos)):
        print(f"  typo: {item}")
    for item in sorted(set(report.unknown)):
        print(f"  unknown: {item}")
    for item in sorted(set(report.structure)):
        print(f"  broken: {item}")
    if not report.ok:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
