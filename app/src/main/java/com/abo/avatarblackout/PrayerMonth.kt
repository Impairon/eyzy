package com.abo.avatarblackout

import android.app.Activity
import android.app.KeyguardManager
import android.app.LocaleManager
import android.app.AlertDialog
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.LocaleList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Surface
import android.view.View
import android.view.Gravity
import android.view.MotionEvent
import android.view.animation.TranslateAnimation
import android.widget.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.io.InputStreamReader
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import androidx.activity.OnBackPressedCallback
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

internal fun MainActivity.currentMonthCacheKey(): String {
    val month = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
    val lat = Prefs.latitude(this).toDoubleOrNull() ?: return month + "|unknown"
    val lon = Prefs.longitude(this).toDoubleOrNull() ?: return month + "|unknown"
    return month + "|" + String.format(Locale.US, "%.2f", lat) + "|" +
        String.format(Locale.US, "%.2f", lon) + "|" + Prefs.prayerMethod(this) + "|" + Prefs.asrSchool(this)
}

internal fun MainActivity.monthlyPrayerCard(): View = card("Monthly prayer timetable") { body ->
    addText(body, "The current month's timetable is saved on this device and remains available offline.")
    val monthTitle = TextView(this).apply {
        text = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date())
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(purple)
        setPadding(0, dp(4), 0, dp(10))
    }
    body.addView(monthTitle)

    // A month contains up to 31 rows and roughly 190 TextViews. Do not parse the
    // JSON or inflate that entire table while the user is merely opening Prayer.
    val tableContainer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    val toggle = actionButton("Show monthly timetable")
    var tableBuilt = false
    var expanded = false
    toggle.setOnClickListener {
        expanded = !expanded
        if (expanded && !tableBuilt) {
            val cacheMatchesCurrentLocation = Prefs.prayerMonth(this) == currentMonthCacheKey()
            val rows = if (cacheMatchesCurrentLocation) {
                parseMonthlyPrayerTimes(Prefs.prayerMonthTimes(this))
            } else {
                emptyList()
            }
            if (rows.isEmpty()) {
                addText(tableContainer, "No monthly timetable cached yet. Connect once to download it.")
            } else {
                val table = TableLayout(this)
                fun addTableRow(values: List<String>, header: Boolean) {
                    val row = TableRow(this)
                    values.forEachIndexed { index, value ->
                        val cell = TextView(this).apply {
                            text = value
                            textSize = if (header) 11f else 12f
                            typeface = if (header) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            setTextColor(if (header) purple else Color.WHITE)
                            gravity = Gravity.CENTER
                            setPadding(dp(3), dp(8), dp(3), dp(8))
                            if (header) setBackgroundColor(panelRaised)
                        }
                        row.addView(cell, TableRow.LayoutParams(
                            if (index == 0) dp(42) else dp(62), dp(40)
                        ))
                    }
                    table.addView(row)
                    if (!header) {
                        table.addView(View(this).apply { setBackgroundColor(border) },
                            TableLayout.LayoutParams(-1, dp(1)))
                    }
                }
                addTableRow(listOf("Date", "Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"), true)
                rows.forEach { addTableRow(it, false) }
                val horizontal = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = true
                    addView(table)
                }
                tableContainer.addView(horizontal, LinearLayout.LayoutParams(-1, -2))
            }
            tableBuilt = true
        }
        tableContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        toggle.text = if (expanded) translate("Hide monthly timetable") else translate("Show monthly timetable")
    }
    body.addView(toggle)
    body.addView(tableContainer, LinearLayout.LayoutParams(-1, -2))
}

internal fun MainActivity.parseMonthlyPrayerTimes(json: String): List<List<String>> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val data = org.json.JSONArray(json)
        (0 until data.length()).mapNotNull { index ->
            val day = data.optJSONObject(index) ?: return@mapNotNull null
            val date = day.optJSONObject("date")?.optJSONObject("gregorian")
            val timings = day.optJSONObject("timings") ?: return@mapNotNull null
            listOf(date?.optString("day").orEmpty().ifBlank { (index + 1).toString() }) +
                listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha").map { formatPrayerTime(timings.optString(it).substringBefore(" ").take(5)) }
        }
    }.getOrDefault(emptyList())
}

internal fun MainActivity.cachedTodayPrayerTimesFromMonth(): JSONObject? {
    if (Prefs.prayerMonth(this) != currentMonthCacheKey()) return null
    val today = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date())
    return runCatching {
        val data = org.json.JSONArray(Prefs.prayerMonthTimes(this))
        for (index in 0 until data.length()) {
            val day = data.optJSONObject(index) ?: continue
            val gregorian = day.optJSONObject("date")?.optJSONObject("gregorian")
            if (gregorian?.optString("date") != today) continue
            val timings = day.optJSONObject("timings") ?: return@runCatching null
            val cached = JSONObject()
            prayerLabels.keys.forEach { name ->
                val raw = timings.optString(name).substringBefore(" ").take(5)
                if (raw.matches(Regex("\\d{2}:\\d{2}"))) cached.put(name, raw)
            }
            val required = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")
            return@runCatching cached.takeIf { values -> required.all { values.has(it) } }
        }
        null
    }.getOrNull()
}

