package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppNotificationEntity
import com.example.data.VastumDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Phase 5 FCM & Real-Time Cloud Push Receiver (`HmtFcmPushReceiver`).
 * Handles incoming Firebase Cloud Messaging (FCM) data payloads and internal cloud-event
 * push broadcasts (`BOOKING_CREATED`, `BOOKING_CONFIRMED`, `PAYMENT_CAPTURED`,
 * `PROPERTY_MODERATED_ACTIVE`, `PROPERTY_MODERATED_REJECTED`), posts a high-priority
 * system notification on the dedicated transactional channel, and persists the alert
 * in Room's `notifications` table.
 */
class HmtFcmPushReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val parsed = EngagementNotificationManager.parseFcmPayloadExtras(intent.extras) ?: return

        // Display transactional system notification
        EngagementNotificationManager.postTransactionalPushNotification(
            context = context,
            title = parsed.title,
            message = parsed.message,
            eventType = parsed.eventType
        )

        // Persist in local Room cache for in-app notification bell
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = VastumDatabase.getInstance(context.applicationContext).vastumDao()
                dao.insertNotification(
                    AppNotificationEntity(
                        targetRole = parsed.targetRole,
                        title = parsed.title,
                        message = parsed.message,
                        eventType = parsed.eventType
                    )
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_FCM_PUSH_EVENT = "com.example.action.FCM_PUSH_EVENT"
    }
}
