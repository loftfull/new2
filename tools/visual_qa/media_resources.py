"""Discovery of the Android drawable resources of every source set.

The image resources of the repository live in more than one Android source
set. The product media sits in ``app/src/main/res`` and therefore rides
along in every APK, while the media of the historical fidelity harness sits
in ``app/src/harness/res`` and reaches only the harness variant.

The tooling that verifies or renders the media must not care where a file
lives, so it asks this module instead of hard-coding one directory.
"""

from __future__ import annotations

from pathlib import Path, PurePosixPath


ANDROID_SOURCES = "app/src"
DRAWABLE_DIR = "res/drawable-nodpi"
SHIPPED_SOURCE_SET = "main"
KNOWN_SOURCE_SETS = ("main", "harness")


def drawable_dirs(root: Path) -> list[Path]:
    """Every drawable directory of the Android source sets.

    The shipped source set comes first so that a name which exists in more
    than one source set resolves to the one that is in the APK.
    """
    sources = root / ANDROID_SOURCES
    if not sources.is_dir():
        return []
    found = [path for path in sources.glob(f"*/{DRAWABLE_DIR}") if path.is_dir()]
    return sorted(
        found,
        key=lambda path: (path.parent.parent.name != SHIPPED_SOURCE_SET, path.parent.parent.name),
    )


def drawable_names(root: Path) -> set[str]:
    """Every drawable name of every Android source set."""
    names: set[str] = set()
    for directory in drawable_dirs(root):
        for path in directory.iterdir():
            if path.is_file():
                names.add(path.stem)
    return names


def known_media_prefixes() -> tuple[PurePosixPath, ...]:
    """The drawable prefixes of the Android source sets of this project.

    The list is static because a handoff archive is verified without a
    checkout: the paths inside its manifest are repository-relative, so the
    destinations are a property of the project layout.
    """
    return tuple(
        PurePosixPath(f"app/src/{source_set}/{DRAWABLE_DIR}") for source_set in KNOWN_SOURCE_SETS
    )


def media_prefixes(root: Path) -> list[PurePosixPath]:
    """The repository-relative prefix of every drawable directory."""
    return [
        PurePosixPath(directory.relative_to(root).as_posix()) for directory in drawable_dirs(root)
    ]


def find_drawable(root: Path, name: str) -> Path | None:
    """Return the file of the named drawable, wherever it lives."""
    for directory in drawable_dirs(root):
        candidate = directory / name
        if candidate.is_file():
            return candidate
    return None


def allowed_media_prefixes(root: Path | None = None) -> tuple[PurePosixPath, ...]:
    """Every prefix a media file may live in.

    The known prefixes of the project are always allowed; a checkout may add
    more, for example a source set that only exists in a local experiment.
    """
    prefixes = list(known_media_prefixes())
    if root is not None:
        for prefix in media_prefixes(root):
            if prefix not in prefixes:
                prefixes.append(prefix)
    return tuple(prefixes)


def resolve_media_path(root: Path, file_name: str) -> PurePosixPath:
    """Return where the named media file lives, whichever source set holds it.

    The contract of a media file is its bytes, not its location. The product
    media lives in the shipped source set, the media of the historical
    harness in the harness source set, and the tooling follows the file.

    A file that does not exist yet resolves to the shipped source set, so
    that a fresh checkout or a temporary repository still gets a sensible
    destination.
    """
    for prefix in allowed_media_prefixes(root):
        if (root / prefix.as_posix() / file_name).is_file():
            return prefix / file_name
    return known_media_prefixes()[0] / file_name
