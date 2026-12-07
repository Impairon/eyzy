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

internal fun MainActivity.requestCurrentLocation() {
    if (activeLocationListener != null) return
    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), MainActivity.LOCATION_REQUEST)
        return
    }
    val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = locationProviders
        .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
    if (providers.isEmpty()) {
        Toast.makeText(this, translate("Enable location services or enter coordinates."), Toast.LENGTH_LONG).show()
        return
    }

    Toast.makeText(this, translate("Finding your location…"), Toast.LENGTH_SHORT).show()
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (activeLocationListener !== this) return
            activeLocationListener = null
            runCatching { manager.removeUpdates(this) }
            fetchPrayerTimesFor(location.latitude, location.longitude)
        }
    }
    activeLocationListener = listener
    var requested = false
    providers.forEach { provider ->
        if (runCatching {
            manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
            true
        }.getOrDefault(false)) {
            requested = true
        }
    }
    if (!requested) {
        activeLocationListener = null
        Toast.makeText(this, translate("Location unavailable. Enter coordinates instead."), Toast.LENGTH_LONG).show()
        return
    }

    Handler(Looper.getMainLooper()).postDelayed({
        if (activeLocationListener === listener) {
            activeLocationListener = null
            runCatching { manager.removeUpdates(listener) }
            Toast.makeText(this, translate("Location unavailable. Enter coordinates instead."), Toast.LENGTH_LONG).show()
        }
    }, 15_000L)
}

internal fun MainActivity.startTravelLocationUpdates() {
    if (travelLocationListener != null ||
        !Prefs.travelMode(this) ||
        !Prefs.useGps(this) ||
        !hasLocationPermission()
    ) return
    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return

    val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = locationProviders
        .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
    if (providers.isEmpty()) return

    val host = this
    val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (travelLocationListener !== this ||
                !Prefs.travelMode(host) ||
                !Prefs.useGps(host)
            ) return
            if (!location.latitude.isFinite() || !location.longitude.isFinite() ||
                location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0
            ) return
            if (location.hasAccuracy() && location.accuracy > 20_000f) return

            val oldLat = Prefs.latitude(host).toDoubleOrNull()
            val oldLon = Prefs.longitude(host).toDoubleOrNull()
            val movedEnough = if (oldLat == null || oldLon == null) true else {
                val distance = FloatArray(1)
                Location.distanceBetween(
                    oldLat, oldLon, location.latitude, location.longitude, distance
                )
                PrayerTimeMath.shouldRefreshAfterTravel(distance[0])
            }
            if (movedEnough) {
                // Keep the last successful location/cache intact until the new
                // city's daily timings have actually been fetched.
                refreshForTravelLocation(location.latitude, location.longitude)
            }
        }
    }

    travelLocationListener = listener
    var requested = false
    providers.forEach { provider ->
        if (runCatching {
            manager.requestLocationUpdates(
                provider, 5 * 60_000L, 10_000f, listener, Looper.getMainLooper()
            )
            true
        }.getOrDefault(false)) requested = true
    }
    if (!requested) travelLocationListener = null
}

internal fun MainActivity.stopTravelLocationUpdates() {
    val listener = travelLocationListener ?: return
    travelLocationListener = null
    runCatching {
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
    }
}

internal fun MainActivity.currentLocation(): Pair<Double, Double>? {
    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        return null
    }
    val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = locationProviders
    return providers.asSequence().mapNotNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }.maxByOrNull { it.time }?.let { it.latitude to it.longitude }
}

