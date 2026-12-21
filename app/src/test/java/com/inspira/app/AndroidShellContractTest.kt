package com.inspira.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AndroidShellContractTest {
    @Test
    fun launcherAndAndroidSharesResolveToOneNonDocumentTask() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val activity = ComponentName(context, MainActivity::class.java)
        val packageManager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val text = Intent(Intent.ACTION_SEND).setType("text/plain")
        val fileTypes = listOf("image/png", "video/mp4", "application/pdf")
        val files = listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE).flatMap { action ->
            fileTypes.map { type -> Intent(action).setType(type) }
        }
        for (intent in listOf(launcher, text) + files) {
            val resolved = packageManager.queryIntentActivities(intent.setPackage(context.packageName), 0).single()
            assertEquals(activity.className, resolved.activityInfo.name)
            assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, resolved.activityInfo.launchMode)
            assertEquals(ActivityInfo.DOCUMENT_LAUNCH_NEVER, resolved.activityInfo.documentLaunchMode)
        }
    }

    @Test
    fun applicationUsesInspiraTheme() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertEquals(R.style.Theme_Inspira, activity.applicationInfo.theme)
    }

    @Test
    fun productionRecoveryShellHandlesInsetsForContentAndNavigation() {
        val source = File("src/main/java/com/inspira/app")
        val activity = source.resolve("MainActivity.kt").readText()
        val recovery = source.resolve("recovery/RecoveryApp.kt").readText()
        val bottomBar = source.resolve("recovery/RecoveryCatalog.kt").readText().substringAfter("fun RecoveryBottomBar(")

        assertTrue(activity.contains("enableEdgeToEdge()"))
        assertTrue(activity.contains("RecoveryApp(share)"))
        assertTrue(activity.contains(".safeDrawingPadding()"))
        assertTrue(recovery.contains("WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)"))
        assertTrue(recovery.contains(".statusBarsPadding()"))
        assertTrue(recovery.contains("RecoveryBottomBar(nav)"))
        assertTrue(bottomBar.contains("WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)"))
    }
}
