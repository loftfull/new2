from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
DETAIL = ROOT / "app/src/main/java/com/inspira/app/ui/MaterialDrivenDetailContent.kt"
WRAPPER = ROOT / "app/src/main/java/com/inspira/app/ui/CanonicalMaterialDetailProduction.kt"


def test_non_workspace_detail_replaces_developer_placeholder_with_real_related_section() -> None:
    source = DETAIL.read_text(encoding="utf-8")

    assert "Связанные материалы" not in source
    assert "Связи и AI-действия будут подключены" not in source
    assert "MaterialDrivenRelatedSection(" in source
    assert "onOpenMaterial: (SavedMaterial) -> Unit" in source


def test_related_material_navigation_uses_local_detail_stack_without_changing_app_route_api() -> None:
    wrapper = WRAPPER.read_text(encoding="utf-8")

    assert "var materialStack by remember(material.id.value)" in wrapper
    assert "mutableStateOf(listOf(material))" in wrapper
    assert "val displayedMaterial = materialStack.last()" in wrapper
    assert "BackHandler(enabled = materialStack.size > 1)" in wrapper
    assert "materialStack = materialStack.dropLast(1)" in wrapper
    assert "MaterialDrivenDetailContent(" in wrapper
    assert "onOpenMaterial = { next ->" in wrapper
    assert "materialStack.none { it.id == next.id }" in wrapper
    assert "materialStack = materialStack + next" in wrapper
