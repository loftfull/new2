"""Guards for the package-local symbols of the production Kotlin sources.

The repository is verified without a JDK and an Android SDK, so a renamed
class, a missing helper or a misspelled call would only surface in CI.
`tools/audit/kt_symbols.py` checks the part of Kotlin that can be checked
reliably: a name that a file uses, does not import and does not declare has
to be a declaration of the same package.

The check has to stay free of false positives, otherwise it becomes noise
that gets ignored. The guards below therefore pin both directions: the
current tree must be clean, and the detector must really fire.
"""

from pathlib import Path

from tools.audit.kt_symbols import (
    _strip,
    check,
    declared_symbols,
    detect_typo,
    structure_errors,
    unbalanced,
)


ROOT = Path(__file__).resolve().parents[3]
PACKAGE = ROOT / "app/src/main/java/com/inspira/app/recovery"


def _report():
    return check(ROOT)


def test_the_production_sources_have_no_unresolved_symbol() -> None:
    """Every package-local name a file uses must exist."""
    report = _report()
    assert not report.unknown, report.unknown
    assert not report.typos, report.typos


def test_the_check_covers_the_whole_production_source_set() -> None:
    """A check that skips files proves nothing."""
    report = _report()
    production = sorted(ROOT.glob("app/src/main/java/com/inspira/app/**/*.kt"))
    assert report.checked_files == len(production)
    assert report.checked_files > 80


def test_a_typo_of_a_project_symbol_is_detected() -> None:
    """The detector must fire on the mistake it exists for."""
    prefixes = ["BackgroundProcessingSheet", "RecoveryAiChatHistory"]
    assert detect_typo("BackgroundProcessingSheetTypo", prefixes) == "BackgroundProcessingSheet"
    assert detect_typo("RecoveryAiChatHistoryX", prefixes) == "RecoveryAiChatHistory"
    assert detect_typo("BackgroundProcessingSheet", prefixes) is None


def test_a_platform_name_is_not_a_typo() -> None:
    """A name of the platform that shares a prefix must stay untouched."""
    prefixes = ["Column", "Button", "OutlinedTextField"]
    assert detect_typo("ColumnScope", prefixes) is None
    assert detect_typo("ButtonDefaults", prefixes) is None
    assert detect_typo("OutlinedTextFieldDefaults", prefixes) is None


def test_declarations_include_enum_entries_and_extension_functions() -> None:
    """The known-symbol set has to cover the shapes the code really uses."""
    source = """
        internal enum class TranscriptFormat { SRT, WEBVTT }
        internal data class Holder(val name: String)
        internal fun ImageEdit.cropped(): ImageEdit = this
        private val Shared = "value"
    """
    names = declared_symbols(source)
    assert "TranscriptFormat" in names
    assert "SRT" in names
    assert "WEBVTT" in names
    assert "Holder" in names
    assert "cropped" in names
    assert "Shared" in names


def test_every_kotlin_file_has_matching_brackets() -> None:
    """A broken brace would only surface in CI without a Kotlin compiler."""
    assert structure_errors(ROOT) == []


def test_the_gradle_scripts_are_covered_by_the_structure_check() -> None:
    """The build wiring is Kotlin as well and breaks every task of the project."""
    errors = structure_errors(ROOT)
    assert errors == []
    for script in (ROOT / "app/build.gradle.kts", ROOT / "build.gradle.kts"):
        assert unbalanced(_strip(script.read_text(encoding="utf-8"))) is None


def test_the_bracket_check_sees_a_broken_file() -> None:
    """The detector must fire on the mistake it exists for."""
    assert unbalanced("fun a() { if (b) { }") == "{"
    assert unbalanced("fun a() { ]") == "]"
    # A brace inside a string or a comment is not a brace.
    assert unbalanced(_strip('val a = "}"')) is None
    assert unbalanced(_strip("// }\nval a = 1")) is None


def test_the_package_declares_the_new_surfaces() -> None:
    """The surfaces this iteration added must be real declarations."""
    source = (PACKAGE / "RecoveryAiChatHistory.kt").read_text(encoding="utf-8")
    names = declared_symbols(source)
    assert "RecoveryAiChatHistory" in names

    status = (PACKAGE / "ImportStatus.kt").read_text(encoding="utf-8")
    assert "ImportStatus" in declared_symbols(status)

    settings = (PACKAGE / "RecoveryProcessingSettings.kt").read_text(encoding="utf-8")
    assert "RecoveryProcessingSettings" in declared_symbols(settings)

    sheet = (PACKAGE / "ProcessingSettingsSheet.kt").read_text(encoding="utf-8")
    names = declared_symbols(sheet)
    assert "BackgroundProcessingSheet" in names
    assert "RecognitionSettingsSheet" in names
