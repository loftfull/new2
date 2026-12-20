"""The production rules of the link routing, taken from the production source.

The trial has to answer one question honestly: what does the application do
with a link? The answer lives in Kotlin, in the files that decide the
routing of a link. A mirror of those rules would be a second description
of the application, and it would drift the moment the application changes.

So the rules are not mirrored here. They are *taken*: the functions are
lifted out of the production files, unchanged, compiled with the Kotlin
compiler and executed against the links of the trial. What runs is what
the application runs.

The lift is textual and therefore loud: when a production function does
not look the way it looked, the lift fails and the trial says so instead
of quietly reporting the rules of an older application.
"""

from __future__ import annotations

from dataclasses import dataclass
import json
import os
from pathlib import Path
import shutil
import subprocess
from typing import Iterable


REPO_ROOT = Path(__file__).resolve().parents[2]
RECOVERY = REPO_ROOT / "app/src/main/java/com/inspira/app/recovery"

# The rules the trial needs, and the file each of them lives in.
RULES = (
    ("internal fun canonicalUrl(", "LibraryStore.kt"),
    ("internal fun instagramPostIdentity(", "LibraryStore.kt"),
    ("internal fun sourceName(", "LibraryStore.kt"),
    ("internal fun youtubeVideoId(", "PublicVideo.kt"),
    ("internal fun xPostId(", "XPublication.kt"),
    ("internal fun xHost(", "XPublication.kt"),
    ("internal fun xCanonicalPost(", "XPublication.kt"),
)

# The private declaration the lifted rules of X depend on.
PRIVATE_RULES = (("private val xPostPath = Regex(", "XPublication.kt"),)


class LiftError(RuntimeError):
    """The production source does not look the way the trial expects."""


def _skip(source: str, index: int) -> int:
    """The index just after the literal, comment or string that starts here."""
    if source.startswith('"""', index):
        end = source.find('"""', index + 3)
        if end < 0:
            raise LiftError("the raw string is not closed")
        return end + 3
    quote = source[index]
    if quote in ('"', "'"):
        cursor = index + 1
        while cursor < len(source):
            char = source[cursor]
            if char == "\\":
                cursor += 2
                continue
            if char == quote:
                return cursor + 1
            if char == "\n" and quote == "'":
                return cursor
            cursor += 1
        raise LiftError("the literal is not closed")
    if source.startswith("//", index):
        end = source.find("\n", index)
        return len(source) if end < 0 else end
    if source.startswith("/*", index):
        end = source.find("*/", index + 2)
        if end < 0:
            raise LiftError("the comment is not closed")
        return end + 2
    return index + 1


def _paired_end(source: str, start: int, opening: str, closing: str) -> int:
    """The index just after the pair that closes the one opened at ``start``."""
    depth = 0
    index = start
    while index < len(source):
        char = source[index]
        if char in ('"', "'") or source.startswith("//", index) or source.startswith("/*", index):
            index = _skip(source, index)
            continue
        if char == opening:
            depth += 1
        elif char == closing:
            depth -= 1
            if depth == 0:
                return index + 1
        index += 1
    raise LiftError(f"the {opening} is not closed")


CONTINUATION_TOKENS = {
    "=", "+", "-", "*", "/", "%", "&&", "||", "?:", "->", "in", "is", ",", "?", ":", ".", "..", "<", ">",
}


def _continues(text: str) -> bool:
    """Whether the expression of a declaration goes on to the next line."""
    stripped = text.rstrip()
    if not stripped:
        return True
    return stripped.split()[-1] in CONTINUATION_TOKENS


def _find_code_char(source: str, start: int, target: str) -> int | None:
    """The first ``target`` of the code, skipping the literals and the comments."""
    index = start
    while index < len(source):
        char = source[index]
        if char in ('"', "'") or source.startswith("//", index) or source.startswith("/*", index):
            index = _skip(source, index)
            continue
        if char == target:
            return index
        index += 1
    return None


