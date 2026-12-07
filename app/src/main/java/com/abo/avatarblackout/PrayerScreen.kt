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

internal fun MainActivity.nextPrayerCountdownCard(activePage: Int): View = card("Next prayer") {
    val nextName = TextView(this).apply { textSize = 22f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setTextColor(purple) }
    val remaining = TextView(this).apply { textSize = 13f; gravity = Gravity.CENTER; setTextColor(secondary) }
    it.addView(nextName)
    it.addView(remaining)
    val rawTimes = if (Prefs.prayerDate(this) == todayKey()) parsePrayerTimesRaw(Prefs.prayerTimes(this)) else emptyMap()
    val tick = object : Runnable {
        override fun run() {
            if (currentPage != activePage || isFinishing || isDestroyed) return
            val next = PrayerTimeMath.nextPrayer(System.currentTimeMillis(), rawTimes)
            if (next == null) {
                nextName.text = translate("Prayer times unavailable")
                remaining.text = translate("Refresh your location to calculate prayer times.")
            } else {
                nextName.text = translate(next.first)
                val seconds = ((next.second - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L)
                remaining.text = String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60)
            }
            Handler(Looper.getMainLooper()).postDelayed(this, 1000L)
        }
    }
    prayerCountdownRunnable = tick
    tick.run()
}

internal fun MainActivity.showPrayers() {
    prayerCountdownRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
    prayerCountdownRunnable = null
    pageTitle.text = "Prayers"
    content.removeAllViews()
    val qiblaAction = actionButton("Open Qibla compass")
    qiblaAction.setOnClickListener { openPage(3) }
    content.addView(qiblaAction)
    val date = todayKey()
    if (Prefs.prayerDate(this@showPrayers) != date) {
        cachedTodayPrayerTimesFromMonth()?.let { Prefs.setPrayerCache(this@showPrayers, date, it.toString()) }
    }
    val times = parsePrayerTimes(Prefs.prayerTimes(this@showPrayers))
    content.addView(nextPrayerCountdownCard(2))
    val timesCard = card("Today's prayer times") {
        val dateText = TextView(this@showPrayers).apply {
            text = if (Prefs.prayerDate(this@showPrayers) == date) displayDate() else "No current schedule cached"
            textSize = 14f
            setTextColor(secondary)
            setPadding(0, dp(6), 0, dp(10))
        }
        it.addView(dateText)
        if (times.isEmpty()) {
            addText(it, "Set a location below and refresh. The last saved schedule remains available offline.")
        } else {
            times.forEach { (name, value) ->
                val row = LinearLayout(this@showPrayers).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(TextView(this@showPrayers).apply {
                    text = name
                    textSize = 16f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, dp(42), 1f))
                row.addView(TextView(this@showPrayers).apply {
                    text = value
                    textSize = 17f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(purple)
                })
                it.addView(row)
            }
        }
    }
    content.addView(timesCard)
    content.addView(monthlyPrayerCard())
    if (Prefs.prayerMonth(this@showPrayers) != currentMonthCacheKey()) {
        val cachedLat = Prefs.latitude(this@showPrayers).toDoubleOrNull()
        val cachedLon = Prefs.longitude(this@showPrayers).toDoubleOrNull()
        if (cachedLat != null && cachedLon != null) fetchMonthlyPrayerTimesFor(cachedLat, cachedLon)
    }
    content.addView(card("Location and updates") {
        addText(it, "This month's timetable is saved on this device. After its first download, daily prayer times load offline without GPS. Internet is needed again when the month, location, or calculation method changes.")
        addText(it, "Travel mode checks your location while the app is open and refreshes after a move of about 20 km. It does not track you in the background.")
        val gps = Switch(this@showPrayers).apply {
            text = "Use device location"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = Prefs.useGps(this@showPrayers)
        }
        it.addView(gps)
        val travel = Switch(this@showPrayers).apply {
            text = "Travel mode (refresh when city changes)"
            textSize = 15f
            setTextColor(Color.WHITE)
            isChecked = Prefs.travelMode(this@showPrayers)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setTravelMode(this@showPrayers, checked)
                if (checked && Prefs.useGps(this@showPrayers)) {
                    if (hasLocationPermission()) {
                        maybeRefreshForTravel(force = true)
                        startTravelLocationUpdates()
                    } else {
                        updatePrayerTimes(true, "", "")
                    }
                } else {
                    stopTravelLocationUpdates()
                }
            }
        }
        it.addView(travel)
        val latitude = EditText(this@showPrayers).apply {
            hint = "Latitude, e.g. 30.0444"
            setText(Prefs.latitude(this@showPrayers))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(Color.WHITE)
            setHintTextColor(secondary)
        }
        val longitude = EditText(this@showPrayers).apply {
            hint = "Longitude, e.g. 31.2357"
            setText(Prefs.longitude(this@showPrayers))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(Color.WHITE)
            setHintTextColor(secondary)
        }
        it.addView(latitude)
        it.addView(longitude)
        fun updateLocationInputs() {
            val manual = !gps.isChecked
            latitude.visibility = if (manual) View.VISIBLE else View.GONE
            longitude.visibility = if (manual) View.VISIBLE else View.GONE
        }
        gps.setOnCheckedChangeListener { _, checked ->
            Prefs.setUseGps(this@showPrayers, checked)
            updateLocationInputs()
            if (!checked) {
                stopTravelLocationUpdates()
            } else if (Prefs.travelMode(this@showPrayers)) {
                if (hasLocationPermission()) {
                    maybeRefreshForTravel(force = true)
                    startTravelLocationUpdates()
                } else {
                    updatePrayerTimes(true, "", "")
                }
            }
        }
        updateLocationInputs()
        val refresh = actionButton("Update prayer times")
        refresh.setOnClickListener {
            Prefs.setUseGps(this@showPrayers, gps.isChecked)
            updatePrayerTimes(gps.isChecked, latitude.text.toString(), longitude.text.toString())
        }
        it.addView(refresh)
    })
    if (Prefs.prayerDate(this@showPrayers) != date) {
        val cachedLat = Prefs.latitude(this@showPrayers).toDoubleOrNull()
        val cachedLon = Prefs.longitude(this@showPrayers).toDoubleOrNull()
        if (cachedLat != null && cachedLon != null) {
            // Prefer the saved coordinates. A daily date rollover must not force a GPS fix.
            if (Prefs.prayerMonth(this@showPrayers) != currentMonthCacheKey()) {
                fetchMonthlyPrayerTimesFor(cachedLat, cachedLon)
            } else {
                fetchPrayerTimesFor(cachedLat, cachedLon)
            }
        } else {
            // GPS is only needed for the initial location, or when the user requests it.
            updatePrayerTimes(Prefs.useGps(this@showPrayers), Prefs.latitude(this@showPrayers), Prefs.longitude(this@showPrayers))
        }
    }
    if (Prefs.travelMode(this@showPrayers) && Prefs.useGps(this@showPrayers)) {
        maybeRefreshForTravel()
        startTravelLocationUpdates()
    } else {
        stopTravelLocationUpdates()
    }
    localizeTree(content)
    refreshNavigation()
}

