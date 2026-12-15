# INSTA Product Recovery R2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the single fake `workspace` detail route with real material-driven navigation for every saved material while preserving the canonical workspace Detail rendering.

**Architecture:** Keep the existing four-tab Compose shell. Replace `materialDetailOpen: Boolean` with `selectedMaterial: SavedMaterial?`; pass the actual clicked fixture material into the existing canonical Detail composable. Reuse existing Home/Saved media bindings for non-canonical detail heroes and special-case the canonical workspace hero so the protected reference remains unchanged.

**Tech Stack:** Kotlin, Jetpack Compose, AndroidX `BackHandler`, existing deterministic `ReferenceFixtureRepository`, existing drawable resources.

**Spec:** `docs/superpowers/specs/2026-09-11-insta-product-recovery-design.md`

## Global Constraints

- No Navigation Component or new state-management framework.
- No persistence/database work.
- Workspace Detail must remain visually identical at rest for the canonical capture path.
- Every Home/Saved material card must be openable.
- In-app Back and system Back must clear selected detail and return to the previous primary destination.
- Bottom navigation remains exactly `Темы · Сохранённое · Теги · Поиск`.
- No new QA subsystem.

---

### Task 1: Define failing material-driven navigation behavior

**Files:**
- Modify: `app/src/test/java/com/inspira/app/CanonicalNavigationInteractionTest.kt`

**Interfaces:**
- Consumes: current `InspiraApp()` production root.
- Produces: interaction contract proving non-workspace materials open their own detail data and in-app Back returns to Saved.

- [ ] **Step 1: Add a non-workspace Saved material interaction test**

Add a test that:

```kotlin
composeRule.setContent { InspiraApp() }
composeRule.onNodeWithContentDescription("Сохранённое").performClick()
composeRule.onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут").performClick()
composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
composeRule.onNodeWithText("Видео").assertIsDisplayed()
composeRule.onNodeWithText("#рецепты").assertIsDisplayed()
composeRule.onNodeWithContentDescription("Назад").performClick()
composeRule.onNodeWithText("Найдено 24 материала").assertIsDisplayed()
```

This fails on the current code because only `workspace` receives an open callback.

- [ ] **Step 2: Add a Home material interaction test**

Open `Хороший дизайн — лучшее мышление` from Home and assert the same title appears on Detail and `Фото` is rendered as format.

- [ ] **Step 3: Add a lightweight source contract for system Back**

Until an Android runner is available, assert the production source contains `BackHandler(enabled = selectedMaterial != null)` and clears `selectedMaterial` in the handler. This is supplementary; runtime back verification remains required on an Android-capable runner.

- [ ] **Step 4: Observe RED**

