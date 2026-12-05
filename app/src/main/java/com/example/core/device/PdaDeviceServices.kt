package com.example.core.device

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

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

    fun readVisibleWindowSummary(): String {
        val svc = accessibilityInstance
            ?: return "Accessibility service is not connected. Enable PDA in Android Accessibility Settings first."
        val root = svc.rootInActiveWindow
            ?: return "No active window tree exposed right now."
        val items = mutableListOf<String>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty() && items.size < 20) {
            val (node, depth) = queue.removeFirst()
            val label = sequenceOf(
                node.text?.toString(),
                node.contentDescription?.toString()
            ).mapNotNull { it?.trim() }.firstOrNull { it.isNotEmpty() }
            if (label != null) {
                val tag = if (node.isClickable) "[clickable] " else ""
                items += "$tag${label.take(70)}"
            }
            if (depth < 8) {
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { child ->
                        queue.add(child to (depth + 1))
                    }
                }
            }
        }
        val pkg = root.packageName?.toString().orEmpty().ifBlank { "unknown" }
        return if (items.isEmpty()) {
            "Window $pkg has no readable text or content-description labels."
        } else {
            "Window: $pkg\n" + items.distinct().joinToString("\n") { "• $it" }
        }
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

object ScreenCaptureBus {
    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _status = MutableStateFlow("Inactive")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _lastFrameSummary = MutableStateFlow("")
    val lastFrameSummary: StateFlow<String> = _lastFrameSummary.asStateFlow()

    private val _lastCapturedAtMillis = MutableStateFlow<Long?>(null)
    val lastCapturedAtMillis: StateFlow<Long?> = _lastCapturedAtMillis.asStateFlow()

    private val _lastCapturedFilePath = MutableStateFlow("")
    val lastCapturedFilePath: StateFlow<String> = _lastCapturedFilePath.asStateFlow()

    internal fun update(
        active: Boolean,
        message: String,
        frameSummary: String? = null,
        capturedFilePath: String? = null
    ) {
        _isCapturing.value = active
        _status.value = message
        if (frameSummary != null) {
            _lastFrameSummary.value = frameSummary
            _lastCapturedAtMillis.value = System.currentTimeMillis()
        }
        if (capturedFilePath != null) {
            _lastCapturedFilePath.value = capturedFilePath
        }
    }

    fun clearCapturedFrame() {
        val path = _lastCapturedFilePath.value
        if (path.isNotBlank()) {
            runCatching { File(path).delete() }
        }
        _lastCapturedFilePath.value = ""
        _lastFrameSummary.value = ""
        _lastCapturedAtMillis.value = null
    }
}

/**
 * Foreground mediaProjection service that captures a single metadata-checked frame upon explicit
 * user consent and remains stoppable from notification or Phone Control screen.
 */
class PdaScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isTearingDown = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            tearDown("Stopped by user")
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            ScreenCaptureBus.update(false, "Consent missing or cancelled")
            stopSelf()
            return START_NOT_STICKY
        }

        isTearingDown.set(false)
        releaseResourcesOnly()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgsType)
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = mgr?.getMediaProjection(resultCode, data)
        if (projection == null) {
            tearDown("MediaProjection unavailable")
            return START_NOT_STICKY
        }
        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                tearDown("Screen capture ended by OS")
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, mainHandler)

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(360)
        val height = metrics.heightPixels.coerceAtLeast(640)
        val density = metrics.densityDpi.coerceAtLeast(160)

        runCatching {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage()
                if (img != null) {
                    var summary = ""
                    var savedPath = ""
                    try {
                        val w = img.width
                        val h = img.height
                        val timestampNs = img.timestamp
                        val plane = img.planes.firstOrNull()
                        if (plane != null) {
                            val bmp = copyRgbaPlaneBufferToBitmap(
                                buffer = plane.buffer,
                                width = w,
                                height = h,
                                pixelStride = plane.pixelStride,
                                rowStride = plane.rowStride,
                                maxEdgePx = 1440
                            )
                            val outFile = File(cacheDir, CAPTURE_CACHE_FILE_NAME)
                            FileOutputStream(outFile).use { fos ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 85, fos)
                            }
                            bmp.recycle()
                            savedPath = outFile.absolutePath
                            summary = "RGBA_8888 frame ${w}x${h} captured -> ${outFile.length() / 1024} KB JPEG (ts=${timestampNs / 1_000_000}ms)"
                        } else {
                            summary = "RGBA_8888 frame ${w}x${h} captured without pixel plane"
                        }
                        completeSingleShotCapture(
                            message = "Screen frame ready (${w}x${h})",
                            frameSummary = summary,
                            capturedFilePath = savedPath.ifBlank { null }
                        )
                    } catch (e: Exception) {
                        tearDown("Capture frame error: ${e.localizedMessage ?: "unable to decode"}")
                    } finally {
                        img.close()
                    }
                }
            }, mainHandler)
            virtualDisplay = projection.createVirtualDisplay(
                "PDA-ScreenAwareness",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
            ScreenCaptureBus.update(true, "MediaProjection capturing single frame (${width}x${height})")
        }.onFailure {
            tearDown(it.localizedMessage ?: "Screen capture failed")
        }
        return START_NOT_STICKY
    }

    private fun releaseResourcesOnly() {
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        val proj = mediaProjection
        val cb = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (proj != null && cb != null) {
            runCatching { proj.unregisterCallback(cb) }
        }
        runCatching { proj?.stop() }
    }

    private fun completeSingleShotCapture(
        message: String,
        frameSummary: String?,
        capturedFilePath: String?
    ) {
        if (!isTearingDown.compareAndSet(false, true)) return
        releaseResourcesOnly()
        ScreenCaptureBus.update(
            active = false,
            message = message,
            frameSummary = frameSummary,
            capturedFilePath = capturedFilePath
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun tearDown(message: String) {
        if (!isTearingDown.compareAndSet(false, true)) return
        releaseResourcesOnly()
        ScreenCaptureBus.update(false, message)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isTearingDown.set(true)
        releaseResourcesOnly()
        if (ScreenCaptureBus.isCapturing.value) {
            ScreenCaptureBus.update(false, "Stopped")
        }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "PDA Screen Awareness",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            511,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            512,
            Intent(this, PdaScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("PDA Screen Awareness Active")
            .setContentText("MediaProjection screen sharing active. Tap Stop to end.")
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "pda_screen_capture_channel"
        private const val NOTIFICATION_ID = 7702
        const val ACTION_STOP = "com.example.action.STOP_SCREEN_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CAPTURE_CACHE_FILE_NAME = "pda_screen_capture_latest.jpg"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, PdaScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PdaScreenCaptureService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        /**
         * Pure stride-trimmed RGBA_8888 to ARGB int array conversion (for Robolectric & device capture).
         */
        fun computeRowTrimmedArgbPixels(
            rgbaBytes: ByteArray,
            width: Int,
            height: Int,
            pixelStride: Int,
            rowStride: Int
        ): IntArray {
            require(width > 0 && height > 0) { "Invalid image dimensions ${width}x${height}" }
            require(pixelStride >= 4) { "Expected >= 4 bytes per RGBA pixel, got $pixelStride" }
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val rowBase = y * rowStride
                val dstRow = y * width
                for (x in 0 until width) {
                    val idx = rowBase + x * pixelStride
                    if (idx + 3 >= rgbaBytes.size) break
                    val r = rgbaBytes[idx].toInt() and 0xFF
                    val g = rgbaBytes[idx + 1].toInt() and 0xFF
                    val b = rgbaBytes[idx + 2].toInt() and 0xFF
                    val a = rgbaBytes[idx + 3].toInt() and 0xFF
                    pixels[dstRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return pixels
        }

        fun copyRgbaPlaneBufferToBitmap(
            buffer: ByteBuffer,
            width: Int,
            height: Int,
            pixelStride: Int,
            rowStride: Int,
            maxEdgePx: Int = 1440
        ): Bitmap {
            val dup = buffer.duplicate()
            dup.rewind()
            val bytes = ByteArray(dup.remaining())
            dup.get(bytes)
            val argb = computeRowTrimmedArgbPixels(bytes, width, height, pixelStride, rowStride)
            val fullBitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
            val maxDim = maxOf(width, height)
            if (maxDim <= maxEdgePx || maxEdgePx <= 0) return fullBitmap
            val scale = maxEdgePx.toFloat() / maxDim.toFloat()
            val targetW = (width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(fullBitmap, targetW, targetH, true)
            if (scaled !== fullBitmap) fullBitmap.recycle()
            return scaled
        }
    }
}

object ScreenAwarenessHelper {
    fun createScreenCaptureConsentIntent(context: Context): Intent? {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: return null
        return mgr.createScreenCaptureIntent()
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(reqIntent) }
            .onFailure { runCatching { context.startActivity(fallback) } }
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

    @Suppress("DEPRECATION")
    fun hasUsageStatsAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasNotificationPolicyAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun openAccessibilitySettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openNotificationListenerSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openUsageAccessSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openNotificationPolicySettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openAppSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
