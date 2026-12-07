package com.abo.avatarblackout

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

    internal class CompassView(
    c: android.content.Context,
    private val dp: (Int) -> Int,
    private val currentAppLanguage: () -> String,
    private val measuredMagneticField: () -> Float?,
    private val expectedMagneticField: () -> Float?,
    purple: Int,
    secondary: Int,
    border: Int,
    panel: Int,
    panelRaisedColor: Int
) : View(c) {
        private var azimuth = 0f
        private var qiblaBearing = 0f
        private var tilt = 0f
        private var accuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
        private var hasLiveHeading = false
        private var sensorAvailable = true
        private var magneticFieldDisturbed = false
        private var alignedSince = 0L
        private var lastStatus = ""
        var statusListener: ((String, Boolean) -> Unit)? = null
        private val accent = purple
        private val secondaryColor = secondary
        private val borderColor = border
        private val panelColor = panel
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = panelRaisedColor }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(15).toFloat()
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun setQiblaBearing(deg: Float) {
            qiblaBearing = QiblaMath.normalize360(deg)
            updateGuidance()
            invalidate()
        }

        fun setHeading(
            heading: Float,
            tiltDegrees: Float,
            sensorAccuracy: Int,
            fieldDisturbed: Boolean,
            live: Boolean = true
        ) {
            azimuth = QiblaMath.normalize360(heading)
            tilt = tiltDegrees
            accuracy = sensorAccuracy
            magneticFieldDisturbed = fieldDisturbed
            hasLiveHeading = live
            updateGuidance()
            invalidate()
        }

        fun setSensorAvailable(available: Boolean) {
            sensorAvailable = available
            updateGuidance()
            invalidate()
        }

        fun setSensorState(live: Boolean, sensorAccuracy: Int, fieldDisturbed: Boolean) {
            hasLiveHeading = live
            accuracy = sensorAccuracy
            magneticFieldDisturbed = fieldDisturbed
            if (!live || fieldDisturbed || sensorAccuracy < SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) {
                alignedSince = 0L
            }
            updateGuidance()
            invalidate()
        }

        private fun updateGuidance() {
            val now = SystemClock.elapsedRealtime()
            val difference = QiblaMath.relativeQiblaAngle(qiblaBearing, azimuth)
            val absoluteDifference = kotlin.math.abs(difference)
            val reliable = sensorAvailable && hasLiveHeading &&
                accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM &&
                !magneticFieldDisturbed
            if (!reliable) alignedSince = 0L

            val message = when {
                !sensorAvailable ->
                    "Live compass unavailable — showing the calculated bearing only."
                !hasLiveHeading ->
                    "Finding compass direction…"
                magneticFieldDisturbed -> {
                    val measured = measuredMagneticField()?.toInt()
                    val expected = expectedMagneticField()?.toInt()
                    if (measured != null && expected != null) {
                        "Magnetic interference suspected ($measured µT; expected about $expected µT). Move away from your laptop or metal."
                    } else {
                        "Magnetic interference detected. Move away from your laptop, magnets or metal."
                    }
                }
                accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ->
                    "Compass is unreliable. Move away from laptops, magnets and metal, then hold still while it settles."
                accuracy < SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM ->
                    "Compass signal is weak. Move away from metal and electronics."
                absoluteDifference <= (if (alignedSince == 0L) 5f else 8f) -> {
                    if (alignedSince == 0L) alignedSince = now
                    if (now - alignedSince >= 900L) "Facing Qibla"
                    else "Hold steady — checking alignment…"
                }
                else -> {
                    alignedSince = 0L
                    when {
                        absoluteDifference >= 160f -> "Qibla is behind you — turn around."
                        difference > 0f -> "Turn right ${absoluteDifference.toInt()}°"
                        else -> "Turn left ${absoluteDifference.toInt()}°"
                    }
                }
            }

            lastStatus = message
            statusListener?.invoke(message, reliable)
        }

        fun refreshStatus() {
            lastStatus = ""
            updateGuidance()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val size = dp(280)
            setMeasuredDimension(size, size + dp(50))
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val radius = (minOf(width, height) / 2f) - dp(12)

            canvas.drawCircle(cx, cy, radius, bgPaint)
            ringPaint.color = borderColor
            canvas.drawCircle(cx, cy, radius, ringPaint)
            ringPaint.color = accent
            canvas.drawCircle(cx, cy, radius - dp(3), ringPaint)

            canvas.save()
            canvas.rotate(-azimuth, cx, cy)

            for (i in 0..359 step 6) {
                val angle = Math.toRadians(i.toDouble()).toFloat()
                val isMajor = i % 90 == 0
                val inner = if (isMajor) radius - dp(18) else radius - dp(8)
                tickPaint.color = if (isMajor) accent else secondaryColor
                tickPaint.strokeWidth = if (isMajor) dp(2).toFloat() else dp(1).toFloat()
                canvas.drawLine(
                    cx + (radius - dp(4)) * Math.sin(angle.toDouble()).toFloat(),
                    cy - (radius - dp(4)) * Math.cos(angle.toDouble()).toFloat(),
                    cx + inner * Math.sin(angle.toDouble()).toFloat(),
                    cy - inner * Math.cos(angle.toDouble()).toFloat(),
                    tickPaint
                )
            }

            val cardinals = listOf("N" to 0f, "E" to 90f, "S" to 180f, "W" to 270f)
            for ((label, deg) in cardinals) {
                val angle = Math.toRadians(deg.toDouble()).toFloat()
                val dist = radius - dp(28)
                labelPaint.color = if (label == "N") accent else Color.WHITE
                canvas.drawText(
                    label,
                    cx + dist * Math.sin(angle.toDouble()).toFloat(),
                    cy - dist * Math.cos(angle.toDouble()).toFloat() + dp(5),
                    labelPaint
                )
            }

            canvas.restore()

            val qiblaAngle = Math.toRadians(((qiblaBearing - azimuth + 360) % 360).toDouble()).toFloat()
            val needleLen = radius - dp(24)
            val tipX = cx + needleLen * Math.sin(qiblaAngle.toDouble()).toFloat()
            val tipY = cy - needleLen * Math.cos(qiblaAngle.toDouble()).toFloat()
            val baseAngle1 = qiblaAngle + Math.toRadians(150.0).toFloat()
            val baseAngle2 = qiblaAngle - Math.toRadians(150.0).toFloat()
            val baseR = dp(10).toFloat()
            val path = Path().apply {
                moveTo(tipX, tipY)
                lineTo(
                    cx + baseR * Math.sin(baseAngle1.toDouble()).toFloat(),
                    cy - baseR * Math.cos(baseAngle1.toDouble()).toFloat()
                )
                lineTo(
                    cx + baseR * Math.sin(baseAngle2.toDouble()).toFloat(),
                    cy - baseR * Math.cos(baseAngle2.toDouble()).toFloat()
                )
                close()
            }
            needlePaint.color = accent
            canvas.drawPath(path, needlePaint)
            dotPaint.color = Color.rgb(30, 144, 255)
            canvas.drawCircle(tipX, tipY, dp(7).toFloat(), dotPaint)

            needlePaint.color = panelColor
            canvas.drawCircle(cx, cy, dp(6).toFloat(), needlePaint)
            needlePaint.color = accent
            canvas.drawCircle(cx, cy, dp(4).toFloat(), needlePaint)

            // Accuracy dot
            val accColor = when {
                magneticFieldDisturbed -> Color.rgb(249, 115, 22)
                accuracy == SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> Color.rgb(34, 197, 94)
                accuracy == SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> Color.rgb(250, 204, 21)
                accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW -> Color.rgb(249, 115, 22)
                else -> Color.rgb(239, 68, 68)
            }
            dotPaint.color = accColor
            canvas.drawCircle(cx, cy - radius + dp(14), dp(4).toFloat(), dotPaint)

            // Tilt indicator
            labelPaint.textSize = dp(12).toFloat()
            labelPaint.color = secondaryColor
            canvas.drawText(if (currentAppLanguage() == "ar") "الميل: ${tilt.toInt()}°" else "Tilt: ${tilt.toInt()}°", cx, cy + dp(44), labelPaint)

            // The alignment message is rendered in the live status line above the dial.
            // It is deliberately not inferred from one noisy frame here.
        }
    }
