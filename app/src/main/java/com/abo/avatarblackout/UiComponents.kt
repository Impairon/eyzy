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

internal fun MainActivity.card(title: String, body: (LinearLayout) -> Unit): View {
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(panel)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), border)
        }
        elevation = dp(1).toFloat()
    }
    box.addView(TextView(this).apply {
        text = title
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        setPadding(0, 0, 0, dp(4))
    })
    body(box)
    val wrapper = LinearLayout(this).apply {
        setPadding(0, 0, 0, dp(12))
        addView(box, LinearLayout.LayoutParams(-1, -2))
    }
    return wrapper
}

internal fun MainActivity.addText(parent: LinearLayout, text: String) {
    parent.addView(TextView(this).apply {
        this.text = translate(text)
        textSize = 14f
        setTextColor(secondary)
        setPadding(0, dp(8), 0, dp(8))
        setLineSpacing(dp(2).toFloat(), 1f)
    })
}

internal fun MainActivity.addSlider(
    parent: LinearLayout,
    label: String,
    min: Int,
    max: Int,
    initial: Int,
    onChanged: (Int) -> Unit
) {
    val value = TextView(this).apply {
        textSize = 14f
        setTextColor(secondary)
    }
    fun renderValue(number: Int) {
        value.text = "${translate(label)}: ${number}${if (label.contains("opacity", true)) "%" else " dp"}"
    }
    val slider = SeekBar(this).apply {
        this.max = max - min
        progress = initial.coerceIn(min, max) - min
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val selected = min + progress
                renderValue(selected)
                if (fromUser) onChanged(selected)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }
    renderValue(initial.coerceIn(min, max))
    parent.addView(value)
    parent.addView(slider, LinearLayout.LayoutParams(-1, dp(42)))
}

internal fun MainActivity.actionButton(text: String) = Button(this).apply {
    this.text = translate(text)
    isAllCaps = false
    minHeight = dp(48)
    setPadding(dp(14), 0, dp(14), 0)
    setTextColor(Color.WHITE)
    typeface = Typeface.DEFAULT_BOLD
    background = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setStroke(dp(1), Color.rgb(183, 156, 255))
        colors = intArrayOf(purple, Color.rgb(105, 65, 205))
    }
    layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
        setMargins(0, dp(5), 0, dp(5))
    }
}

internal fun MainActivity.styledSpinner() = Spinner(this).apply {
    background = outlined(panelRaised, border, 12)
    setPopupBackgroundDrawable(outlined(panel, border, 12))
    setPadding(dp(12), 0, dp(12), 0)
}

internal fun MainActivity.optionAdapter(values: Array<String>) =
    object : ArrayAdapter<String>(this, 0, values) {
        private fun row(position: Int) = TextView(this@optionAdapter).apply {
            text = translate(values[position])
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = dp(48)
            background = rounded(panelRaised, 10)
        }

        override fun getView(
            position: Int,
            convertView: View?,
            parent: android.view.ViewGroup
        ): View = row(position)

        override fun getDropDownView(
            position: Int,
            convertView: View?,
            parent: android.view.ViewGroup
        ): View = row(position)
    }

internal fun MainActivity.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun MainActivity.rounded(color: Int, radiusDp: Int) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

internal fun MainActivity.outlined(color: Int, strokeColor: Int, radiusDp: Int) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), strokeColor)
    }

