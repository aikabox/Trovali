package com.example.fcm

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SecurityActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_BAN_SENDER = "com.example.action.BAN_SENDER"
        const val EXTRA_SENDER_ID = "extra_sender_id"
        const val EXTRA_SENDER_NAME = "extra_sender_name"
        const val EXTRA_SENDER_TOKEN = "extra_sender_token"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_BAN_SENDER) return
        val senderId = intent.getStringExtra(EXTRA_SENDER_ID)?.trim().orEmpty()
        if (senderId.isBlank()) return
        val senderName = intent.getStringExtra(EXTRA_SENDER_NAME).orEmpty()
        val senderToken = intent.getStringExtra(EXTRA_SENDER_TOKEN).orEmpty()
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                SyncEngine.banDeviceAndPropagate(
                    context = appContext,
                    targetId = senderId,
                    targetName = senderName,
                    targetToken = senderToken
                )
                if (notificationId != -1) {
                    val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(notificationId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
