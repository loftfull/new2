# INSTA Product Recovery R3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the production Search tab's static screenshot-like query/results with an editable local search over deterministic Phase-1 fixture data while preserving the old canonical Search composable as a comparison reference.

**Architecture:** Add a small pure `LocalLibrarySearch` query model plus a new `ProductSearchScreenContent`. Production navigation uses the new screen; the old `CanonicalSearchScreenContent()` remains untouched and can still be rendered directly for visual reference/debugging. No network, AI, database, or search framework is introduced.

**Tech Stack:** Kotlin, Jetpack Compose `BasicTextField`, existing `ReferenceFixtureRepository`, JUnit/Compose UI tests.

**Spec:** `docs/superpowers/specs/2026-09-11-insta-product-recovery-design.md`

## Global Constraints

- Search is local/offline Phase 1 behavior.
- Query must be editable by the user.
- Search must use real deterministic fixture content, not hard-coded result cards.
- Match material title, tags, and topic names.
- Explicit empty, results, and no-results states.
- Do not delete or mutate canonical Search reference assets.
- Do not add Room/SQLite/FTS/network/AI.
- No new QA subsystem.

---

### Task 1: Define search behavior before UI implementation

**Files:**
- Create: `app/src/main/java/com/inspira/app/data/LocalLibrarySearch.kt`
- Create: `app/src/test/java/com/inspira/app/LocalLibrarySearchTest.kt`

**Interfaces:**
- Produces: `LocalSearchResult(materials: List<SavedMaterial>, topics: List<Topic>)`
- Produces: `LocalLibrarySearch.search(query: String): LocalSearchResult`

- [ ] **Step 1: Write failing unit tests**

Required cases:

```kotlin
assertEquals(listOf("pasta"), search("паста").materials.map { it.id.value })
assertTrue(search("рецепты").materials.any { it.id.value == "pasta" })
assertTrue(search("дизайн").topics.any { it.id.value == "design" })
assertTrue(search("дизайн").materials.any { it.id.value == "good-design" })
assertTrue(search("несуществующий запрос").materials.isEmpty())
assertTrue(search("несуществующий запрос").topics.isEmpty())
```

- [ ] **Step 2: Deduplicate fixture materials by `MaterialId`**

Search source is `savedLibrary + saved`, preserving first occurrence by id.

- [ ] **Step 3: Normalize query**

Trim whitespace, lowercase with `Locale.ROOT`, and remove leading `#` for tag-friendly matching.

- [ ] **Step 4: Implement title/tag/topic matching**

Blank query returns all deterministic materials/topics so the UI has a real empty-query browse state rather than a fake fixed query.

---

### Task 2: Define production Search interaction RED tests

**Files:**
- Create: `app/src/test/java/com/inspira/app/ProductSearchInteractionTest.kt`

**Interfaces:**
- Consumes: production `InspiraApp()` route.

- [ ] **Step 1: Require an editable search field**

Navigate to `Поиск`, target `Поиск по библиотеке`, clear the initial query if present, input `паста`, assert pasta is shown.

- [ ] **Step 2: Require no-results state**

Input `zzzz-no-match`, assert `Ничего не найдено` is displayed.

- [ ] **Step 3: Require tag matching**

Input `рецепты`, assert pasta remains a result even though the word is in its tags.

- [ ] **Step 4: Require topic matching**

Input `дизайн`, assert topic `Дизайн` is shown.

---

### Task 3: Implement product Search UI

**Files:**
- Create: `app/src/main/java/com/inspira/app/ui/ProductSearchScreenContent.kt`

**Interfaces:**
- Consumes: `LocalLibrarySearch.search(query)`.
- Produces: editable `BasicTextField` with content description `Поиск по библиотеке`.

- [ ] **Step 1: Use real query state**

Start at `"дизайн"` only to preserve the accepted reference's initial semantic state; the field must be fully editable.

- [ ] **Step 2: Render custom reference-family field**

Do not use default Material `TextField` chrome. Build a rounded custom surface around `BasicTextField` with existing Inspira colors/radii.

- [ ] **Step 3: Render result summary from the query result**

Show topic and material counts derived from current results.

- [ ] **Step 4: Render topic results from `LocalSearchResult.topics`**

Use deterministic text/card styling; no hard-coded `Темы (1)`.

- [ ] **Step 5: Render material results from `LocalSearchResult.materials`**

Display title, tags, media type and source. Product search cards may be compact and style-consistent; exact visual parity is tuned after real ACTUAL is available.

- [ ] **Step 6: Render explicit no-results state**

When both result lists are empty, display `Ничего не найдено` and a short hint to change the query.

---

### Task 4: Route production Search to the interactive screen

**Files:**
- Modify: `app/src/main/java/com/inspira/app/ui/InspiraApp.kt`

**Interfaces:**
- Replace only:

```kotlin
InspiraDestination.SEARCH -> CanonicalSearchScreenContent()
```

with:

```kotlin
InspiraDestination.SEARCH -> ProductSearchScreenContent()
```

- [ ] **Step 1: Patch exact current blob only**

Do not touch any Home/Saved/detail code while changing this route.

- [ ] **Step 2: Verify expected Git blob before branch update**

Generate replacement from exact current branch blob and compare diff; it must contain exactly one production route-line change.

---

### Task 5: Verify R3 honestly

- [ ] **Step 1: Source audit**

Production `InspiraApp` must call `ProductSearchScreenContent()`; old `CanonicalSearchScreenContent()` must still exist untouched.

- [ ] **Step 2: Run pure search tests when JVM runner is available**

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.LocalLibrarySearchTest
```

- [ ] **Step 3: Run interaction tests when Android/Robolectric runner is available**

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.ProductSearchInteractionTest
```

- [ ] **Step 4: Capture Search ACTUAL after behavior is proven**

Expect visual differences initially because production Search is no longer a static fake. Use that real DIFF to tune the interactive screen toward the accepted canonical reference without removing behavior.

- [ ] **Step 5: No false GREEN**

Unavailable hosted runner remains `infrastructure_blocked`; source-level checks do not equal Android test PASS.
