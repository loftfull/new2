"""The navigation of the Recovery application is typed.

The navigation used to be a string: the label of an item was at the same
time its state, its comparison key and the expectation of its test. A label
is not a type, so the compiler accepted every spelling of it, and a typo
opened the wrong screen without anything noticing.

The guards below pin the typed navigation:

* the destinations are declared in one place, with their labels and glyphs;
* the screens compare typed values, not strings;
* no navigation file spells a label out on its own any more.
"""

import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
PACKAGE = ROOT / "app/src/main/java/com/inspira/app/recovery"
DESTINATIONS = PACKAGE / "RecoveryDestination.kt"
APP = PACKAGE / "RecoveryApp.kt"
CATALOG = PACKAGE / "RecoveryCatalog.kt"

ENTRY = re.compile(r'^\s*([A-Z][A-Za-z0-9_]*)\("([^"]+)",\s*"([^"]+)"\)')

EXPECTED = {
    "Library": ("Библиотека", "home"),
    "Collections": ("Коллекции", "folder"),
    "Add": ("Добавить", "add"),
    "Search": ("Поиск", "search"),
    "Assistant": ("AI", "star"),
}


def _source(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def test_the_destinations_are_declared_in_one_place() -> None:
    """Every destination has a label and a glyph, and the names are unique."""
    source = _source(DESTINATIONS)
    assert "internal enum class RecoveryDestination" in source
    declared = {}
    for line in source.splitlines():
        entry = ENTRY.match(line)
        if entry is not None:
            declared[entry.group(1)] = (entry.group(2), entry.group(3))
    assert declared == EXPECTED, declared


def test_the_labels_are_unique() -> None:
    """Two destinations may not share a label, or the state is ambiguous."""
    labels = [label for label, _ in EXPECTED.values()]
    assert len(labels) == len(set(labels))


def test_the_screens_compare_typed_destinations() -> None:
    """The state of the navigation is a destination, not a label."""
    app = _source(APP)
    assert "RecoveryDestination.Library" in app
    assert "RecoveryDestination.Collections" in app
    assert "RecoveryDestination.Assistant" in app
    # The state outlives the process, so it is stored as its label; the
    # screen works with the typed value.
    assert "rememberSaveable{mutableStateOf(RecoveryDestination.Library.label)}" in app
    assert "RecoveryDestination.ofLabel(navLabel)" in app


def test_no_navigation_file_spells_a_label_out() -> None:
    """A label outside the enumeration is a label that can drift."""
    for path in (APP, CATALOG):
        source = _source(path)
        for label in {label for label, _ in EXPECTED.values()}:
            assert f'"{label}"' not in source, f"{path.name}: {label}"


def test_the_bottom_bar_draws_the_typed_entries() -> None:
    """The bar draws the entries of the enumeration, not a list of pairs."""
    catalog = _source(CATALOG)
    assert "internal fun RecoveryBottomBar(current: RecoveryDestination" in catalog
    assert "onSelect: (RecoveryDestination) -> Unit" in catalog
    assert "val destinations = RecoveryDestination.entries" in catalog
    assert 'listOf("Библиотека" to "home"' not in catalog


def test_the_organization_sections_are_typed() -> None:
    """The rail of the sheet of saving is typed as well."""
    source = (PACKAGE / "SaveOrganization.kt").read_text(encoding="utf-8")
    assert "internal enum class OrganizationSection" in source
    for route in ("topic", "collection", "tags"):
        assert f'"{route}"' in source
    app = _source(APP)
    assert "OrganizationSection.Topic" in app
    assert "OrganizationSection.Collection" in app
    assert "OrganizationSection.Tags" in app
    # The rail outlives the process, so it is stored as the route of its
    # section.
    assert "OrganizationSection.ofRoute(railRoute)" in app


def test_no_navigation_file_spells_a_route_out() -> None:
    """A route outside the enumeration is a route that can drift."""
    app = _source(APP)
    for route in ("topic", "collection", "tags"):
        assert f'rail == "{route}"' not in app
        assert f'toggle("{route}")' not in app


def test_the_actions_open_an_overlay_instead_of_a_screen() -> None:
    """Adding and searching do not change the destination of the screen."""
    source = _source(DESTINATIONS)
    assert "val isAction: Boolean get() = this == Add || this == Search" in source
    app = _source(APP)
    assert "RecoveryDestination.Add -> addOpen = true" in app
    assert "RecoveryDestination.Search -> openSearch()" in app
