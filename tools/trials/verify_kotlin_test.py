"""The proof that the Kotlin half of the trial passes.

The trial of the application runs the rules of the application on the
thirty links of the corpus. The same corpus is written into a test of the
production module - `LinkRoutingTrialTest` - which runs on the machine
that has the Android toolchain.

That test has to be worth running, so it is checked here: the test is
compiled against the rules lifted from the production sources, with a
small stand-in for the assertions of the test framework, and every method
of the test is called. A test that does not compile, or that fails
against the rules of the application, is caught before it reaches a
machine with the Android toolchain.
"""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys


TRIALS = Path(__file__).resolve().parent
REPO_ROOT = TRIALS.parents[1]
sys.path.insert(0, str(REPO_ROOT / "tools"))

from trials import production_kotlin as production  # noqa: E402

TEST_FILE = REPO_ROOT / "app/src/test/java/com/inspira/app/recovery/LinkRoutingTrialTest.kt"

STUBS = '''package org.junit

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Test

object Assert {
    @JvmStatic
    fun assertEquals(expected: Any?, actual: Any?) {
        if (expected != actual) throw AssertionError("expected <$expected> but was <$actual>")
    }

    @JvmStatic
    fun assertTrue(value: Boolean) {
        if (!value) throw AssertionError("expected true")
    }
}
'''

RUNNER = '''
fun main() {
    val instance = com.inspira.app.recovery.LinkRoutingTrialTest()
    val methods = instance.javaClass.declaredMethods
        .filter { it.isAnnotationPresent(org.junit.Test::class.java) }
        .sortedBy { it.name }
    var failed = 0
    for (method in methods) {
        try {
            method.invoke(instance)
            println("PASS ${method.name}")
        } catch (error: Throwable) {
            failed++
            println("FAIL ${method.name}: ${error.cause ?: error}")
        }
    }
    println("kotlin trial test: ${methods.size - failed} of ${methods.size} passed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
'''


def verify(work_dir: Path) -> tuple[bool, str]:
    """Compile and run the Kotlin trial test against the production rules."""
    toolchain = production.find_toolchain()
    if toolchain is None or not toolchain.available():
        return False, "this machine has no Kotlin compiler"
    if not TEST_FILE.is_file():
        return False, f"the trial test is missing: {TEST_FILE}"

    work_dir.mkdir(parents=True, exist_ok=True)
    rules = work_dir / "Rules.kt"
    rules.write_text(
        "package com.inspira.app.recovery\n\nimport java.net.URI\nimport java.util.Locale\n\n"
        + production.lift_rules()
        + "\n",
        encoding="utf-8",
    )
    stubs = work_dir / "Stubs.kt"
    stubs.write_text(STUBS + RUNNER, encoding="utf-8")
    test = work_dir / "LinkRoutingTrialTest.kt"
    test.write_text(TEST_FILE.read_text(encoding="utf-8"), encoding="utf-8")

    jar = work_dir / "kotlin-trial-test.jar"
    command = [
        str(toolchain.java),
        "-cp",
        str(toolchain.compiler),
        "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        str(rules),
        str(stubs),
        str(test),
        "-d",
        str(jar),
        "-nowarn",
    ]
    compiled = subprocess.run(command, capture_output=True, text=True, timeout=600)
    if compiled.returncode != 0:
        return False, f"the trial test does not compile:\n{compiled.stdout}\n{compiled.stderr}"

    classpath = f"{jar}:{toolchain.runtime_classpath}" if toolchain.runtime_classpath else str(jar)
    executed = subprocess.run(
        [str(toolchain.java), "-cp", classpath, "org.junit.StubsKt"],
        capture_output=True,
        text=True,
        timeout=600,
    )
    return executed.returncode == 0, executed.stdout + executed.stderr


def main() -> int:
    passed, output = verify(REPO_ROOT / "build/trials")
    print(output.strip())
    if not passed and "no Kotlin compiler" in output:
        return 0
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
