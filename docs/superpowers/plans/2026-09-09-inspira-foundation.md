# Inspira Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the first working Android Inspira shell with approved visual language, fixed navigation, local material fixtures, material detail, and testable domain/navigation foundations ready for real Android Share import.

**Architecture:** Kotlin + Jetpack Compose using feature-oriented packages. Domain models and repositories are vendor-neutral; UI consumes state holders/view models, while Android Share/OCR/AI providers are added in later plans behind interfaces defined here.

**Tech Stack:** Kotlin, Android Gradle Plugin, Jetpack Compose Material 3, Navigation Compose, Kotlin coroutines/Flow, Room (introduced when persistence starts), JUnit, Compose UI testing.

**Spec:** `docs/superpowers/specs/2026-09-09-inspira-design.md`

## Global Constraints
- Platform: Android.
- UI language: Russian.
- Bottom navigation: exactly `Темы`, `Сохранённое`, `Создать`, `Поиск`.
- Approved references under `design/approved/` are the visual source of truth.
- Original source content and AI-derived content must remain distinguishable.
- External AI/OCR providers must not be referenced directly from Compose UI.
- No API keys or tokens in source control.
- Behavior changes use TDD: failing test first, then minimal implementation.

---

## File structure

```text
app/
  src/main/java/com/loftfull/inspira/
    App.kt
    MainActivity.kt
    design/
      InspiraTheme.kt
      InspiraColors.kt
      InspiraTypography.kt
      InspiraShapes.kt
      InspiraSpacing.kt
    navigation/
      AppDestination.kt
      InspiraNavHost.kt
      BottomNavigationBar.kt
    domain/model/
      Material.kt
      MediaItem.kt
      Topic.kt
      Tag.kt
      ProcessingState.kt
      KnowledgeModels.kt
    data/fixture/
      FixtureLibraryRepository.kt
      FixtureContent.kt
    domain/repository/
      LibraryRepository.kt
    feature/topics/
      TopicsScreen.kt
      TopicsViewModel.kt
    feature/saved/
      SavedScreen.kt
      SavedViewModel.kt
    feature/material/
      MaterialDetailScreen.kt
      MaterialDetailViewModel.kt
    feature/create/
      CreateScreen.kt
    feature/search/
      SearchScreen.kt
    feature/components/
      MaterialCard.kt
      TopicCard.kt
      TagChip.kt
      SectionHeader.kt
      SourceMetaCard.kt
  src/test/java/com/loftfull/inspira/
    navigation/AppDestinationTest.kt
    domain/model/MaterialTest.kt
    data/fixture/FixtureLibraryRepositoryTest.kt
  src/androidTest/java/com/loftfull/inspira/
    navigation/BottomNavigationTest.kt
    feature/topics/TopicsScreenTest.kt
    feature/material/MaterialDetailScreenTest.kt
```

---

### Task 1: Android project + destination contract

**Files:**
- Create: `settings.gradle.kts`
- Create: `build.gradle.kts`
- Create: `gradle/libs.versions.toml`
- Create: `app/build.gradle.kts`
- Create: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/java/com/loftfull/inspira/navigation/AppDestination.kt`
- Test: `app/src/test/java/com/loftfull/inspira/navigation/AppDestinationTest.kt`

**Interfaces:**
- Produces: `enum class AppDestination(val route: String, val label: String)` with `TOPICS`, `SAVED`, `CREATE`, `SEARCH`.

- [ ] **Step 1: Write the failing navigation contract test**

```kotlin
class AppDestinationTest {
    @Test
    fun `primary destinations are fixed and ordered`() {
        assertEquals(
            listOf("Темы", "Сохранённое", "Создать", "Поиск"),
            AppDestination.entries.map { it.label }
        )
    }
}
```

- [ ] **Step 2: Run the unit test and verify RED**

Run:
```bash
./gradlew testDebugUnitTest --tests '*AppDestinationTest*'
```
Expected: compilation/test failure because `AppDestination` does not yet exist.

- [ ] **Step 3: Implement the minimum destination enum**

```kotlin
enum class AppDestination(val route: String, val label: String) {
    TOPICS("topics", "Темы"),
    SAVED("saved", "Сохранённое"),
    CREATE("create", "Создать"),
    SEARCH("search", "Поиск")
}
```

- [ ] **Step 4: Run the test and verify GREEN**

```bash
./gradlew testDebugUnitTest --tests '*AppDestinationTest*'
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add settings.gradle.kts build.gradle.kts gradle app
 git commit -m "build: initialize Inspira Android project"
