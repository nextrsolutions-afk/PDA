package com.example.core.device

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import java.util.TimeZone

data class DeviceVoiceCapabilities(
    val androidSdkInt: Int,
    val hasMicrophoneHardware: Boolean,
    val hasRecordAudioPermission: Boolean,
    val hasNotificationPermission: Boolean,
    val isSpeechRecognitionAvailable: Boolean,
    val speechRecognitionServices: List<String>,
    val ttsEnginePackages: List<String>,
    val isBluetoothAudioConnected: Boolean,
    val isWiredHeadsetConnected: Boolean,
    val isScreenInteractive: Boolean,
    val isPowerSaveMode: Boolean,
    val isIgnoringBatteryOptimizations: Boolean,
    val isDeviceIdleMode: Boolean = false
)

data class DeviceAppInfo(
    val label: String,
    val packageName: String
)

data class DeviceContactInfo(
    val name: String,
    val phone: String
)

data class DeviceCalendarEvent(
    val id: Long,
    val title: String,
    val startMillis: Long,
    val endMillis: Long
)

class DeviceIntegrationManager(private val context: Context) {

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun getLaunchableApps(): List<DeviceAppInfo> = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = context.packageManager.queryIntentActivities(intent, 0)
        resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(context.packageManager).toString()
            DeviceAppInfo(label = label, packageName = pkg)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())

    fun launchAppByNameOrPackage(query: String): Result<String> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("App name or package is required."))
        }
        val apps = getLaunchableApps()
        val match = apps.firstOrNull {
            it.label.lowercase() == clean || it.packageName.lowercase() == clean
        } ?: apps.firstOrNull {
            it.label.lowercase().contains(clean)
        } ?: return Result.failure(IllegalArgumentException("No installed app matching '$query' found."))

        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return Result.failure(IllegalStateException("${match.label} cannot be launched directly."))
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            "Launched ${match.label}"
        }
    }

    fun lookupContacts(query: String): Result<List<DeviceContactInfo>> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return Result.failure(SecurityException("Contacts permission is not granted."))
        }
        val clean = query.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Contact search query is required."))
        }
        return runCatching {
            val results = mutableListOf<DeviceContactInfo>()
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("%$clean%")
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (nameIdx < 0 || numIdx < 0) return@use
                while (cursor.moveToNext() && results.size < 10) {
                    results.add(
                        DeviceContactInfo(
                            name = cursor.getString(nameIdx).orEmpty(),
                            phone = cursor.getString(numIdx).orEmpty()
                        )
                    )
                }
            }
            results.toList()
        }
    }

    fun readUpcomingCalendarEvents(limit: Int = 10): Result<List<DeviceCalendarEvent>> {
        if (!hasPermission(Manifest.permission.READ_CALENDAR)) {
            return Result.failure(SecurityException("Calendar read permission is not granted."))
        }
        val boundedLimit = limit.coerceIn(1, 50)
        return runCatching {
            val events = mutableListOf<DeviceCalendarEvent>()
            val now = System.currentTimeMillis()
            val projection = arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND
            )
            val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DELETED} != 1"
            val args = arrayOf(now.toString())
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                args,
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Events._ID)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
                val startIdx = cursor.getColumnIndex(CalendarContract.Events.DTSTART)
                val endIdx = cursor.getColumnIndex(CalendarContract.Events.DTEND)
                if (idIdx < 0 || titleIdx < 0 || startIdx < 0 || endIdx < 0) return@use
                while (cursor.moveToNext() && events.size < boundedLimit) {
                    events.add(
                        DeviceCalendarEvent(
                            id = cursor.getLong(idIdx),
                            title = cursor.getString(titleIdx).orEmpty(),
                            startMillis = cursor.getLong(startIdx),
                            endMillis = cursor.getLong(endIdx)
                        )
                    )
                }
            }
            events.toList()
        }
    }

    fun insertDeviceCalendarEvent(
        title: String,
        description: String,
        startMillis: Long,
        endMillis: Long
    ): Result<Long> {
        if (!hasPermission(Manifest.permission.WRITE_CALENDAR) ||
            !hasPermission(Manifest.permission.READ_CALENDAR)
        ) {
            return Result.failure(SecurityException("Calendar permissions are not granted."))
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return Result.failure(IllegalArgumentException("Calendar event title is required."))
        }
        if (startMillis <= 0L || endMillis < startMillis) {
            return Result.failure(IllegalArgumentException("Invalid calendar event time range."))
        }
        return runCatching {
            var calendarId: Long? = null
            val selection = "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
            val args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                selection,
                args,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    calendarId = cursor.getLong(0)
                }
            }
            val targetCalId = calendarId
                ?: throw IllegalStateException("No writable device calendar account found.")

            val values = ContentValues().apply {
                put(CalendarContract.Events.DTSTART, startMillis)
                put(CalendarContract.Events.DTEND, endMillis)
                put(CalendarContract.Events.TITLE, cleanTitle)
                put(CalendarContract.Events.DESCRIPTION, description)
                put(CalendarContract.Events.CALENDAR_ID, targetCalId)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to insert calendar event.")
            uri.lastPathSegment?.toLongOrNull() ?: 0L
        }
    }

    fun getLastKnownCoarseLocation(): Result<Pair<Double, Double>> {
        if (!hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        ) {
            return Result.failure(SecurityException("Location permission is not granted."))
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return Result.failure(IllegalStateException("Location service unavailable."))
        val location = try {
            lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
        } catch (_: SecurityException) {
            return Result.failure(SecurityException("Location permission is not granted."))
        } catch (_: IllegalArgumentException) {
            return Result.failure(IllegalStateException("No supported coarse location provider available."))
        } ?: return Result.failure(IllegalStateException("No recent coarse location cached."))
        return Result.success(location.latitude to location.longitude)
    }

    fun openDeviceSettings(settingType: String): Result<String> = runCatching {
        val useNotificationSettings = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val action = when (settingType.trim().lowercase()) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "notifications" -> if (useNotificationSettings) {
                Settings.ACTION_APP_NOTIFICATION_SETTINGS
            } else {
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            }
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "date", "time" -> Settings.ACTION_DATE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply {
            if (useNotificationSettings && action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                data = Uri.fromParts("package", context.packageName, null)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened device $settingType settings"
    }

    fun openAppPermissionsSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun shareText(title: String, body: String) {
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            val chooser = Intent.createChooser(sendIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    fun shareFileUri(uri: Uri, mimeType: String, title: String, extraText: String = ""): Result<String> = runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_STREAM, uri)
            if (extraText.isNotBlank()) {
                putExtra(Intent.EXTRA_TEXT, extraText)
            }
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        "Opened Android share sheet for \"$title\"."
    }

    fun openExternalUrl(url: String): Boolean {
        val clean = url.trim()
        if (!isSafeWebUrl(clean)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun prepareEmailDraft(
        recipientEmail: String,
        subject: String,
        body: String
    ): Result<String> = runCatching {
        val cleanRecipient = recipientEmail.trim()
        require(cleanRecipient.isNotEmpty()) { "Recipient email or handle is required." }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:${Uri.encode(cleanRecipient)}")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(cleanRecipient))
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened email draft for $cleanRecipient in your email app (not auto-sent)."
    }

    fun prepareSmsDraft(
        phoneNumber: String,
        messageBody: String
    ): Result<String> = runCatching {
        val cleanNumber = phoneNumber.trim()
        require(cleanNumber.isNotEmpty()) { "Recipient phone number is required." }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${Uri.encode(cleanNumber)}")
            putExtra("sms_body", messageBody)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened SMS draft for $cleanNumber in your messaging app (not auto-sent)."
    }

    fun openGoogleAppShortcut(
        packageName: String,
        fallbackUrl: String,
        label: String
    ): Result<String> = runCatching {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            "Opened $label"
        } else {
            val cleanUrl = fallbackUrl.trim()
            require(isSafeWebUrl(cleanUrl)) { "Fallback URL must use http or https." }
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            "Opened $label in browser"
        }
    }

    fun openWhatsAppChat(phoneOrText: String, prefillText: String = ""): Result<String> = runCatching {
        val cleanPhone = phoneOrText.filter { it.isDigit() }
        val uri = if (cleanPhone.length >= 7) {
            val encodedText = Uri.encode(prefillText)
            Uri.parse("https://wa.me/$cleanPhone" + if (prefillText.isNotBlank()) "?text=$encodedText" else "")
        } else {
            val encoded = Uri.encode(prefillText.ifBlank { phoneOrText })
            Uri.parse("https://wa.me/?text=$encoded")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened WhatsApp chat handoff (user sends manually)."
    }

    fun openYouTubeSearch(query: String): Result<String> = runCatching {
        val clean = query.trim().ifBlank { "music" }
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(clean)}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened YouTube search for \"$clean\"."
    }

    fun openDialer(phoneNumber: String): Result<String> = runCatching {
        val clean = phoneNumber.trim()
        require(clean.any { it.isDigit() || it == '+' || it == '*' || it == '#' }) {
            "A valid phone number is required."
        }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened Phone Dialer with \"$clean\" (not auto-called)."
    }

    fun isAccessibilityEnabled(): Boolean = ScreenAwarenessHelper.isAccessibilityServiceEnabled(context)

    fun isNotificationListenerEnabled(): Boolean = ScreenAwarenessHelper.isNotificationListenerEnabled(context)

    fun isMicrophoneAvailable(): Boolean = runCatching {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    }.getOrDefault(false)

    fun getSpeechRecognitionServices(): List<String> = runCatching {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        context.packageManager.queryIntentServices(intent, 0)
            .mapNotNull { it.serviceInfo?.packageName }
            .distinct()
            .sorted()
    }.getOrDefault(emptyList())

    fun getTtsEnginePackages(): List<String> = runCatching {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        context.packageManager.queryIntentServices(intent, 0)
            .mapNotNull { it.serviceInfo?.packageName }
            .distinct()
            .sorted()
    }.getOrDefault(emptyList())

    fun isScreenInteractive(): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isInteractive ?: true
    }.getOrDefault(true)

    fun isPowerSaveMode(): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode ?: false
    }.getOrDefault(false)

    fun isIgnoringBatteryOptimizations(): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }.getOrDefault(false)

    fun isDeviceIdleMode(): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isDeviceIdleMode ?: false
    }.getOrDefault(false)

    fun isBluetoothAudioConnected(): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        am.getDevices(AudioManager.GET_DEVICES_INPUTS or AudioManager.GET_DEVICES_OUTPUTS).any { info ->
            info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        info.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }.getOrDefault(false)

    fun isWiredHeadsetConnected(): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        am.getDevices(AudioManager.GET_DEVICES_INPUTS or AudioManager.GET_DEVICES_OUTPUTS).any { info ->
            info.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                info.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    (info.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        info.type == AudioDeviceInfo.TYPE_USB_DEVICE))
        }
    }.getOrDefault(false)

    fun isBluetoothOrHeadsetConnected(): Boolean =
        isBluetoothAudioConnected() || isWiredHeadsetConnected()

    fun getVoiceCapabilities(): DeviceVoiceCapabilities {
        val hasNotif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        val speechAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)
        return DeviceVoiceCapabilities(
            androidSdkInt = Build.VERSION.SDK_INT,
            hasMicrophoneHardware = isMicrophoneAvailable(),
            hasRecordAudioPermission = hasPermission(Manifest.permission.RECORD_AUDIO),
            hasNotificationPermission = hasNotif,
            isSpeechRecognitionAvailable = speechAvailable,
            speechRecognitionServices = getSpeechRecognitionServices(),
            ttsEnginePackages = getTtsEnginePackages(),
            isBluetoothAudioConnected = isBluetoothAudioConnected(),
            isWiredHeadsetConnected = isWiredHeadsetConnected(),
            isScreenInteractive = isScreenInteractive(),
            isPowerSaveMode = isPowerSaveMode(),
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations(),
            isDeviceIdleMode = isDeviceIdleMode()
        )
    }

    fun takePersistableUriPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    companion object {
        internal fun isSafeWebUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return false
            val scheme = parsed.scheme?.lowercase() ?: return false
            val host = parsed.host?.trim().orEmpty()
            return (scheme == "http" || scheme == "https") && host.isNotEmpty()
        }
    }
}
