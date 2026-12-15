package com.inspira.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AndroidShellContractTest {
    @Test
    fun applicationUsesInspiraTheme() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertEquals(R.style.Theme_Inspira, activity.applicationInfo.theme)
    }

    @Test
    fun productionActivityAppliesSafeDrawingInsetsButVisualRootKeepsDefaultModifier() {
        val activitySource = File("src/main/java/com/inspira/app/MainActivity.kt").readText()
        val rootSource = File("src/main/java/com/inspira/app/ui/InspiraTypographyRoot.kt").readText()

        assertTrue(activitySource.contains("enableEdgeToEdge()"))
        assertTrue(activitySource.contains("Modifier.safeDrawingPadding()"))
        assertTrue(rootSource.contains("fun InspiraRoot(modifier: Modifier = Modifier)"))
    }
}