```

---

### Task 2: Domain models and provenance primitives

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/Material.kt`
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/MediaItem.kt`
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/Topic.kt`
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/Tag.kt`
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/ProcessingState.kt`
- Create: `app/src/main/java/com/loftfull/inspira/domain/model/KnowledgeModels.kt`
- Test: `app/src/test/java/com/loftfull/inspira/domain/model/MaterialTest.kt`

**Interfaces:**
- Produces: immutable `Material`, `MediaItem`, `Topic`, `Tag`, `SourceLocator`, `KnowledgeFragment` data classes.

- [ ] **Step 1: Write a failing provenance test**

```kotlin
class MaterialTest {
    @Test
    fun `knowledge fragment always identifies its source material`() {
        val fragment = KnowledgeFragment(
            id = "fragment-1",
            materialId = "material-1",
            source = SourceLocator.ImageRegion(mediaItemId = "image-1", normalizedBounds = RectFValue(0f, 0f, 1f, 1f)),
            title = "Рабочее место",
            content = "Минимализм помогает сосредоточиться"
        )
        assertEquals("material-1", fragment.materialId)
    }
}
```

- [ ] **Step 2: Verify RED**

```bash
./gradlew testDebugUnitTest --tests '*MaterialTest*'
```
Expected: missing type compilation failure.

- [ ] **Step 3: Implement minimum immutable domain types**

Use sealed `SourceLocator` variants: `CaptionRange`, `ImageRegion`, `VideoRange`, `OcrBlock`, `TranscriptSegment`, `ExternalLink`.

- [ ] **Step 4: Verify GREEN**

```bash
./gradlew testDebugUnitTest --tests '*MaterialTest*'
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/loftfull/inspira/domain app/src/test/java/com/loftfull/inspira/domain
 git commit -m "feat: add material and provenance domain model"
```

---

### Task 3: Inspira design tokens

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/design/InspiraColors.kt`
- Create: `app/src/main/java/com/loftfull/inspira/design/InspiraTypography.kt`
- Create: `app/src/main/java/com/loftfull/inspira/design/InspiraShapes.kt`
- Create: `app/src/main/java/com/loftfull/inspira/design/InspiraSpacing.kt`
- Create: `app/src/main/java/com/loftfull/inspira/design/InspiraTheme.kt`

**Interfaces:**
- Produces: `InspiraTheme`, `InspiraSpacing`, semantic colors and shape tokens consumed by all screens.

- [ ] **Step 1: Write a Compose token smoke test**
Create `app/src/androidTest/java/com/loftfull/inspira/design/InspiraThemeTest.kt` that sets `InspiraTheme { Text("Тест") }` and asserts the text exists.

- [ ] **Step 2: Run connected test and verify RED**

```bash
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.loftfull.inspira.design.InspiraThemeTest
```
Expected: compile failure because theme is missing.

- [ ] **Step 3: Implement tokens from the approved visual references**
Use a near-white background, deep navy text, indigo/lavender primary accent, subtle cool borders, 14/18/22dp rounded shape family, and compact 4/8/12/16/20/24/32dp spacing scale. Do not add unrelated decorative colors.

- [ ] **Step 4: Run connected test and verify GREEN**

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/loftfull/inspira/design app/src/androidTest/java/com/loftfull/inspira/design
 git commit -m "feat: add Inspira visual design system"
```

---

### Task 4: Fixture repository and shared content components

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/domain/repository/LibraryRepository.kt`
- Create: `app/src/main/java/com/loftfull/inspira/data/fixture/FixtureLibraryRepository.kt`
- Create: `app/src/main/java/com/loftfull/inspira/data/fixture/FixtureContent.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/components/MaterialCard.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/components/TopicCard.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/components/TagChip.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/components/SectionHeader.kt`
- Test: `app/src/test/java/com/loftfull/inspira/data/fixture/FixtureLibraryRepositoryTest.kt`

**Interfaces:**
- `LibraryRepository.observeTopics(): Flow<List<Topic>>`
- `LibraryRepository.observeSavedMaterials(): Flow<List<Material>>`
- `LibraryRepository.observeMaterial(id: String): Flow<Material?>`

- [ ] **Step 1: Write failing repository test** asserting fixture topics include `Дизайн` and fixture materials preserve tags/source type.
- [ ] **Step 2: Verify RED** with `./gradlew testDebugUnitTest --tests '*FixtureLibraryRepositoryTest*'`.
- [ ] **Step 3: Implement repository + fixtures matching approved Russian mockup content.**
- [ ] **Step 4: Verify GREEN.**
- [ ] **Step 5: Commit** with `feat: add fixture knowledge library`.

---

### Task 5: Bottom navigation and app shell

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/App.kt`
- Create: `app/src/main/java/com/loftfull/inspira/MainActivity.kt`
- Create: `app/src/main/java/com/loftfull/inspira/navigation/BottomNavigationBar.kt`
- Create: `app/src/main/java/com/loftfull/inspira/navigation/InspiraNavHost.kt`
- Test: `app/src/androidTest/java/com/loftfull/inspira/navigation/BottomNavigationTest.kt`

