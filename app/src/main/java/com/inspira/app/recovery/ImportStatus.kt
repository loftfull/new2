package com.inspira.app.recovery

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.ForegroundInfo
import com.inspira.app.MainActivity

internal const val ImportNotificationChannel = "recovery_imports"
internal const val ImportForegroundNotificationId = 4201
internal const val ImportFinishedNotificationId = 4202

/**
 * The headline of the summary that closes a background import.
 *
 * The state of the material decides what the user is told. A retryable
 * failure puts the material back into the queue: the import did not stop, it
 * continues, and the user has to see that - otherwise a material that is
 * still being fetched looks abandoned. A running import has no summary at
 * all, the ongoing notification says so.
 */
internal fun importOutcomeHeadline(state: String): String? = when (ImportState.of(state)) {
    ImportState.Ready -> "Импорт завершён"
    ImportState.Partial -> "Импорт завершён частично"
    ImportState.Queued -> "Импорт будет повторён"
    ImportState.Cancelled -> "Импорт отменён"
    ImportState.Failed, ImportState.Error -> "Импорт не удался"
    else -> null
}

/**
 * The visible half of a background import.
 *
 * Until now the import was completely invisible: the work happened in the
 * background, the system was free to kill it and the user had no idea
 * whether a link was still being fetched or already failed. The status object
 * gives the import a foreground notification while it runs and a short
 * summary when it is done.
 *
 * Every platform call is guarded. A device that refuses the foreground
 * service - because the notification permission was revoked, because the
 * manufacturer blocks it, or because the platform version does not know the
 * service type - must still finish the import, only without the status.
 */
internal class ImportStatus(context: Context, private val notify: Boolean) {
    private val app = context.applicationContext
    private val notifications: NotificationManager? = app.getSystemService(NotificationManager::class.java)

    /** True when the system is allowed to show the status at all. */
    fun notificationsAllowed(): Boolean {
        val service = notifications ?: return false
        return service.areNotificationsEnabled()
    }

    /** The ongoing notification that keeps the import alive and visible. */
    fun foregroundInfo(title: String): ForegroundInfo {
        val notification = build(
            title = title.ifBlank { "Материал" },
            text = "Фоновая обработка: загрузка и разбор",
            ongoing = true,
        )
        return ForegroundInfo(
            ImportForegroundNotificationId,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    /** The short summary that closes the background work. */
    fun finished(title: String, state: String) {
        if (!notify) return
        val service = notifications ?: return
        val headline = importOutcomeHeadline(state) ?: return
        // A device that revoked the permission shows nothing. The import
        // still finishes; only the status is missing.
        if (!notificationsAllowed()) return
        val notification = build(
            title = headline,
            text = title.ifBlank { "Материал" }.take(120),
            ongoing = false,
        )
        runCatching { service.notify(ImportFinishedNotificationId, notification) }
    }

    private fun build(title: String, text: String, ongoing: Boolean): Notification {
        val builder = Notification.Builder(app, channel())
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setContentIntent(openLibrary())
        if (ongoing) builder.setOngoing(true).setProgress(0, 0, true)
        else builder.setAutoCancel(true)
        return builder.build()
    }

    private fun channel(): String {
        val service = notifications ?: return ImportNotificationChannel
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            service.getNotificationChannel(ImportNotificationChannel) == null) {
            service.createNotificationChannel(NotificationChannel(
                ImportNotificationChannel,
                "Фоновая обработка",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Статус импорта материалов и файлов" })
        }
        return ImportNotificationChannel
    }

    private fun openLibrary(): PendingIntent {
        val intent = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(app, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