def lift_declaration(file_name: str, signature: str) -> str:
    """The declaration of ``signature`` as it stands in the production file."""
    path = RECOVERY / file_name
    source = path.read_text(encoding="utf-8")
    position = source.find(signature)
    if position < 0:
        raise LiftError(f"{file_name} has no declaration of {signature}")
    if source.find(signature, position + 1) >= 0:
        raise LiftError(f"{file_name} declares {signature} more than once")
    line_start = source.rfind("\n", 0, position) + 1
    line_end = source.find("\n", position)
    brace = _find_code_char(source, position, "{")
    if brace is not None and brace < line_end:
        end = _paired_end(source, brace, "{", "}")
        return source[line_start:end].strip()
    # An expression body: it ends at the line where the expression is complete.
    index = position
    depth = 0
    end = len(source)
    while index < len(source):
        char = source[index]
        if char in ('"', "'") or source.startswith("//", index) or source.startswith("/*", index):
            index = _skip(source, index)
            continue
        if char in "([":
            depth += 1
        elif char in ")]":
            depth -= 1
        elif char == "\n" and depth <= 0 and not _continues(source[line_start:index]):
            end = index
            break
        index += 1
    return source[line_start:end].strip()


def lift_rules() -> str:
    """The production rules of the routing, lifted verbatim."""
    parts = []
    for signature, file_name in RULES:
        parts.append(f"// lifted from {file_name}")
        parts.append(lift_declaration(file_name, signature))
        parts.append("")
    for signature, file_name in PRIVATE_RULES:
        parts.append(f"// lifted from {file_name}")
        parts.append(lift_declaration(file_name, signature))
        parts.append("")
    return "\n".join(parts)


HARNESS_TEMPLATE = """import java.net.URI
import java.util.Locale

__RULES__

private fun quote(value: String): String = buildString {
    append('"')
    for (char in value) when (char) {
        '"' -> append("\\\\\\"")
        '\\\\' -> append("\\\\\\\\")
        '\\n' -> append("\\\\n")
        '\\r' -> append("\\\\r")
        '\\t' -> append("\\\\t")
        else -> if (char.code < 0x20) append("\\\\u%04x".format(char.code)) else append(char)
    }
    append('"')
}

fun main(args: Array<String>) {
    for (url in args) {
        val canonical = runCatching { canonicalUrl(url) }.getOrElse { "" }
        val identity = instagramPostIdentity(url)
        val video = youtubeVideoId(url)
        val source = runCatching { sourceName(url) }.getOrElse { "" }
        val fields = mutableListOf<String>()
        fields += "\\"url\\":" + quote(url)
        fields += "\\"source\\":" + quote(source)
        fields += "\\"canonical\\":" + quote(canonical)
        fields += "\\"instagramRoute\\":" + quote(identity?.first ?: "")
        fields += "\\"instagramCode\\":" + quote(identity?.second ?: "")
        fields += "\\"youtubeId\\":" + quote(video ?: "")
        fields += "\\"isInstagram\\":" + (identity != null).toString()
        fields += "\\"isYouTube\\":" + (video != null).toString()
        println("{" + fields.joinToString(",") + "}")
    }
}
"""


def build_harness() -> str:
    """The Kotlin program that runs the production rules over the links."""
    return HARNESS_TEMPLATE.replace("__RULES__", lift_rules())


@dataclass(frozen=True)
class Toolchain:
    """The Kotlin compiler and the Java runtime that run the lifted rules."""

    java_home: Path
    compiler: Path
    stdlib: Path | None = None

    @property
    def java(self) -> Path:
        return self.java_home / "bin" / "java"

    @property
    def runtime_classpath(self) -> str:
        return str(self.stdlib) if self.stdlib else ""

    def available(self) -> bool:
        return self.java.is_file() and self.compiler.is_file()


