package com.inspira.app.recovery

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35])
class ImportLayoutMatrixTest(private val width: Int, private val scale: Float) {
    @get:Rule val compose = createComposeRule()

    @Test fun chooserAndSaveStayReachableForEmptyAndLongLink() {
        RuntimeEnvironment.setQualifiers("ru-rRU-w${width}dp-h640dp-xhdpi")
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            compose.setContent {
                val density = LocalDensity.current
                val configuration = Configuration(LocalConfiguration.current).apply { fontScale = scale }
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale), LocalConfiguration provides configuration) {
                    RecoveryTheme {
                        AddMaterialSheet(null, null, store, emptyList(), TagAliases(), emptyList(), null,
                            null, null, emptyList(), {}, {}, {}, {}, {}, { _, _, _, _ -> },
                            previewLoader = { _, _ -> null })
                    }
                }
            }
            compose.onNodeWithTag("paste-link").assertIsDisplayed()
            compose.onNodeWithText("Выбрать файлы").assertIsDisplayed()
            compose.onNodeWithText("Создать карусель").assertIsDisplayed()
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            val longLink = "https://example.invalid/path?query=" + "very-long-segment_0123".repeat(12)
            compose.onNodeWithTag("import-url").performTextReplacement(longLink)
            compose.onNodeWithTag("import-url").assertTextContains(longLink)
            compose.onNodeWithText("Вставить").assertDoesNotExist()
            compose.onNodeWithContentDescription("Копировать").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dp / {1}×")
        fun combinations(): List<Array<Any>> = listOf(320, 360, 393, 412, 480).flatMap { width ->
            listOf(1f, 1.3f, 1.5f, 2f).map { scale -> arrayOf(width, scale) }
        }
    }
}
