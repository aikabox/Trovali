package com.example.notifications

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.TrovaliApplication
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.local.TrovaliDatabase
import com.example.data.model.LocationRequestLogKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class RequestLogNotificationText(
    val title: String,
    val body: String
)

object RequestLogNotifier {

    const val GROUP_KEY = "trovali_silent_request_log_group"
    const val SUMMARY_NOTIFICATION_ID = 24000
    const val NOTIFICATION_ID_BASE = 24001
    private const val NOTIFICATION_ID_MASK = 0x0FFF
    const val NOTIFICATION_ID_MAX = NOTIFICATION_ID_BASE + NOTIFICATION_ID_MASK

    fun notificationIdForRequester(requesterId: String): Int =
        NOTIFICATION_ID_BASE + (requesterId.hashCode() and NOTIFICATION_ID_MASK)

    fun formatKindLabel(kind: LocationRequestLogKind): String = when (kind) {
        LocationRequestLogKind.SINGLE -> "Posizione"
        LocationRequestLogKind.ONLINE_WATCH -> "Attesa online"
        LocationRequestLogKind.LIVE -> "Live"
    }

    fun formatRequestTime(
        timestampMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.ITALIAN
    ): String = SimpleDateFormat("HH:mm", locale).apply {
        this.timeZone = timeZone
    }.format(Date(timestampMillis))

    fun formatRequestNotificationText(
        senderName: String,
        kind: LocationRequestLogKind,
        unreadCountForSender: Int,
        timeFormatted: String
    ): RequestLogNotificationText {
        val cleanName = senderName.trim().ifBlank { "Dispositivo" }
        val kindLabel = formatKindLabel(kind)
        val title = "$cleanName ha chiesto la tua posizione"
        val body = if (unreadCountForSender <= 1) {
            "$kindLabel • $timeFormatted"
        } else {
            "$unreadCountForSender richieste • ultima: $kindLabel alle $timeFormatted"
        }
        return RequestLogNotificationText(title = title, body = body)
    }

    fun formatRequestSummaryText(
        distinctSenders: Int,
        totalUnread: Int
    ): RequestLogNotificationText {
        val safeSenders = distinctSenders.coerceAtLeast(1)
        val safeTotal = totalUnread.coerceAtLeast(safeSenders)
        val title = if (safeSenders == 1) {
            "1 dispositivo ti ha cercato"
        } else {
            "$safeSenders dispositivi ti hanno cercato"
        }
        val body = if (safeTotal == 1) {
            "1 richiesta non ancora letta"
        } else {
            "$safeTotal richieste non ancora lette"
        }
        return RequestLogNotificationText(title = title, body = body)
    }

    suspend fun showSilentRequestNotification(
        context: Context,
        requesterId: String,
        requesterName: String,
        kind: LocationRequestLogKind,
        requestedAtMillis: Long
    ) {
        if (requesterId.isBlank()) return
        if (!hasNotificationPermission(context)) return

        val appContext = context.applicationContext
        val prefs = LocalPreferencesDataStore(appContext)
        val viewedAt = prefs.getSnapshot().lastRequestLogViewedAtMillis
        val db = TrovaliDatabase.getInstance(appContext)
        val unreadForSender = db.locationRequestLogDao()
            .countAuthorizedUnreadForRequester(requesterId, viewedAt)
            .coerceAtLeast(1)

        val notificationId = notificationIdForRequester(requesterId)
        val contentText = formatRequestNotificationText(
            senderName = requesterName,
            kind = kind,
            unreadCountForSender = unreadForSender,
            timeFormatted = formatRequestTime(requestedAtMillis)
        )
        val pendingIntent = buildOpenLogPendingIntent(appContext, notificationId)

        val notification = NotificationCompat.Builder(
            appContext,
            TrovaliApplication.REQUEST_LOG_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(contentText.title)
            .setContentText(contentText.body)
            .setWhen(requestedAtMillis)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setContentIntent(pendingIntent)
            .build()

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(notificationId, notification) }

        val activeSenderCount = runCatching {
            nm.activeNotifications.count { it.id in NOTIFICATION_ID_BASE..NOTIFICATION_ID_MAX }
        }.getOrDefault(0)

        if (activeSenderCount >= 2) {
            val totalUnread = runCatching {
                db.locationRequestLogDao()
                    .countAuthorizedUnreadTotal(viewedAt)
                    .coerceAtLeast(activeSenderCount)
            }.getOrDefault(activeSenderCount)
            val summaryText = formatRequestSummaryText(
                distinctSenders = activeSenderCount,
                totalUnread = totalUnread
            )
            val summaryNotification = NotificationCompat.Builder(
                appContext,
                TrovaliApplication.REQUEST_LOG_CHANNEL_ID
            )
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(summaryText.title)
                .setContentText(summaryText.body)
                .setWhen(requestedAtMillis)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setContentIntent(buildOpenLogPendingIntent(appContext, SUMMARY_NOTIFICATION_ID))
                .build()
            runCatching { nm.notify(SUMMARY_NOTIFICATION_ID, summaryNotification) }
        }
    }

    fun cancelAll(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        runCatching {
            nm.activeNotifications
                .filter { it.id == SUMMARY_NOTIFICATION_ID || it.id in NOTIFICATION_ID_BASE..NOTIFICATION_ID_MAX }
                .forEach { nm.cancel(it.id) }
            nm.cancel(SUMMARY_NOTIFICATION_ID)
        }
    }

    private fun buildOpenLogPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_REQUEST_LOG, true)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
