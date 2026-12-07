package com.abo.avatarblackout

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

    internal class CloseTargetView(c: Context, private val host: OverlayHost) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            p.color = Color.argb(225, 29, 23, 43)
            canvas.drawCircle(cx, cy, dp(30).toFloat(), p)
            p.color = Color.rgb(139, 92, 246)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2).toFloat()
            canvas.drawCircle(cx, cy, dp(30).toFloat(), p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(3).toFloat()
            p.strokeCap = Paint.Cap.ROUND
            val d = dp(9).toFloat()
            canvas.drawLine(cx-d, cy-d, cx+d, cy+d, p)
            canvas.drawLine(cx+d, cy-d, cx-d, cy+d, p)
            p.style = Paint.Style.FILL
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(10).toFloat()
            p.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            canvas.drawText(menuLabel("Close"), cx, height - dp(3).toFloat(), p)
        }
    }
