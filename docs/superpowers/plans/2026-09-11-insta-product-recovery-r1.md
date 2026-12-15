# INSTA Product Recovery R1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Establish a trustworthy product-first recovery baseline by removing the canonical-reference documentation contradiction and making the Android application shell explicit, edge-to-edge safe, themed, and installable without changing accepted screen geometry.

**Architecture:** Keep the current Compose screens and all existing visual-reference assets unchanged. Production-only Android shell behavior is applied from `MainActivity` via an explicit application theme and `safeDrawingPadding`, while Roborazzi continues to call `InspiraRoot()` without production system-bar insets so the locked 768x1480 app-content reference remains stable.

**Tech Stack:** Kotlin, Jetpack Compose, AndroidX Activity 1.13, Robolectric/JUnit 4, Android XML resources.

**Spec:** `docs/superpowers/specs/2026-09-11-insta-product-recovery-design.md`

## Global Constraints

- Bottom navigation remains exactly `Темы · Сохранённое · Теги · Поиск`.
- `product/screen-manifest.json` is the authoritative per-screen source reference under the precedence rules in `AGENTS.md` and the fidelity amendment.
- Do not regenerate canonical PNGs or change visual thresholds/masks.
- Do not add a new QA subsystem or validator family.
- Do not add AI/OCR/network/persistence work in R1.
- Production system-bar handling must not change the Roborazzi locked app-content viewport.
- Never claim Android GREEN until an Android/Robolectric runner actually executes the branch.

---

### Task 1: Remove the canonical-source documentation contradiction

**Files:**
- Modify: `design/SOURCE_ASSET_INVENTORY.md`
- Read-only authority: `product/screen-manifest.json`
- Read-only authority: `AGENTS.md`

**Interfaces:**
- Consumes: `product/screen-manifest.json.screens[].canonicalSourceAsset`
- Produces: one human-readable inventory whose Phase-1 canonical filenames agree exactly with the authoritative manifest.

- [ ] **Step 1: Replace conflicting Phase-1 rows**

The first five rows must be exactly:

```markdown
| topics | `библиотека_знаний_сохранённые_идеи.png` | original accepted Home / Topics authority |
| saved | `сохранённое_идеи_и_вдохновение.png` | saved-material grid authority |
| tags | `библиотека_тегов_дизайн_и_вдохновение.png` | tag/cluster view authority |
| search | `поиск_дизайна_в_библиотеке_знаний.png` | original accepted Search authority |
| material-detail | `детали_публикации_вдохновляющее_рабочее_пространс.png` | original accepted Material Detail authority |
```

- [ ] **Step 2: Reclassify later variants as non-authoritative feature references**

State explicitly that later files such as `интерфейс_inspira_с_сохранёнными_идеями.png`, `поиск_вдохновения_для_рабочего_места.png`, and `детали_сохранённой_публикации_о_дизайне.png` may contribute non-conflicting feature detail but do not supersede Phase-1 layout/navigation/style.

- [ ] **Step 3: Source audit**

Read both files and confirm the five `canonicalSourceAsset` values appear verbatim in `SOURCE_ASSET_INVENTORY.md` and no sentence claims that a later Home/Search/Detail supersedes them.

- [ ] **Step 4: Commit**

```bash
git add design/SOURCE_ASSET_INVENTORY.md
git commit -m "docs: align source inventory with canonical manifest"
```

---

### Task 2: Define an executable Android shell contract first

**Files:**
- Create: `app/src/test/java/com/inspira/app/AndroidShellContractTest.kt`
- Test target: `app/src/main/AndroidManifest.xml`
- Test target: `app/src/main/java/com/inspira/app/MainActivity.kt`
- Test target: `app/src/main/java/com/inspira/app/ui/InspiraTypographyRoot.kt`

**Interfaces:**
- Consumes: `MainActivity`, `InspiraRoot(modifier: Modifier = Modifier)` after Task 3.
- Produces: regression coverage that the app uses its own theme and production root accepts shell insets without changing the no-argument visual-test entry point.

- [ ] **Step 1: Write the failing Robolectric theme test**

```kotlin
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AndroidShellContractTest {
    @Test
    fun application_uses_inspira_theme() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(R.style.Theme_Inspira, activity.applicationInfo.theme)
    }
}
```

- [ ] **Step 2: Add a source-contract test for the production-only inset boundary**

Keep this intentionally small rather than creating a new validator framework:

```kotlin
@Test
fun production_activity_applies_safe_drawing_insets_but_visual_root_keeps_default_modifier() {
    val activitySource = File("src/main/java/com/inspira/app/MainActivity.kt").readText()
    val rootSource = File("src/main/java/com/inspira/app/ui/InspiraTypographyRoot.kt").readText()

    assertTrue(activitySource.contains("enableEdgeToEdge()"))
    assertTrue(activitySource.contains("Modifier.safeDrawingPadding()"))
    assertTrue(rootSource.contains("fun InspiraRoot(modifier: Modifier = Modifier)"))
}
```

- [ ] **Step 3: Run focused test and verify RED**

