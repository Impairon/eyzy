package com.abo.avatarblackout

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

    internal class OverlayView(c: Context, private val host: OverlayHost) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private val resizeHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(139, 92, 246)
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = host.dp(2).toFloat()
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = host.dp(16).toFloat()
        }
        private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ovalRect = RectF()
        private val selectionRect = RectF()
        private var dynamicMask = false
        private var showPrivacyIndicator = false
        private var styleColor = Color.BLACK
        private var styleAlpha = 255
        private var locationDirty = true
        private var items: List<OverlayItem> = emptyList()
        private var selection = false
        private var moveMode = false
        private var resizeMode = false
        private var selectionEnd: Pair<Float, Float>? = null
        private val loc = IntArray(2)

        fun setItems(i: List<OverlayItem>) { items = i; invalidate() }
        fun setStyle(dynamic: Boolean, showIndicator: Boolean, color: Int, alpha: Int) {
            val normalizedAlpha = alpha.coerceIn(0, 255)
            val changed = dynamicMask != dynamic ||
                showPrivacyIndicator != showIndicator ||
                styleColor != color || styleAlpha != normalizedAlpha
            if (!changed) return
            dynamicMask = dynamic
            showPrivacyIndicator = showIndicator
            styleColor = color
            styleAlpha = normalizedAlpha
            paint.color = color
            paint.alpha = normalizedAlpha
            invalidate()
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            locationDirty = true
        }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            locationDirty = true
        }
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (changed) locationDirty = true
        }
        fun setSelectionMode(enabled: Boolean) {
            selection = enabled
            selectionEnd = null
            invalidate()
        }
        fun setMoveMode(enabled: Boolean) {
            moveMode = enabled
            host.movingAreaIndex = -1
            host.movingAreaStart = null
            host.movingTouchOffset = null
            host.movingPreview = null
            invalidate()
        }
        fun setResizeMode(enabled: Boolean) {
            resizeMode = enabled
            host.resizingAreaIndex = -1
            host.resizingTouchOffset = null
            host.resizingPreview = null
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!selection && !moveMode && !resizeMode) return false
            getLocationOnScreen(loc)
            val screenX = event.x + loc[0]
            val screenY = event.y + loc[1]
            if (moveMode) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val areas = host.editableDisplayRects()
                        host.movingAreaIndex = areas.indexOfLast { it.contains(screenX.toInt(), screenY.toInt()) }
                        if (host.movingAreaIndex >= 0) {
                            host.movingAreaStart = screenX to screenY
                            val area = areas[host.movingAreaIndex]
                            host.movingTouchOffset = (
                                screenX - area.left.toFloat()
                            ) to (
                                screenY - area.top.toFloat()
                            )
                            host.movingPreview = host.manualStoredRect(areas[host.movingAreaIndex], host.movingAreaIndex)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val index = host.movingAreaIndex
                        val offset = host.movingTouchOffset
                        if (index >= 0 && offset != null) {
                            val areas = host.editableDisplayRects()
                            val area = areas.getOrNull(index) ?: return true
                            host.movingPreview = host.manualStoredRect(host.areaAtTouch(
                                area,
                                screenX, screenY, offset
                            ), index)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        val start = host.movingAreaStart
                        if (host.movingAreaIndex >= 0 && start != null) {
                            host.finishManualAreaMove(
                                host.movingAreaIndex, start, screenX to screenY
                            )
                        } else {
                            setMoveMode(false)
                            host.setOverlayTouchable(false)
                            host.addControl()
                        }
                    }
                }
                return true
            }
            if (resizeMode) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val areas = host.editableDisplayRects()
                        val handle = host.dp(48)
                        host.resizingAreaIndex = areas.indexOfLast {
                            screenX >= it.right - handle && screenX <= it.right &&
                                screenY >= it.bottom - handle && screenY <= it.bottom
                        }
                        if (host.resizingAreaIndex >= 0) {
                            val area = areas[host.resizingAreaIndex]
                            host.resizingTouchOffset = (
                                screenX - area.right.toFloat()
                            ) to (
                                screenY - area.bottom.toFloat()
                            )
                            host.resizingPreview = host.manualStoredRect(area, host.resizingAreaIndex)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val index = host.resizingAreaIndex
                        val offset = host.resizingTouchOffset
                        if (index >= 0 && offset != null) {
                            val areas = host.editableDisplayRects()
                            val area = areas.getOrNull(index) ?: return true
                            host.resizingPreview = host.manualStoredRect(host.resizedArea(
                                area,
                                screenX, screenY, offset
                            ), index)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (host.resizingAreaIndex >= 0) {
                            host.finishManualAreaResize()
                        } else {
                            setResizeMode(false)
                            host.setOverlayTouchable(false)
                            host.addControl()
                        }
                    }
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    host.selectionStart = screenX to screenY
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    selectionEnd = screenX to screenY
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val start = host.selectionStart
                    if (start != null) {
                        selectionEnd = screenX to screenY
                        host.finishManualSelection(Rect(
                            minOf(start.first, screenX).toInt(),
                            minOf(start.second, screenY).toInt(),
                            maxOf(start.first, screenX).toInt(),
                            maxOf(start.second, screenY).toInt()
                        ))
                    }
                    host.selectionStart = null
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            if (locationDirty) {
                getLocationOnScreen(loc)
                locationDirty = false
            }
            val dx = loc[0]; val dy = loc[1]
            val editableDisplay = if (host.movingAreaIndex >= 0 || host.resizingAreaIndex >= 0) {
                host.editableDisplayRects()
            } else {
                emptyList()
            }
            val movingSource = editableDisplay.getOrNull(host.movingAreaIndex)
            val resizingSource = editableDisplay.getOrNull(host.resizingAreaIndex)
            for (item in items) {
                canvas.save()
                try {
                    val rect = item.rect
                    val isPreviewed = item.forceRect &&
                        (rect == movingSource || rect == resizingSource)
                    if (!isPreviewed) {
                        item.clip?.let { clip ->
                            canvas.clipRect(
                                (clip.left - dx).toFloat(), (clip.top - dy).toFloat(),
                                (clip.right - dx).toFloat(), (clip.bottom - dy).toFloat()
                            )
                        }
                        val left = (rect.left - dx).toFloat()
                        val top = (rect.top - dy).toFloat()
                        val right = (rect.right - dx).toFloat()
                        val bottom = (rect.bottom - dy).toFloat()
                        if (!item.forceRect && dynamicMask) {
                            ovalRect.set(left, top, right, bottom)
                            canvas.drawOval(ovalRect, paint)
                        } else {
                            canvas.drawRect(left, top, right, bottom, paint)
                        }
                    }
                } finally {
                    canvas.restore()
                }
            }
            host.movingPreview?.takeIf { host.movingAreaIndex >= 0 }?.let { preview ->
                val displayed = host.manualDisplayRect(preview)
                canvas.drawRect(
                    displayed.left - dx.toFloat(), displayed.top - dy.toFloat(),
                    displayed.right - dx.toFloat(), displayed.bottom - dy.toFloat(), paint
                )
            }
            host.resizingPreview?.takeIf { host.resizingAreaIndex >= 0 }?.let { preview ->
                val displayed = host.manualDisplayRect(preview)
                canvas.drawRect(
                    displayed.left - dx.toFloat(), displayed.top - dy.toFloat(),
                    displayed.right - dx.toFloat(), displayed.bottom - dy.toFloat(), paint
                )
            }
            if (showPrivacyIndicator) {
                indicatorPaint.color = Color.argb(220, 35, 29, 46)
                canvas.drawRoundRect(
                    host.dp(12).toFloat(), host.dp(12).toFloat(),
                    host.dp(106).toFloat(), host.dp(42).toFloat(),
                    host.dp(15).toFloat(), host.dp(15).toFloat(), indicatorPaint
                )
                indicatorPaint.color = Color.rgb(139, 92, 246)
                canvas.drawCircle(host.dp(27).toFloat(), host.dp(27).toFloat(), host.dp(5).toFloat(), indicatorPaint)
                indicatorPaint.color = Color.WHITE
                indicatorPaint.textSize = host.dp(12).toFloat()
                canvas.drawText("swizy", host.dp(39).toFloat(), host.dp(31).toFloat(), indicatorPaint)
            }
            if (resizeMode) {
                val activeIndex = host.resizingAreaIndex
                val activePreview = host.resizingPreview
                editableDisplay.forEachIndexed { index, displayedArea ->
                    val handleArea = if (index == activeIndex && activePreview != null) {
                        host.manualDisplayRect(activePreview)
                    } else {
                        displayedArea
                    }
                    val handle = host.dp(18).toFloat()
                    canvas.drawRoundRect(
                        handleArea.right - handle - dx,
                        handleArea.bottom - handle - dy,
                        handleArea.right.toFloat() - dx,
                        handleArea.bottom.toFloat() - dy,
                        host.dp(4).toFloat(),
                        host.dp(4).toFloat(),
                        resizeHandlePaint
                    )
                }
            }
            if (selection) {
                val start = host.selectionStart
                val end = selectionEnd
                if (start != null && end != null) {
                    val localDx = dx.toFloat()
                    val localDy = dy.toFloat()
                    selectionRect.set(
                        minOf(start.first, end.first) - localDx,
                        minOf(start.second, end.second) - localDy,
                        maxOf(start.first, end.first) - localDx,
                        maxOf(start.second, end.second) - localDy
                    )
                    canvas.drawRect(selectionRect, guidePaint)
                }
                canvas.drawText(host.menuLabel("Drag over the area to hide"), host.dp(16).toFloat(), host.dp(48).toFloat(), textPaint)
            }
            if (moveMode) {
                canvas.drawText(host.menuLabel("Drag a black box to move it"), host.dp(16).toFloat(), host.dp(48).toFloat(), textPaint)
            }
            if (resizeMode) {
                canvas.drawText(
                    host.menuLabel("Drag the lower-right corner to resize"),
                    host.dp(16).toFloat(), host.dp(48).toFloat(), textPaint
                )
            }
        }
    }