internal fun MainActivity.hasLocationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun MainActivity.updatePrayerTimes(useGps: Boolean, latitudeText: String, longitudeText: String) {
    if (useGps && !hasLocationPermission()) {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
            MainActivity.LOCATION_REQUEST
        )
        return
    }
    val coordinates = if (useGps) currentLocation() else {
        val lat = latitudeText.toDoubleOrNull()
        val lon = longitudeText.toDoubleOrNull()
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            Toast.makeText(this, translate("Enter valid latitude and longitude"), Toast.LENGTH_LONG).show()
            return
        }
        lat to lon
    }
    if (coordinates == null) {
        requestCurrentLocation()
        return
    }
    fetchPrayerTimesFor(coordinates.first, coordinates.second)
}

internal fun MainActivity.fetchPrayerTimesFor(
    latitude: Double,
    longitude: Double,
    force: Boolean = false,
    fetchMonthlyAfter: Boolean = true
) {
    if (prayerRequestInFlight && !force) return
    if (force) {
        prayerRequestId++
        prayerRequestInFlight = false
    }
    prayerRequestInFlight = true
    val requestId = ++prayerRequestId
    val method = Prefs.prayerMethod(this)
    Toast.makeText(this, translate("Updating prayer times…"), Toast.LENGTH_SHORT).show()
    thread(name = "prayer-update") {
        val result = prayerRepository.daily(
            SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date()),
            latitude, longitude, method, Prefs.asrSchool(this)
        )
        runOnUiThread {
            if (requestId != prayerRequestId) return@runOnUiThread
            prayerRequestInFlight = false
            pendingTravelCoordinates = null
            if (isFinishing || isDestroyed) return@runOnUiThread
            when (result) {
                is FetchResult.Ok -> {
                    Prefs.setCoordinates(this, latitude.toString(), longitude.toString())
                    Prefs.setPrayerCache(this, todayKey(), result.value.toString())
                    if (fetchMonthlyAfter) fetchMonthlyPrayerTimesFor(latitude, longitude)
                    if (currentPage == 2) showPrayers()
                    Toast.makeText(this, translate("Prayer times updated"), Toast.LENGTH_SHORT).show()
                }
                is FetchResult.HttpError -> {
                    val message = if (result.code == 429) {
                        "Prayer service is temporarily limiting requests. Try again shortly."
                    } else {
                        "Prayer service returned an error. Cached times remain available."
                    }
                    Toast.makeText(this, translate(message), Toast.LENGTH_LONG).show()
                }
                is FetchResult.NetworkError ->
                    Toast.makeText(this, translate("No internet connection. Cached times remain available."), Toast.LENGTH_LONG).show()
                FetchResult.BadPayload ->
                    Toast.makeText(this, translate("Prayer service returned invalid data. Cached times remain available."), Toast.LENGTH_LONG).show()
            }
        }
    }
}
