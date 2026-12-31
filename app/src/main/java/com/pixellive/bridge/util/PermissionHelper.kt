package com.pixellive.bridge.util

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.pixellive.bridge.service.LiveBridgeNotificationListenerService
import com.pixellive.bridge.service.OrderEtaAccessibilityService

data class PermissionSnapshot(
    val postNotificationsGranted: Boolean,
    val promotedNotificationsGranted: Boolean,
    val notificationListenerEnabled: Boolean,
    val batteryUnrestricted: Boolean,
    val accessibilityServiceEnabled: Boolean,
    val smsPermissionGranted: Boolean = false,
    val calendarPermissionGranted: Boolean = false,
    val exactAlarmGranted: Boolean = false
) {
    val allCoreGranted: Boolean
        get() = postNotificationsGranted &&
            promotedNotificationsGranted &&
            notificationListenerEnabled &&
            batteryUnrestricted
}

object PermissionHelper {

    fun snapshot(context: Context): PermissionSnapshot {
        val am = context.getSystemService(android.app.AlarmManager::class.java)
        return PermissionSnapshot(
            postNotificationsGranted = hasPostNotificationsPermission(context),
            promotedNotificationsGranted = canPostPromotedNotifications(context),
            notificationListenerEnabled = isNotificationListenerEnabled(context),
            batteryUnrestricted = isIgnoringBatteryOptimizations(context),
            accessibilityServiceEnabled = isAccessibilityServiceEnabled(context),
            smsPermissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED,
            calendarPermissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED,
            exactAlarmGranted = runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
        )
    }

    fun hasPostNotificationsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun canPostPromotedNotifications(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        return nm.canPostPromotedNotifications()
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val expectedComponent = ComponentName(
            context,
            LiveBridgeNotificationListenerService::class.java
        ).flattenToString()
        val expectedShort = ComponentName(
            context,
            LiveBridgeNotificationListenerService::class.java
        ).flattenToShortString()
        return enabledListeners.split(":").any {
            it.equals(expectedComponent, ignoreCase = true) ||
                it.equals(expectedShort, ignoreCase = true)
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(AccessibilityManager::class.java)
        val enabledServices = am.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        val targetClass = OrderEtaAccessibilityService::class.java.name
        return enabledServices.any {
            val info = it.resolveInfo?.serviceInfo
            info?.packageName == context.packageName && info.name == targetClass
        }
    }

    fun openPromotedNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, intent) {
            openAppNotificationSettings(context, context.packageName)
        }
    }

    fun openNotificationListenerSettings(context: Context) {
        val detailIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
            putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(
                    context,
                    LiveBridgeNotificationListenerService::class.java
                ).flattenToString()
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, detailIntent) {
            val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivitySafely(context, fallback)
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, requestIntent) {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivitySafely(context, fallback)
        }
    }

    fun openAppNotificationSettings(context: Context, targetPackage: String) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, targetPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, intent) {
            openAppDetailsSettings(context, targetPackage)
        }
    }

    fun openAppDetailsSettings(context: Context, targetPackage: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$targetPackage")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, intent)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafely(context, intent)
    }

    private fun startActivitySafely(
        context: Context,
        intent: Intent,
        fallback: (() -> Unit)? = null
    ) {
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!launched) {
            fallback?.invoke()
        }
    }
}
