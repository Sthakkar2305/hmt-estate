package com.example.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.UserRole

data class CuteNotificationTemplate(
    val title: String,
    val message: String,
    val category: String
)

data class FcmPushPayload(
    val title: String,
    val message: String,
    val eventType: String,
    val targetRole: String,
    val remoteEntityId: String = ""
)

/**
 * Zomato-style cute, witty, and engaging local notification manager + Phase 5 FCM Transactional Push router
 * for HMT Estate (Himmatnagar).
 * Uses Play-policy-compliant inexact AlarmManager scheduling and Android 13+ permission checks.
 */
object EngagementNotificationManager {

    const val CHANNEL_ID = "hmt_estate_cute_alerts"
    const val TRANSACTIONAL_CHANNEL_ID = "hmt_estate_fcm_transactional"
    private const val CHANNEL_NAME = "HMT Estate Property Alerts"
    private const val CHANNEL_DESC = "Fun daily property nudges, live listing updates, and visit reminders"
    private const val TRANS_CHANNEL_NAME = "HMT Estate Bookings & Payment Updates"
    private const val TRANS_CHANNEL_DESC = "Real-time FCM alerts for site visits, moderation decisions, and payments"
    private const val PREFS_NAME = "hmt_engagement_notifs_prefs"
    private const val KEY_ENABLED = "cute_notifs_enabled"
    private const val KEY_LAST_INDEX = "cute_notifs_last_index"
    private const val KEY_LAST_ROLE = "cute_notifs_last_role"
    private const val ALARM_REQUEST_CODE = 8301

    private val buyerTemplates = listOf(
        CuteNotificationTemplate(
            title = "Chai pi li? Ab apna dream ghar dekho ☕🏡",
            message = "Fresh direct-owner homes & shops in Himmatnagar are waiting for you. Tap to explore!",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Rent bhar bhar ke thak gaye? 😅🔑",
            message = "Find your own home in Mahavirnagar, Sahakari Jin or Motipura on HMT Estate today!",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Padosi pooch rahe hain naya ghar kab le rahe ho! 🤭🏠",
            message = "Beat the rush — check newly listed zero-brokerage properties in Himmatnagar now.",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Weekend plan? Ek cute site visit kar lein! 🗓️💛",
            message = "Book a safe guided visit with one tap — your phone number always stays private.",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Dil mein ghar, haath mein phone 📱✨",
            message = "Use smart filters to find your exact budget home, shop, or plot in Himmatnagar!",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Aaj kuch bada karte hain! 🚀🏪",
            message = "Looking for a shop, office, or NA plot in Himmatnagar? Fresh live listings are just a tap away.",
            category = "ENGAGEMENT"
        )
    )

    private val sellerTemplates = listOf(
        CuteNotificationTemplate(
            title = "Khali ghar ya shop pada hai? Paisa kamao! 💸🏢",
            message = "Post your Himmatnagar property with live camera photos & go live for buyers instantly.",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Himmatnagar buyers actively search kar rahe hain 👀🔥",
            message = "Open your Seller Hub to check visit requests and keep your listing at the top!",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Acchi photo = 3x zyada buyers! 📸✨",
            message = "Clear daylight camera photos help sell or rent your property faster on HMT Estate.",
            category = "ENGAGEMENT"
        ),
        CuteNotificationTemplate(
            title = "Direct buyer, zero tension! 🤝🏡",
            message = "Track your live listings, boost visibility, and confirm buyer visits right from your Seller Hub.",
            category = "ENGAGEMENT"
        )
    )

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val cuteChannel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = CHANNEL_DESC
                enableVibration(true)
            }
            val transactionalChannel = NotificationChannel(
                TRANSACTIONAL_CHANNEL_ID,
                TRANS_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = TRANS_CHANNEL_DESC
                enableVibration(true)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(cuteChannel)
            manager?.createNotificationChannel(transactionalChannel)
        }
    }

    fun parseFcmPayloadExtras(extras: android.os.Bundle?): FcmPushPayload? {
        if (extras == null) return null
        val title = (extras.getString("title") ?: extras.getString("gcm.notification.title")).orEmpty().trim()
        val body = (extras.getString("body") ?: extras.getString("message") ?: extras.getString("gcm.notification.body")).orEmpty().trim()
        if (title.isBlank() && body.isBlank()) return null

        val eventType = extras.getString("eventType")?.trim()?.ifBlank { "FCM_PUSH" } ?: "FCM_PUSH"
        val targetRole = extras.getString("targetRole")?.trim()?.ifBlank {
            if (eventType.contains("OWNER") || eventType.contains("MODERATED") || eventType == "BOOKING_CREATED") "OWNER" else "USER"
        } ?: "USER"
        val entityId = extras.getString("entityId").orEmpty().trim()

        return FcmPushPayload(
            title = title.ifBlank { "HMT Estate Update" },
            message = body.ifBlank { "Tap to view your latest property update in Himmatnagar." },
            eventType = eventType,
            targetRole = targetRole,
            remoteEntityId = entityId
        )
    }

    fun postTransactionalPushNotification(
        context: Context,
        title: String,
        message: String,
        eventType: String = "FCM_PUSH",
        notificationId: Int = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        createNotificationChannel(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("fcm_event_type", eventType)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, TRANSACTIONAL_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun isEngagementEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)
    }

    fun setEngagementEnabled(context: Context, enabled: Boolean, role: UserRole) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_LAST_ROLE, role.name)
            .apply()
        if (enabled) {
            schedulePeriodicCuteNotifications(context, role)
        } else {
            cancelPeriodicNotifications(context)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun nextCuteTemplate(context: Context, role: UserRole): CuteNotificationTemplate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pool = if (role == UserRole.OWNER) sellerTemplates else buyerTemplates
        val lastIdx = prefs.getInt(KEY_LAST_INDEX, -1)
        val nextIdx = (lastIdx + 1) % pool.size
        prefs.edit()
            .putInt(KEY_LAST_INDEX, nextIdx)
            .putString(KEY_LAST_ROLE, role.name)
            .apply()
        return pool[nextIdx]
    }

    fun getSavedRole(context: Context): UserRole {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_ROLE, UserRole.USER.name)
        return runCatching { UserRole.valueOf(raw ?: UserRole.USER.name) }.getOrDefault(UserRole.USER)
    }

    fun postSystemNotification(
        context: Context,
        title: String,
        message: String,
        notificationId: Int = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        createNotificationChannel(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun sendInstantCuteNotification(context: Context, role: UserRole): CuteNotificationTemplate {
        val template = nextCuteTemplate(context, role)
        postSystemNotification(context, template.title, template.message)
        return template
    }

    fun schedulePeriodicCuteNotifications(context: Context, role: UserRole) {
        if (!isEngagementEnabled(context)) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_ROLE, role.name)
            .apply()

        createNotificationChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, EngagementNotificationReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Friendly half-day inexact repeating reminder (Play-policy & battery friendly)
        val triggerAtMs = System.currentTimeMillis() + AlarmManager.INTERVAL_HALF_DAY
        alarmManager.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            triggerAtMs,
            AlarmManager.INTERVAL_HALF_DAY,
            pendingIntent
        )
    }

    fun cancelPeriodicNotifications(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, EngagementNotificationReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }
}
