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

internal fun MainActivity.showLowery() {
    pageTitle.text = translate("Lowery")
    content.removeAllViews()
    if (Prefs.prayerDate(this) == todayKey() && Prefs.prayerTimes(this).isNotBlank()) content.addView(nextPrayerCountdownCard(0))

    // A compact mascot-led introduction keeps the page recognizable without crowding it.
    content.addView(card(translate("Lowery") + " ✨") { section ->
        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        val mascot = ImageView(this).apply {
            setImageResource(R.drawable.swizy_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Lowery mascot"
            background = rounded(panelRaised, 18)
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        intro.addView(mascot, LinearLayout.LayoutParams(dp(68), dp(68)))
        val description = TextView(this).apply {
            text = if (currentAppLanguage() == "ar") {
                "يحمي صور الحسابات مع إبقاء المحادثات والأزرار ولوحة المفاتيح قابلة للاستخدام."
            } else {
                "Protect profile pictures while keeping chats, buttons, and the keyboard usable."
            }
            textSize = 14f
            setTextColor(secondary)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        intro.addView(description, LinearLayout.LayoutParams(0, -2, 1f))
        section.addView(intro)

        val enabled = Switch(this).apply {
            text = if (currentAppLanguage() == "ar") "تفعيل لويري" else "Enable Lowery"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = Prefs.isEnabled(this@showLowery)
            setOnCheckedChangeListener { _, checked ->
                Prefs.set(this@showLowery, checked)
                AvatarService.instance?.refresh()
            }
        }
        section.addView(enabled)
        val access = actionButton("Open Accessibility settings")
        access.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        section.addView(access)
    })

    content.addView(card("Hide an area manually") {
        addText(it, "Choose any part of WhatsApp or another supported app and keep it completely black. The paw menu can hide or restore it, choose a new area, remove it, or temporarily reveal all hidden areas while you hold the reveal row.")
        val manual = actionButton("Summon the paw")
        manual.setOnClickListener {
            val service = AvatarService.instance
            if (service == null || !Prefs.isEnabled(this)) {
                Toast.makeText(this, translate("Enable the swizy accessibility service first"), Toast.LENGTH_LONG).show()
            } else {
                service.summonManualHideControl()
                Toast.makeText(this, translate("Use the ball menu, then choose Add"), Toast.LENGTH_LONG).show()
            }
        }
        it.addView(manual)
    })
}

internal fun MainActivity.showSibha() {
    pageTitle.text = "Sibha"
    content.removeAllViews()
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(28), dp(20), dp(28))
        background = GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(Color.rgb(61, 43, 103), Color.rgb(31, 24, 53))
            cornerRadius = dp(18).toFloat()
        }
    }
    val label = TextView(this).apply {
        text = "SIBHA"
        textSize = 14f
        letterSpacing = .18f
        setTextColor(Color.rgb(220, 204, 255))
    }
    fun localizeSibhaDigits(value: String): String {
        if (currentAppLanguage() != "ar") return value
        return buildString(value.length) {
            value.forEach { char ->
                append(if (char in '0'..'9') ('٠'.code + (char.code - '0'.code)).toChar() else char)
            }
        }
    }
    val count = TextView(this).apply {
        textSize = 64f
        typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
        textLocale = if (currentAppLanguage() == "ar") Locale.forLanguageTag("ar") else Locale.US
        fontFeatureSettings = "tnum"
        includeFontPadding = false
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(0, dp(16), 0, dp(16))
    }
    val cycleLabel = TextView(this).apply {
        textSize = 13f
        setTextColor(secondary)
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(8))
    }
    val cycleProgress = ProgressBar(
        this, null, android.R.attr.progressBarStyleHorizontal
    ).apply {
        max = SibhaProgress.CYCLE_SIZE
        progressTintList = android.content.res.ColorStateList.valueOf(purple)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(76, 64, 99))
    }
    // Keep the undo control scoped to this screen instead of a file-global View reference.
    val undoButton = actionButton("Undo")
    fun update() {
        val total = Prefs.sibhaCount(this@showSibha)
        val progress = SibhaProgress.progress(total)
        count.text = localizeSibhaDigits(total.toString())
        cycleProgress.progress = progress
        cycleLabel.text = localizeSibhaDigits(
            String.format(Locale.US, translate("Cycle progress: %1\\$d / 33"), progress)
        )
        val canUndo = Prefs.canUndoSibha(this@showSibha)
        undoButton.isEnabled = canUndo
        undoButton.alpha = if (canUndo) 1f else 0.45f
    }
    val bead = Button(this).apply {
        text = "Tap to count"
        textSize = 24f
        minHeight = dp(240)
        isAllCaps = false
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(24), dp(24), dp(24))
        setTextColor(Color.WHITE)
        contentDescription = translate("Large one-handed Sibha counting area")
        background = rounded(purple, 28)
        setOnClickListener {
            if (Prefs.sibhaCount(this@showSibha) == Int.MAX_VALUE) return@setOnClickListener
            val next = Prefs.incrementSibhaCount(this@showSibha)
            peepIfNeeded(next, vibrate = !SibhaProgress.isCycleComplete(next))
            if (SibhaProgress.isCycleComplete(next)) vibrateSibhaCompletion()
            performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            update()
        }
    }
    undoButton.setOnClickListener {
        Prefs.undoSibhaCount(this@showSibha)
        update()
    }
    val reset = actionButton("Reset")
    reset.setOnClickListener {
        AlertDialog.Builder(this)
            .setTitle(translate("Reset count?"))
            .setMessage(translate("This will clear the current count."))
            .setNegativeButton(translate("Cancel"), null)
            .setPositiveButton(translate("Reset")) { _, _ ->
                Prefs.setSibhaCount(this, 0)
                update()
            }
            .show()
    }
    update()
    card.addView(label)
    card.addView(count)
    card.addView(cycleLabel)
    card.addView(cycleProgress, LinearLayout.LayoutParams(-1, dp(8)).apply {
        bottomMargin = dp(18)
    })
    card.addView(bead, LinearLayout.LayoutParams(-1, dp(240)))
    content.addView(card)
    content.addView(Space(this), LinearLayout.LayoutParams(1, dp(18)))
    val actions = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    actions.addView(undoButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
        marginEnd = dp(6)
    })
    actions.addView(reset, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
        marginStart = dp(6)
    })
    content.addView(actions)
}


