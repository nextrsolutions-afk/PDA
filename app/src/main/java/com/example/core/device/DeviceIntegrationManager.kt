package com.example.core.device

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.TimeZone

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

    fun getLaunchableApps(): List<DeviceAppInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = context.packageManager.queryIntentActivities(intent, 0)
        return resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(context.packageManager).toString()
            DeviceAppInfo(label = label, packageName = pkg)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    fun launchAppByNameOrPackage(query: String): Result<String> {
        val clean = query.trim().lowercase()
        val apps = getLaunchableApps()
        val match = apps.firstOrNull {
            it.label.lowercase() == clean || it.packageName.lowercase() == clean
        } ?: apps.firstOrNull {
            it.label.lowercase().contains(clean)
        } ?: return Result.failure(IllegalArgumentException("No installed app matching '$query' found."))

        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return Result.failure(IllegalStateException("${match.label} cannot be launched directly."))
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return Result.success("Launched ${match.label}")
    }

    fun lookupContacts(query: String): Result<List<DeviceContactInfo>> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return Result.failure(SecurityException("Contacts permission is not granted."))
        }
        val results = mutableListOf<DeviceContactInfo>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%${query.trim()}%")
        context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && results.size < 10) {
                results.add(
                    DeviceContactInfo(
                        name = cursor.getString(nameIdx).orEmpty(),
                        phone = cursor.getString(numIdx).orEmpty()
                    )
                )
            }
        }
        return Result.success(results)
    }

    fun readUpcomingCalendarEvents(limit: Int = 10): Result<List<DeviceCalendarEvent>> {
        if (!hasPermission(Manifest.permission.READ_CALENDAR)) {
            return Result.failure(SecurityException("Calendar read permission is not granted."))
        }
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
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Events._ID)
            val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
            val startIdx = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
            val endIdx = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
            while (cursor.moveToNext() && events.size < limit) {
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
        return Result.success(events)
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
        var calendarId: Long? = null
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.VISIBLE} = 1",
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                calendarId = cursor.getLong(0)
            }
        }
        val targetCalId = calendarId
            ?: return Result.failure(IllegalStateException("No writable device calendar account found."))

        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.CALENDAR_ID, targetCalId)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return Result.failure(IllegalStateException("Failed to insert calendar event."))
        val eventId = uri.lastPathSegment?.toLongOrNull() ?: 0L
        return Result.success(eventId)
    }

    fun getLastKnownCoarseLocation(): Result<Pair<Double, Double>> {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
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
        } ?: return Result.failure(IllegalStateException("No recent coarse location cached."))
        return Result.success(location.latitude to location.longitude)
    }

    fun openDeviceSettings(settingType: String): Result<String> {
        val normalized = settingType.trim().lowercase()
        val useNotificationSettings = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val action = when (normalized) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "notifications" -> if (useNotificationSettings) {
                Settings.ACTION_APP_NOTIFICATION_SETTINGS
            } else {
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            }
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "date", "time" -> Settings.ACTION_DATE_SETTINGS
            // Opens Android's Battery / Battery Saver settings. This does not silently
            // change battery-optimization policy or grant PDA unrestricted background use.
            "battery", "power", "battery saver", "battery_saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            // App-specific battery controls are normally exposed on the app-info page.
            "app battery", "app_battery", "pda battery" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }

        fun buildSettingsIntent(targetAction: String): Intent = Intent(targetAction).apply {
            if (useNotificationSettings && targetAction == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (targetAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                data = Uri.fromParts("package", context.packageName, null)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            try {
                context.startActivity(buildSettingsIntent(action))
                Result.success("Opened device $settingType settings")
            } catch (firstError: android.content.ActivityNotFoundException) {
                if (action == Settings.ACTION_SETTINGS) throw firstError
                context.startActivity(buildSettingsIntent(Settings.ACTION_SETTINGS))
                Result.success("Specific $settingType settings are unavailable; opened general Android Settings instead.")
            }
        }.getOrElse { error ->
            Result.failure(
                IllegalStateException(
                    "Could not open $settingType settings: ${error.message ?: error.javaClass.simpleName}",
                    error
                )
            )
        }
    }

    fun openAppPermissionsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun shareText(title: String, body: String) {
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

    fun shareFileUri(uri: Uri, mimeType: String, title: String, extraText: String = ""): Result<String> = runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_STREAM, uri)
            if (extraText.isNotBlank()) {
                putExtra(Intent.EXTRA_TEXT, extraText)
            }
            clipData = android.content.ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        "Opened Android share sheet for \"$title\"."
    }

    fun openExternalUrl(url: String): Boolean {
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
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
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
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
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened Phone Dialer with \"$clean\" (not auto-called)."
    }

    fun isAccessibilityEnabled(): Boolean = ScreenAwarenessHelper.isAccessibilityServiceEnabled(context)

    fun isNotificationListenerEnabled(): Boolean = ScreenAwarenessHelper.isNotificationListenerEnabled(context)

    fun takePersistableUriPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }
}
