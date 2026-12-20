package com.inspira.app.recovery

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The visible half of the background import.
 *
 * The import runs in the background, so the notification is the only place
 * where the user can see that it continues, that it failed or that it was
 * cancelled. The tests below pin that contract, including the degradation
 * when the device refuses to show anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportStatusTest {
    private lateinit var context: Context
    private lateinit var notifications: NotificationManager

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        notifications = context.getSystemService(NotificationManager::class.java)
        shadowOf(notifications).setNotificationsEnabled(true)
    }

    @After fun cleanup() {
        notifications.cancelAll()
        context.deleteDatabase("recovery-library.db")
    }

    private fun announced(): Notification? =
        shadowOf(notifications).getNotification(ImportFinishedNotificationId)

    private fun headline(notification: Notification?): String? =
        notification?.extras?.getString(Notification.EXTRA_TITLE)

    @Test fun aFinishedImportAnnouncesTheOutcome() {
        ImportStatus(context, notify = true).finished("Материал", "READY")
        val notification = announced()
        assertNotNull(notification)
        assertEquals("Импорт завершён", headline(notification))
    }

    @Test fun aPartiallyFinishedImportSaysSo() {
        ImportStatus(context, notify = true).finished("Материал", "PARTIAL")
        assertEquals("Импорт завершён частично", headline(announced()))
    }

    @Test fun aRetryIsAnnouncedAsAContinuation() {
        // A retryable failure puts the material back into the queue. The
        // import continues, and the user must not see it as abandoned.
        ImportStatus(context, notify = true).finished("Материал", "QUEUED")
        assertEquals("Импорт будет повторён", headline(announced()))
    }

    @Test fun aCancelledImportIsAnnounced() {
        ImportStatus(context, notify = true).finished("Материал", "CANCELLED")
        assertEquals("Импорт отменён", headline(announced()))
    }

    @Test fun aRunningImportIsNotAnnouncedAsFinished() {
        ImportStatus(context, notify = true).finished("Материал", "PROCESSING")
        assertNull(announced())
    }

    @Test fun everyOutcomeHasItsOwnHeadline() {
        // The state of the material decides what the user is told. Two
        // outcomes may never share a headline, otherwise the user cannot
        // tell a finished import from a continuing one.
        val headlines = listOf("READY", "PARTIAL", "QUEUED", "CANCELLED", "FAILED", "ERROR")
            .map { importOutcomeHeadline(it) }
        assertTrue(headlines.all { it != null })
        assertEquals(headlines.size, headlines.distinct().size)
        // A running import has no summary at all.
        assertNull(importOutcomeHeadline("PROCESSING"))
        assertNull(importOutcomeHeadline(""))
    }

    @Test fun nothingIsAnnouncedWhenTheUserDoesNotWantIt() {
        ImportStatus(context, notify = false).finished("Материал", "READY")
        assertNull(announced())
    }

    @Test fun aRevokedPermissionDegradesInsteadOfCrashing() {
        // The user revoked the notification permission while the import ran.
        shadowOf(notifications).setNotificationsEnabled(false)
        val status = ImportStatus(context, notify = true)
        assertFalse(status.notificationsAllowed())
        status.finished("Материал", "READY")
        assertNull(announced())
    }

    @Test fun theForegroundNotificationCarriesTheDataSyncServiceType() {
        // Android 14 refuses a foreground service whose type is not declared.
        val info = ImportStatus(context, notify = true).foregroundInfo("Материал")
        assertEquals(ImportForegroundNotificationId, info.notificationId)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, info.serviceType)
    }

    @Test fun theForegroundNotificationIsOngoingAndOnTheImportChannel() {
        val info = ImportStatus(context, notify = true).foregroundInfo("Материал")
        assertTrue(info.notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(ImportNotificationChannel, info.notification.channel)
    }

    @Test fun aRequeuedImportAnnouncesThatItContinues() {
        // The integration of the store and the status: the worker puts the
        // material back into the queue, and the user sees the continuation.
        val store = LibraryStore(context)
        try {
            val id = store.saveUrl("https://www.instagram.com/p/retry-notification/")
            val claimed = store.claimImport(id, 0)
            assertEquals("PROCESSING", claimed?.state)
            store.editImport(id, 0) { it.put("state", "QUEUED") }
            val state = store.find(id)?.state.orEmpty()
            assertEquals("QUEUED", state)
            ImportStatus(context, notify = true).finished("Материал", state)
            assertEquals("Импорт будет повторён", headline(announced()))
        } finally {
            store.close()
        }
    }
}