internal fun MainActivity.showCompassCalibrationPrompt() {
    val guide = TextView(this).apply {
        text = "∞\n\n" + translate("Move the phone slowly in a wide figure-eight for 5–10 seconds.\n\nTilt and rotate it through different angles, then hold it still for a moment.\n\nDo this away from laptops, magnets, car mounts, speakers, and metal objects. If the compass still reports Low or Unreliable, repeat in a different spot.")
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(secondary)
        setPadding(dp(20), dp(12), dp(20), dp(8))
    }
    AlertDialog.Builder(this)
        .setTitle(translate("Calibrate compass"))
        .setView(guide)
        .setPositiveButton(translate("I've done it"), null)
        .setNegativeButton(translate("Skip"), null)
        .show()
}

internal fun MainActivity.showQibla() {
    pageTitle.text = "Qibla"
    content.removeAllViews()
    if (sensorManager == null) {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    }
    val lat = Prefs.latitude(this).toDoubleOrNull()
    val lon = Prefs.longitude(this).toDoubleOrNull()
    content.addView(card("Qibla finder") {
        addText(it, "Point your phone to find the direction of the Kaaba in Mecca.")
        val refreshNote = TextView(this@showQibla).apply {
            text = translate("Refreshing compass for a moment…")
            textSize = 13f
            setTextColor(purple)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        compassRefreshNote = refreshNote
        refreshNote.visibility = if (compassInitialized) View.GONE else View.VISIBLE
        it.addView(refreshNote)
        refreshNote.postDelayed({
            if (compassRefreshNote === refreshNote) refreshNote.visibility = View.GONE
        }, 1800L)
        if (lat == null || lon == null) {
            addText(it, "Set your location in the Prayers page first, or enable GPS there, then come back.")
            val help = actionButton("Go to Prayers")
            help.setOnClickListener { openPage(2) }
            it.addView(help)
            return@card
        }
        if (!lat.isFinite() || lat !in -90.0..90.0 ||
            !lon.isFinite() || lon !in -180.0..180.0
        ) {
            addText(it, "The saved location is invalid. Update it from the Prayers page.")
            val help = actionButton("Go to Prayers")
            help.setOnClickListener { openPage(2) }
            it.addView(help)
            return@card
        }

        val geo = GeomagneticField(
            lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()
        )
        expectedMagneticFieldUt = geo.fieldStrength / 1000f
        measuredMagneticFieldUt = null
        magneticDisturbanceSamples = 0
        magneticClearSamples = 0
        magneticFieldDisturbed = false
        val trueBearing = QiblaMath.initialBearing(lat, lon)
        // Android's orientation azimuth is magnetic. Compare it with a
        // magnetic Qibla target, not a true-north target.
        val magneticBearing = QiblaMath.magneticBearingFromTrue(
            trueBearing, geo.declination.toDouble()
        ).toFloat()

        val compass = CompassView(this, ::dp, ::currentAppLanguage, { measuredMagneticFieldUt }, { expectedMagneticFieldUt }, purple, secondary, border, panel, panelRaised).apply {
            setQiblaBearing(magneticBearing)
            setHeading(
                compassAzimuth, compassTilt, compassAccuracy, magneticFieldDisturbed,
                compassInitialized
            )
        }
        compassView = compass
        val info = TextView(this).apply {
            text = "Qibla from true north: ${String.format(Locale.US, "%.1f", trueBearing)}°"
            textSize = 15f
            setTextColor(purple)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(4))
        }
        it.addView(info)
        val headingText = TextView(this).apply {
            text = "Finding compass direction…"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondary)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(10))
            minHeight = dp(40)
        }
        it.addView(headingText)
        it.addView(compass, LinearLayout.LayoutParams(-1, dp(300)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val diagnosticsText = TextView(this).apply {
            textSize = 11f
            setTextColor(secondary)
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        it.addView(diagnosticsText)
        val calibrateButton = actionButton("Calibrate compass").apply {
            visibility = View.GONE
            setOnClickListener { showCompassCalibrationPrompt() }
        }
        it.addView(calibrateButton)
        fun updateCompassDiagnostics() {
            val heading = if (compassInitialized) {
                String.format(Locale.US, "%.1f°", compassAzimuth)
            } else "--"
            val field = measuredMagneticFieldUt?.let {
                String.format(Locale.US, "%.1f", it)
            } ?: "--"
            val quality = when (compassAccuracy) {
                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "Good"
                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Medium"
                SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "Low"
                else -> "Unreliable"
            }
            diagnosticsText.text = translate(
                "Heading: $heading magnetic · Tilt: ${compassTilt.toInt()}° · Field: $field µT · $quality"
            )
        }
        updateCompassDiagnostics()
        val coords = TextView(this).apply {
            text = "Your location: ${String.format(Locale.US, "%.4f", lat)}, ${String.format(Locale.US, "%.4f", lon)}"
            textSize = 13f
            setTextColor(secondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        }
        it.addView(coords)
        addText(
            it,
            "Hold the phone at your comfortable upward angle (around 45° is fine). Keep the screen facing you and use the top edge as the forward direction. The compass compensates for tilt."
        )
        if (rotationSensor == null && (accelSensor == null || magSensor == null)) {
            refreshNote.visibility = View.GONE
            addText(it, "A live compass sensor is unavailable. The calculated Qibla bearing is shown, but the arrow cannot track your phone.")
        }
        compass.statusListener = { message, reliable ->
            headingText.text = translate(message)
            headingText.setTextColor(
                when {
                    message == "Facing Qibla" -> Color.rgb(34, 197, 94)
                    !reliable && message != "Finding compass direction…" &&
                        message != "Live compass unavailable — showing the calculated bearing only." ->
                        Color.rgb(249, 115, 22)
                    else -> secondary
                }
            )
            calibrateButton.visibility = if (
                !reliable &&
                message != "Finding compass direction…" &&
                message != "Live compass unavailable — showing the calculated bearing only." &&
                (rotationSensor != null || (accelSensor != null && magSensor != null))
            ) View.VISIBLE else View.GONE
            updateCompassDiagnostics()
        }
        compass.setSensorAvailable(
            rotationSensor != null || (accelSensor != null && magSensor != null)
        )
        compass.refreshStatus()
    })
    content.addView(card("About Qibla") {
        addText(it, "The Qibla is the direction faced during prayer, toward the Kaaba in Mecca. The compass shows this direction relative to north as detected by your phone.")
    })
}