**Interfaces:**
- `@Composable fun InspiraApp(repository: LibraryRepository)`

- [ ] **Step 1: Write failing UI test** asserting all four labels are visible and `Теги`/`Уведомления` are not bottom destinations.
- [ ] **Step 2: Verify RED.**
- [ ] **Step 3: Implement Material 3 scaffold and Navigation Compose graph.**
- [ ] **Step 4: Verify GREEN.**
- [ ] **Step 5: Commit** with `feat: add fixed Inspira navigation shell`.

---

### Task 6: Topics and Saved screens with approved card hierarchy

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/feature/topics/TopicsViewModel.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/topics/TopicsScreen.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/saved/SavedViewModel.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/saved/SavedScreen.kt`
- Test: `app/src/androidTest/java/com/loftfull/inspira/feature/topics/TopicsScreenTest.kt`

**Interfaces:**
- `TopicsViewModel.uiState: StateFlow<TopicsUiState>`
- `SavedViewModel.uiState: StateFlow<SavedUiState>`

- [ ] **Step 1: Write failing Topics test** asserting `Темы`, `Дизайн`, `Недавно сохранённые` and one fixture card title are present.
- [ ] **Step 2: Verify RED.**
- [ ] **Step 3: Implement the screen using `01-home-topics` reference and shared components.**
- [ ] **Step 4: Add Saved test** asserting filter chips `Все`, `Фото`, `Видео`, `Карусели` and saved cards are present.
- [ ] **Step 5: Implement Saved using `02-saved-grid` reference and verify all UI tests GREEN.**
- [ ] **Step 6: Commit** with `feat: add topics and saved library screens`.

---

### Task 7: Material detail workspace

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/feature/material/MaterialDetailViewModel.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/material/MaterialDetailScreen.kt`
- Test: `app/src/androidTest/java/com/loftfull/inspira/feature/material/MaterialDetailScreenTest.kt`

**Interfaces:**
- Route: `material/{materialId}`
- Actions emitted as sealed `MaterialAction`: `OpenAi`, `OpenOcr`, `AddNote`, `CreateFragment`, `OpenMore`.

- [ ] **Step 1: Write failing detail test** asserting title, topic/source/format cards, tags, AI summary, author caption and five contextual actions.
- [ ] **Step 2: Verify RED.**
- [ ] **Step 3: Implement using `05-post-details` reference.**
- [ ] **Step 4: Add navigation assertion from a material card to `material/{id}`.**
- [ ] **Step 5: Verify GREEN.**
- [ ] **Step 6: Commit** with `feat: add material detail workspace`.

---

### Task 8: Create/Search placeholders that are real navigation surfaces

**Files:**
- Create: `app/src/main/java/com/loftfull/inspira/feature/create/CreateScreen.kt`
- Create: `app/src/main/java/com/loftfull/inspira/feature/search/SearchScreen.kt`
- Test: `app/src/androidTest/java/com/loftfull/inspira/navigation/BottomNavigationTest.kt`

**Interfaces:**
- `CreateScreen` exposes creation entry points without generating fake outputs.
- `SearchScreen` renders fixture/local results and query/filter state.

- [ ] **Step 1: Extend failing navigation test** to click `Создать` and `Поиск` and assert screen headings.
- [ ] **Step 2: Verify RED.**
- [ ] **Step 3: Implement Create entry surface and Search using `04-search-recommendations` hierarchy.**
- [ ] **Step 4: Verify GREEN.**
- [ ] **Step 5: Run all unit/instrumentation tests.**
- [ ] **Step 6: Commit** with `feat: complete phase-one app shell`.

---

## Definition of done for this plan
- Android app builds.
- Four bottom destinations are implemented and tested.
- Topics, Saved and Material Detail reproduce the approved visual hierarchy with fixture data.
- Search/Create are navigable real surfaces, not dead buttons.
- Domain model already supports provenance required by later OCR/AI/import phases.
- No Instagram scraping, AI vendor or OCR vendor dependency is introduced in Phase 1.
- No screen is called complete without loading/empty-ready state hooks in its UI state model.

## Self-review
- Spec coverage for Phase 1: navigation, design system, domain provenance, topics, saved, material detail, create/search foundations are covered.
- Import/OCR/AI/video/presentation execution is intentionally deferred to later plans; their visual references remain part of the handoff.
- No `TBD`, `TODO`, or unspecified implementation placeholder is used as an implementation instruction.