Run:

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.AndroidShellContractTest
```

Expected before Task 3 implementation: compile/test failure because `Theme_Inspira` and the modifier-aware root do not yet exist.

- [ ] **Step 4: Commit the RED contract**

```bash
git add app/src/test/java/com/inspira/app/AndroidShellContractTest.kt
git commit -m "test: define Android shell recovery contract"
```

---

### Task 3: Implement the minimal production Android shell

**Files:**
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/java/com/inspira/app/MainActivity.kt`
- Modify: `app/src/main/java/com/inspira/app/ui/InspiraTypographyRoot.kt`
- Create: `app/src/main/res/values/strings.xml`
- Create: `app/src/main/res/values/colors.xml`
- Create: `app/src/main/res/values/themes.xml`
- Create: `app/src/main/res/drawable/ic_launcher_foreground.xml`
- Create: `app/src/main/res/mipmap-anydpi/ic_launcher.xml`
- Create: `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`

**Interfaces:**
- Produces: `@style/Theme.Inspira`, `@string/app_name`, launcher resource `@mipmap/ic_launcher`, and `InspiraRoot(modifier: Modifier = Modifier)`.
- Preserves: `CanonicalHomeActualCaptureTest` and other Roborazzi tests can continue calling `InspiraRoot()` with no modifier.

- [ ] **Step 1: Add application resources**

`strings.xml`:

```xml
<resources>
    <string name="app_name">Inspira</string>
</resources>
```

`colors.xml`:

```xml
<resources>
    <color name="inspira_background">#F7F8FC</color>
    <color name="inspira_system_bar">#F7F8FC</color>
    <color name="inspira_launcher_background">#F1EEFF</color>
</resources>
```

- [ ] **Step 2: Add a deterministic light application theme**

`themes.xml`:

```xml
<resources>
    <style name="Theme.Inspira" parent="android:style/Theme.Material.Light.NoActionBar">
        <item name="android:fontFamily">sans</item>
        <item name="android:windowActionModeOverlay">true</item>
        <item name="android:windowLightStatusBar">true</item>
        <item name="android:windowLightNavigationBar">true</item>
        <item name="android:statusBarColor">@android:color/transparent</item>
        <item name="android:navigationBarColor">@android:color/transparent</item>
        <item name="android:windowBackground">@color/inspira_background</item>
    </style>
</resources>
```

- [ ] **Step 3: Make manifest use owned resources**

Application attributes must include:

```xml
android:icon="@mipmap/ic_launcher"
android:label="@string/app_name"
android:theme="@style/Theme.Inspira"
```

Do not add permissions.

- [ ] **Step 4: Make `InspiraRoot` modifier-aware without changing default visual-test geometry**

```kotlin
@Composable
fun InspiraRoot(modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        InspiraTypographyScope {
            InspiraApp()
        }
    }
}
```

- [ ] **Step 5: Apply production edge-to-edge and safe drawing insets only from `MainActivity`**

```kotlin
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
        InspiraRoot(
            modifier = Modifier.safeDrawingPadding(),
        )
    }
}
```

Required imports:

```kotlin
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
```

- [ ] **Step 6: Add deterministic launcher resources**

Use a simple local vector foreground with the existing purple accent family and an adaptive icon on API 26+. Do not introduce generated binary assets or a new design dependency.

- [ ] **Step 7: Run focused shell test**

Run:

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.AndroidShellContractTest
```

Expected: PASS.

- [ ] **Step 8: Run existing navigation/capture compile surface**

Run:

```bash
./gradlew :app:testDebugUnitTest --tests com.inspira.app.CanonicalNavigationInteractionTest --tests com.inspira.app.CanonicalHomeActualCaptureTest
```

Expected: tests compile and execute without changing the no-argument `InspiraRoot()` capture entry point.

- [ ] **Step 9: Commit**

```bash
git add app/src/main/AndroidManifest.xml app/src/main/java/com/inspira/app/MainActivity.kt app/src/main/java/com/inspira/app/ui/InspiraTypographyRoot.kt app/src/main/res app/src/test/java/com/inspira/app/AndroidShellContractTest.kt
git commit -m "fix: recover Android application shell"
```

---

### Task 4: Verify R1 without inventing GREEN

**Files:**
- Read: `app/build/reports/tests/`
- Read: `build/visual-qa/local-phase1.json` when produced
- Modify only if executable evidence exposes a defect.

**Interfaces:**
- Consumes: existing `verify-phase1.cmd` / `tools.visual_qa.local_phase1`.
- Produces: executable evidence or an explicit infrastructure-blocked state.

- [ ] **Step 1: Run source-level consistency checks**

Confirm:

- manifest references `Theme.Inspira` and `@string/app_name`;
- `InspiraRoot()` remains callable with no arguments;
- no canonical PNG, manifest hash, raster threshold, mask, or bottom-navigation contract changed.

- [ ] **Step 2: Run full local verification when Android toolchain is available**

Windows:

```bat
verify-phase1.cmd
```

Cross-platform:

```bash
python -m tools.visual_qa.local_phase1 --repo-root .
```

- [ ] **Step 3: Classify evidence correctly**

- If repository steps execute and pass: record exact command/head and PASS evidence.
- If hosted Actions still returns `steps=null` / no runner: classify `infrastructure_blocked`, not code failure.
- If local Android tooling is unavailable: report `not_executed`, not GREEN.

- [ ] **Step 4: Commit only evidence-driven fixes**

Do not create another QA-hardening layer to compensate for unavailable execution.
