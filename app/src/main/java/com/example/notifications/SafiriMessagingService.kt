package com.example.notifications

import com.example.database.SafiriFirestoreRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class SafiriMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        // FCM invokes this callback on a worker thread. Sign-in also retries registration.
        runBlocking {
            withTimeoutOrNull(5_000L) {
                SafiriFirestoreRepository(applicationContext).saveDeviceMessagingToken(uid, token)
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (data["recipientUid"] != uid) return
        if (data["type"] !in listOf("bus_alert", "student_status", "school_trip")) return
        val danger = data["severity"] == "DANGER"
        val id = data["alertId"] ?: data["eventId"] ?: message.messageId ?: return
        SafiriNotificationManager.sendNotification(
            this,
            if (danger) SafiriNotificationManager.CHANNEL_EMERGENCY else SafiriNotificationManager.CHANNEL_BOARDING,
            id.hashCode(),
            if (danger) "Safiri emergency" else "Safiri transit update",
            message.notification?.body ?: "Open Safiri for details."
        )
    }
}