internal fun MainActivity.fetchMonthlyPrayerTimesFor(latitude: Double, longitude: Double) {
    val cacheKey = currentMonthCacheKey()
    if (Prefs.prayerMonth(this) == cacheKey || monthlyPrayerRequestKey == cacheKey) return
    monthlyPrayerRequestKey = cacheKey
    val requestId = ++monthlyPrayerRequestId
    val year = SimpleDateFormat("yyyy", Locale.US).format(Date())
    val month = SimpleDateFormat("M", Locale.US).format(Date())
    val method = Prefs.prayerMethod(this)
    val school = Prefs.asrSchool(this)
    thread(name = "prayer-month-update") {
        val result = prayerRepository.monthly(year, month, latitude, longitude, method, school)
        runOnUiThread {
            if (requestId != monthlyPrayerRequestId) {
                if (monthlyPrayerRequestKey == cacheKey) monthlyPrayerRequestKey = null
                return@runOnUiThread
            }
            monthlyPrayerRequestKey = null
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (result is FetchResult.Ok) {
                Prefs.setPrayerMonthCache(this, cacheKey, result.value.toString())
                val todayTimes = cachedTodayPrayerTimesFromMonth()
                if (todayTimes != null) {
                    Prefs.setPrayerCache(this, todayKey(), todayTimes.toString())
                } else if (Prefs.prayerDate(this) != todayKey()) {
                    fetchPrayerTimesFor(latitude, longitude, fetchMonthlyAfter = false)
                }
                if (currentPage == 2) showPrayers()
            } else if (Prefs.prayerDate(this) != todayKey()) {
                fetchPrayerTimesFor(latitude, longitude, fetchMonthlyAfter = false)
            }
        }
    }
}

internal fun MainActivity.maybeRefreshForTravel(force: Boolean = false) {
    if (!Prefs.travelMode(this) || !Prefs.useGps(this) || !hasLocationPermission()) return
    if (force) { requestCurrentLocation(); return }
    val location = currentLocation() ?: return
    val oldLat = Prefs.latitude(this).toDoubleOrNull()
    val oldLon = Prefs.longitude(this).toDoubleOrNull()
    val distance = if (oldLat == null || oldLon == null) null else
        distanceForTravel(oldLat, oldLon, location.first, location.second)
    val moved = distance == null || PrayerTimeMath.shouldRefreshAfterTravel(distance)
    if (moved) refreshForTravelLocation(location.first, location.second)
}

internal fun MainActivity.refreshForTravelLocation(latitude: Double, longitude: Double) {
    val pending = pendingTravelCoordinates
    if (pending != null &&
        distanceForTravel(pending.first, pending.second, latitude, longitude) < 5_000f
    ) return
    pendingTravelCoordinates = latitude to longitude
    // The new coordinates are persisted only after the daily request succeeds.
    fetchPrayerTimesFor(latitude, longitude, force = true)
}

internal fun MainActivity.distanceForTravel(
    oldLatitude: Double?, oldLongitude: Double?, newLatitude: Double, newLongitude: Double
): Float {
    if (oldLatitude == null || oldLongitude == null) return Float.POSITIVE_INFINITY
    val distance = FloatArray(1)
    Location.distanceBetween(oldLatitude, oldLongitude, newLatitude, newLongitude, distance)
    return distance[0]
}

internal fun MainActivity.parsePrayerTimesRaw(json: String): Map<String, String> {
    if (json.isBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(json)
        prayerLabels.keys.mapNotNull { key ->
            obj.optString(key).substringBefore(" ").takeIf { it.matches(Regex("\\d{2}:\\d{2}")) }?.let { key to it }
        }.toMap()
    }.getOrDefault(emptyMap())
}

internal fun MainActivity.parsePrayerTimes(json: String): Map<String, String> {
    if (json.isBlank()) return emptyMap()
    return runCatching {
        val objectJson = JSONObject(json)
        prayerLabels.mapNotNull { (key, label) ->
            objectJson.optString(key).takeIf { it.isNotBlank() }?.let {
                label to formatPrayerTime(it.substringBefore(" "))
            }
        }.toMap()
    }.getOrDefault(emptyMap())
}

internal fun MainActivity.todayKey() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
internal fun MainActivity.displayDate() = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())

internal fun MainActivity.formatPrayerTime(value: String): String {
    if (Prefs.prayer24Hour(this)) return value
    return runCatching {
        val input = SimpleDateFormat("HH:mm", Locale.US)
        val output = SimpleDateFormat("h:mm a", Locale.getDefault())
        output.format(input.parse(value)!!)
    }.getOrDefault(value)
}