Focused Android command when available:

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.CanonicalNavigationInteractionTest
```

Expected before implementation: failure because non-workspace cards do not expose `Открыть: ...` semantics.

---

### Task 2: Replace boolean detail state with selected material state

**Files:**
- Modify: `app/src/main/java/com/inspira/app/ui/InspiraApp.kt`
- Modify: `app/src/main/java/com/inspira/app/ui/CanonicalMaterialDetailProduction.kt`

**Interfaces:**
- Produces: `CanonicalMaterialDetailProductionContent(material: SavedMaterial, onBack: () -> Unit)`.
- Produces: `CanonicalHomeScreen(onOpenMaterial: (SavedMaterial) -> Unit)` and existing Saved callback path for all materials.

- [ ] **Step 1: Replace route state**

Use:

```kotlin
var selectedMaterial by remember { mutableStateOf<SavedMaterial?>(null) }
```

Remove `materialDetailOpen`.

- [ ] **Step 2: Add system Back behavior**

At the top of `InspiraApp()`:

```kotlin
BackHandler(enabled = selectedMaterial != null) {
    selectedMaterial = null
}
```

- [ ] **Step 3: Render selected material**

```kotlin
selectedMaterial?.let { material ->
    CanonicalMaterialDetailProductionContent(
        material = material,
        onBack = { selectedMaterial = null },
    )
} ?: run {
    // existing destination when-expression
}
```

- [ ] **Step 4: Make Home saved cards openable**

Change `CanonicalHomeScreen()` to accept `onOpenMaterial` and pass it to `SavedGrid`.

- [ ] **Step 5: Remove workspace-only callback filter**

In `SavedGrid`, pass `onOpenMaterial` to every `SavedCard`; do not gate on `material.id == "workspace"`.

- [ ] **Step 6: Preserve primary destination on detail exit**

Selecting a bottom destination clears `selectedMaterial` but otherwise keeps existing destination behavior.

---

### Task 3: Make canonical Detail accept selected material data

**Files:**
- Modify: `app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt`

**Interfaces:**
- Produces: `CanonicalMaterialDetailScreenContent(material: SavedMaterial = canonicalWorkspaceMaterial)`.
- Consumes: `SavedMaterial`, `MaterialKind`, `ReferenceFixtureRepository`.

- [ ] **Step 1: Preserve canonical workspace default**

Define:

```kotlin
private val canonicalWorkspaceMaterial
    get() = ReferenceFixtureRepository.savedLibrary.first { it.id.value == "workspace" }
```

and default `CanonicalMaterialDetailScreenContent(material = canonicalWorkspaceMaterial)` so old direct calls retain the canonical fixture.

- [ ] **Step 2: Derive hero media**

Rules:

- `workspace` uses `R.drawable.detail_workspace_hero` exactly.
- all other known fixture materials first resolve the Saved media binding, then Home binding;
- if neither exact resource exists, fall back to workspace hero rather than crash.

- [ ] **Step 3: Derive title and tags**

Use `material.title` and `material.tags.take(3)`.

- [ ] **Step 4: Derive topic and format labels**

Topic label: first tag without `#`, capitalized; fallback `Без темы`.

Format:

```kotlin
when {
    material.id.value == "workspace" -> "Карусель"
    material.kind == MaterialKind.VIDEO -> "Видео"
    else -> "Фото"
}
```

Source remains `Instagram` for deterministic Phase-1 fixture data.

- [ ] **Step 5: Preserve canonical workspace comment**

Use the current canonical workspace comment verbatim when `material.id == workspace`; otherwise render `material.authorComment` when present and omit the author-comment card when absent.

- [ ] **Step 6: Preserve workspace carousel dots only**

Render the existing three dots for workspace canonical carousel; omit them for non-workspace photo/video fixtures.

---

### Task 4: Verify R2 scope and canonical stability

**Files:**
- Read: `app/src/test/java/com/inspira/app/CanonicalPhase1RemainingScreensCaptureTest.kt`
- Read: `app/src/main/java/com/inspira/app/ui/InspiraApp.kt`
- Read: `app/src/main/java/com/inspira/app/ui/CanonicalPhase1RemainingScreens.kt`

- [ ] **Step 1: Source-level RED/GREEN audit**

Before implementation confirm current code contains both blockers:

```text
materialDetailOpen
if (material.id.value == "workspace")
onOpenMaterial = if (it.id.value == "workspace") ...
```

After implementation confirm all three blockers are gone and `BackHandler` + `selectedMaterial` exist.

- [ ] **Step 2: Protect canonical workspace path**

The existing capture test must still navigate Saved -> Workspace -> Detail and must not be rewritten to bypass production navigation.

- [ ] **Step 3: Run focused interaction tests when Android runner is available**

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.CanonicalNavigationInteractionTest
```

- [ ] **Step 4: Run workspace Material Detail capture when available**

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest.captureMaterialDetailActual -Proborazzi.dumpUiTree=true
```

- [ ] **Step 5: Do not claim visual parity without the real ACTUAL/DIFF**

If execution is unavailable, report `not_executed` / `infrastructure_blocked` and proceed only with source-level evidence.