def compiler_jar(launcher: Path) -> Path | None:
    """The compiler jar that belongs to a ``kotlinc`` launcher.

    A ``kotlinc`` on the path is a shell script, not the compiler itself: the
    harness starts the compiler with ``java -cp <jar>``, so a launcher cannot
    be used. The distribution of Kotlin keeps the jar next to the launcher,
    in ``lib/kotlin-compiler.jar``.

    The runner image of GitHub ships such a launcher, so a machine that only
    has the launcher would otherwise look like a machine that has a compiler.
    """
    if launcher.suffix == ".jar" and launcher.is_file():
        return launcher
    roots = [launcher.parent.parent, launcher.parent]
    for root in roots:
        jar = root / "lib" / "kotlin-compiler.jar"
        if jar.is_file():
            return jar
    return None


def find_toolchain() -> Toolchain | None:
    """The Kotlin compiler and the Java runtime, if this machine has them.

    The compiler arrives as the official ``kotlin-compiler`` package of npm
    and the runtime as the ``jdk4py`` package of PyPI; both are installed
    outside the repository. A machine that only has the ``kotlinc`` launcher
    of a Kotlin distribution is used just as well, as long as the compiler
    jar of that distribution can be found.
    """
    java_home = None
    compiler = None

    candidates = []
    if os.environ.get("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]))
    try:
        import jdk4py  # type: ignore

        candidates.append(Path(jdk4py.JAVA_HOME))
    except Exception:
        pass
    for path in candidates:
        if (path / "bin" / "java").is_file():
            java_home = path
            break
    if java_home is None and shutil.which("java"):
        found = shutil.which("java")
        java_home = Path(found).parent.parent if found else None

    compiler_candidates = []
    if os.environ.get("KOTLIN_COMPILER_JAR"):
        compiler_candidates.append(Path(os.environ["KOTLIN_COMPILER_JAR"]))
    for root in (Path.home() / "kt", REPO_ROOT / ".kt", REPO_ROOT / "node_modules"):
        compiler_candidates.append(root / "node_modules/kotlin-compiler/lib/kotlin-compiler.jar")
    stdlib = None
    for path in compiler_candidates:
        if path.is_file():
            compiler = path
            candidate = path.parent / "kotlin-stdlib.jar"
            if candidate.is_file():
                stdlib = candidate
            break
    if compiler is None and shutil.which("kotlinc"):
        found = shutil.which("kotlinc")
        compiler = compiler_jar(Path(found)) if found else None
        if compiler is not None:
            candidate = compiler.parent / "kotlin-stdlib.jar"
            if candidate.is_file():
                stdlib = candidate

    if java_home is None or compiler is None:
        return None
    return Toolchain(java_home=java_home, compiler=compiler, stdlib=stdlib)


def compile_harness(toolchain: Toolchain, work_dir: Path) -> Path:
    """The compiled production rules."""
    work_dir.mkdir(parents=True, exist_ok=True)
    source = work_dir / "LinkRoutingTrial.kt"
    source.write_text(build_harness(), encoding="utf-8")
    jar = work_dir / "link-routing-trial.jar"
    command = [
        str(toolchain.java),
        "-cp",
        str(toolchain.compiler),
        "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        str(source),
        "-d",
        str(jar),
        "-nowarn",
    ]
    result = subprocess.run(command, capture_output=True, text=True, timeout=600)
    if result.returncode != 0:
        raise LiftError(f"the lifted rules do not compile:\n{result.stdout}\n{result.stderr}")
    return jar


def run_rules(toolchain: Toolchain, jar: Path, urls: Iterable[str]) -> list[dict]:
    """The production rules over the links."""
    classpath = f"{jar}:{toolchain.runtime_classpath}" if toolchain.runtime_classpath else str(jar)
    command = [str(toolchain.java), "-cp", classpath, "LinkRoutingTrialKt", *urls]
    result = subprocess.run(command, capture_output=True, text=True, timeout=600)
    if result.returncode != 0:
        raise LiftError(f"the lifted rules did not run:\n{result.stdout}\n{result.stderr}")
    return [json.loads(line) for line in result.stdout.splitlines() if line.strip()]
