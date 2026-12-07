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

internal fun MainActivity.registerSensors() {
    if (sensorManager == null) {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    displayRotation = currentDisplayRotation()
    compassInitialized = false
    compassRefreshNote?.visibility = View.VISIBLE
    lastHeadingTimestampNanos = 0L
    compassAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
    measuredMagneticFieldUt = null
    magneticDisturbanceSamples = 0
    magneticClearSamples = 0
    magneticFieldDisturbed = false

    rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    magSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    if (rotationSensor != null) {
        sensorManager?.registerListener(
            sensorListener, rotationSensor, SensorManager.SENSOR_DELAY_GAME
        )
        // Monitor raw magnetic-field strength as an independent interference hint.
        // This is diagnostic only; the fused rotation-vector sensor still supplies heading.
        if (magSensor != null) {
            sensorManager?.registerListener(
                magneticMonitorListener, magSensor, SensorManager.SENSOR_DELAY_NORMAL
            )
        }
    } else if (accelSensor != null && magSensor != null) {
        sensorManager?.registerListener(
            accelMagListener, accelSensor, SensorManager.SENSOR_DELAY_GAME
        )
        sensorManager?.registerListener(
            accelMagListener, magSensor, SensorManager.SENSOR_DELAY_GAME
        )
    }
    compassView?.setSensorState(false, compassAccuracy, magneticFieldDisturbed)
}

internal fun MainActivity.currentDisplayRotation(): Int =
    if (Build.VERSION.SDK_INT >= 30) {
        display?.rotation ?: Surface.ROTATION_0
    } else {
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
    }

internal fun MainActivity.unregisterSensors() {
    sensorManager?.unregisterListener(sensorListener)
    sensorManager?.unregisterListener(accelMagListener)
    sensorManager?.unregisterListener(magneticMonitorListener)
    compassInitialized = false
    lastHeadingTimestampNanos = 0L
    compassView?.setSensorState(false, compassAccuracy, magneticFieldDisturbed)
}

internal fun MainActivity.updateMagneticField(values: FloatArray) {
    if (values.size < 3) return
    val x = values[0]
    val y = values[1]
    val z = values[2]
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return

    val measured = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat()
    if (!measured.isFinite() || measured <= 0f) return
    measuredMagneticFieldUt = measured

    val expected = expectedMagneticFieldUt
    if (expected != null) {
        // Require repeated out-of-range samples to avoid warnings flickering on noise.
        // The broad tolerance detects gross anomalies, not every directional distortion.
        val suspicious = kotlin.math.abs(measured - expected) > maxOf(12f, expected * 0.25f)
        if (suspicious) {
            magneticDisturbanceSamples++
            magneticClearSamples = 0
            if (magneticDisturbanceSamples >= 3) magneticFieldDisturbed = true
        } else {
            magneticClearSamples++
            magneticDisturbanceSamples = 0
            if (magneticClearSamples >= 5) magneticFieldDisturbed = false
        }
    }

    compassView?.setSensorState(
        compassInitialized, compassAccuracy, magneticFieldDisturbed
    )
}

internal fun MainActivity.updateHeadingFromMatrix(R: FloatArray, timestampNanos: Long) {
    // Display remapping makes the heading refer to the displayed top edge.
    val rotation = currentDisplayRotation().also { displayRotation = it }
    val (xAxis, yAxis) = when (rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
    val remapped = FloatArray(9)
    if (!SensorManager.remapCoordinateSystem(R, xAxis, yAxis, remapped)) return

    val orientation = FloatArray(3)
    SensorManager.getOrientation(remapped, orientation)

    // Android's rotation matrix supplies tilt-compensated magnetic azimuth.
    // Keep this magnetic heading paired with the magnetic Qibla target.
    val rawMagneticAzimuth = QiblaMath.normalize360(
        Math.toDegrees(orientation[0].toDouble()).toFloat()
    )
    val pitchDegrees = Math.toDegrees(orientation[1].toDouble()).toFloat()
    val now = if (timestampNanos > 0L) timestampNanos else SystemClock.elapsedRealtimeNanos()

    if (!compassInitialized) {
        compassAzimuth = rawMagneticAzimuth
        compassTilt = kotlin.math.abs(pitchDegrees)
        compassInitialized = true
    } else {
        val elapsedSeconds = ((now - lastHeadingTimestampNanos).coerceAtLeast(1L)) / 1_000_000_000f
        val alpha = (1f - Math.exp((-elapsedSeconds / 0.24f).toDouble()).toFloat())
            .coerceIn(0.04f, 0.42f)
        val delta = QiblaMath.normalizeSigned(rawMagneticAzimuth - compassAzimuth)
        val responsiveAlpha = if (kotlin.math.abs(delta) > 70f) maxOf(alpha, 0.34f) else alpha
        compassAzimuth = QiblaMath.smoothAngle(
            compassAzimuth, rawMagneticAzimuth, responsiveAlpha
        )
        compassTilt += (kotlin.math.abs(pitchDegrees) - compassTilt) * 0.18f
    }
    if (!compassTilt.isFinite()) compassTilt = kotlin.math.abs(pitchDegrees)
    lastHeadingTimestampNanos = now

    compassRefreshNote?.visibility = View.GONE
    compassView?.setHeading(
        compassAzimuth, compassTilt, compassAccuracy, magneticFieldDisturbed
    )
}

