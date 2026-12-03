package com.example.core.device

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CapturedDeviceNotification(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postedAtMillis: Long
)

object PdaDeviceServiceBridge {
    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    private val _activeForegroundPackage = MutableStateFlow("")
    val activeForegroundPackage: StateFlow<String> = _activeForegroundPackage.asStateFlow()

    private val _notificationListenerConnected = MutableStateFlow(false)
    val notificationListenerConnected: StateFlow<Boolean> = _notificationListenerConnected.asStateFlow()

    private val _recentNotifications = MutableStateFlow<List<CapturedDeviceNotification>>(emptyList())
    val recentNotifications: StateFlow<List<CapturedDeviceNotification>> = _recentNotifications.asStateFlow()

    internal var accessibilityInstance: PdaAccessibilityService? = null

    internal fun onAccessibilityConnected(service: PdaAccessibilityService?) {
        accessibilityInstance = service
        _accessibilityConnected.value = service != null
    }

    internal fun onForegroundWindowChanged(pkg: String) {
        if (pkg.isNotBlank()) _activeForegroundPackage.value = pkg
    }

    internal fun onNotificationListenerChanged(connected: Boolean) {
        _notificationListenerConnected.value = connected
    }

    internal fun recordNotification(item: CapturedDeviceNotification) {
        val current = _recentNotifications.value.filterNot { it.key == item.key }
        _recentNotifications.value = (listOf(item) + current).take(25)
    }

    fun clearCapturedNotifications() {
        _recentNotifications.value = emptyList()
    }

    fun performGlobalNavigationAction(action: Int): Boolean {
        val svc = accessibilityInstance ?: return false
        return svc.performGlobalAction(action)
    }

    fun clickVisibleButtonByText(textQuery: String): Boolean {
        val svc = accessibilityInstance ?: return false
        val root = svc.rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(textQuery)
        for (node in matches) {
            if (clickNodeOrParent(node)) return true
        }
        return false
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return false
    }
}

/**
 * User-enabled AccessibilityService for optional UI control actions (Back, Home, Recents,
 * and explicit button click assistance). Never performs hidden actions without user consent.
 */
class PdaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        PdaDeviceServiceBridge.onAccessibilityConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isNotBlank() && event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            PdaDeviceServiceBridge.onForegroundWindowChanged(pkg)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        PdaDeviceServiceBridge.onAccessibilityConnected(null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        PdaDeviceServiceBridge.onAccessibilityConnected(null)
        super.onDestroy()
    }
}

/**
 * User-enabled NotificationListenerService to read and summarize recent alerts locally.
 */
class PdaNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        PdaDeviceServiceBridge.onNotificationListenerChanged(true)
        runCatching {
            activeNotifications?.take(15)?.forEach { pushSbn(it) }
        }
    }

    override fun onListenerDisconnected() {
        PdaDeviceServiceBridge.onNotificationListenerChanged(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) pushSbn(sbn)
    }

    private fun pushSbn(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        PdaDeviceServiceBridge.recordNotification(
            CapturedDeviceNotification(
                key = sbn.key,
                packageName = sbn.packageName,
                title = title.take(80),
                text = text.take(180),
                postedAtMillis = sbn.postTime
            )
        )
    }
}

object ScreenAwarenessHelper {
    fun createScreenCaptureConsentIntent(context: Context): Intent? {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: return null
        return mgr.createScreenCaptureIntent()
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, PdaAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val expected = ComponentName(context, PdaNotificationListenerService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun openAccessibilitySettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openNotificationListenerSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
