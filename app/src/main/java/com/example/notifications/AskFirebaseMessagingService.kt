package com.example.notifications

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AskFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "FCM registration token refreshed")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "ASK Appointment Update"
        val body = message.notification?.body
            ?: message.data["body"]
            ?: "A CSC partner appointment request was updated."
        val targetRole = message.data["targetRole"] ?: ""
        val channelId = if (targetRole.equals("ADMIN", ignoreCase = true)) {
            NotificationHelper.CHANNEL_ADMIN_ALERTS
        } else {
            NotificationHelper.CHANNEL_PARTNER_ALERTS
        }

        NotificationHelper.showNotification(
            context = applicationContext,
            channelId = channelId,
            title = title,
            message = body
        )
    }

    private companion object {
        const val TAG = "AskFCMService"
    }
}
