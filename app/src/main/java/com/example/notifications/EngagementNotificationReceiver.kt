package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Fires cute, Zomato-style periodic engagement notifications to bring users back to HMT Estate.
 */
class EngagementNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!EngagementNotificationManager.isEngagementEnabled(context)) return
        val role = EngagementNotificationManager.getSavedRole(context)
        EngagementNotificationManager.sendInstantCuteNotification(context, role)
    }
}
