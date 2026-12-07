package com.abo.avatarblackout

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import android.view.WindowManager
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.content.res.Configuration
import kotlin.math.max
import java.io.File
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun AvatarService.beginManualHideSelectionImpl() {
    if (!Prefs.isEnabled(this) || !manualSessionActive) return
    selectionStart = null
    removeControl()
    overlay?.setSelectionMode(true)
    setOverlayTouchable(true)
}

internal fun AvatarService.finishManualSelectionImpl(rect: Rect) {
    if (rect.width() < dp(12) || rect.height() < dp(12)) {
        overlay?.setSelectionMode(false)
        setOverlayTouchable(false)
        addControl()
        return
    }
    if (profileCreationId != null) {
        profileCaptureRects.add(Rect(rect))
    } else {
        saveManualRects(manualRects() + rect)
    }
    Prefs.setManualHideVisible(this, true)
    overlay?.setSelectionMode(false)
    setOverlayTouchable(false)
    addControl()
    doScan()
}

internal fun AvatarService.removeLastManualAreaImpl() {
    val areas = editableRects()
    if (areas.isEmpty()) return
    saveEditableRects(areas.dropLast(1))
    doScan()
}

internal fun AvatarService.removeAllManualAreasImpl() {
    val areas = editableRects()
    if (areas.isEmpty()) return
    if (profileCreationId != null ||
        (profileRects().isNotEmpty() && manualRects().isEmpty())
    ) {
        if (profileCreationId != null) profileCaptureRects.clear()
        else saveProfileRects(emptyList())
        doScan()
        return
    }
    Prefs.clearManualHide(this)
    saveManualRects(emptyList())
    Prefs.setManualHideVisible(this, true)
    doScan()
}

internal fun AvatarService.editableRects(): List<Rect> {
    if (profileCreationId != null) return profileCaptureRects
    val profile = profileRects()
    return if (profile.isNotEmpty() && manualRects().isEmpty()) profile else manualRects()
}

internal fun AvatarService.saveEditableRects(rects: List<Rect>) {
    if (profileCreationId != null) {
        profileEditor.replaceRects(rects)
        cachedProfileRects = null
        cachedProfilePackage = ""
    } else if (profileRects().isNotEmpty() && manualRects().isEmpty()) {
        saveProfileRects(rects)
    } else {
        saveManualRects(rects)
    }
}

internal fun AvatarService.toggleManualAreasImpl() {
    Prefs.setManualHideVisible(this, !Prefs.manualHideVisible(this))
    doScan()
}

internal fun AvatarService.beginManualAreaMoveImpl() {
    if (!Prefs.isEnabled(this) || !manualSessionActive) return
    movingAreaIndex = -1
    movingAreaStart = null
    movingTouchOffset = null
    movingPreview = null
    removeControl()
    overlay?.setMoveMode(true)
    setOverlayTouchable(true)
}

internal fun AvatarService.beginManualAreaResizeImpl() {
    if (!Prefs.isEnabled(this) || !manualSessionActive) return
    resizingAreaIndex = -1
    resizingTouchOffset = null
    resizingPreview = null
    removeControl()
    overlay?.setResizeMode(true)
    setOverlayTouchable(true)
}

internal fun AvatarService.finishManualAreaMoveImpl(index: Int, start: Pair<Float, Float>, end: Pair<Float, Float>) {
    val areas = editableRects()
    if (index in areas.indices) {
        val updated = areas.toMutableList()
        updated[index] = movingPreview ?: movedArea(areas[index], start, end)
        saveEditableRects(updated)
    }
    movingAreaIndex = -1
    movingAreaStart = null
    movingTouchOffset = null
    movingPreview = null
    overlay?.setMoveMode(false)
    setOverlayTouchable(false)
    addControl()
    doScan()
}

internal fun AvatarService.movedArea(old: Rect, start: Pair<Float, Float>, end: Pair<Float, Float>): Rect {
    val screenW = resources.displayMetrics.widthPixels
    val screenH = resources.displayMetrics.heightPixels
    val left = (old.left + end.first - start.first).toInt()
        .coerceIn(0, (screenW - old.width()).coerceAtLeast(0))
    val top = (old.top + end.second - start.second).toInt()
        .coerceIn(0, (screenH - old.height()).coerceAtLeast(0))
    return Rect(left, top, left + old.width(), top + old.height())
}

internal fun AvatarService.areaAtTouchImpl(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
    val screenW = resources.displayMetrics.widthPixels
    val screenH = resources.displayMetrics.heightPixels
    val left = (x - offset.first).toInt()
        .coerceIn(0, (screenW - old.width()).coerceAtLeast(0))
    val top = (y - offset.second).toInt()
        .coerceIn(0, (screenH - old.height()).coerceAtLeast(0))
    return Rect(left, top, left + old.width(), top + old.height())
}

internal fun AvatarService.resizedAreaImpl(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
    val screenW = resources.displayMetrics.widthPixels
    val screenH = resources.displayMetrics.heightPixels
    val right = (x - offset.first).toInt().coerceIn(old.left + dp(12), screenW)
    val bottom = (y - offset.second).toInt().coerceIn(old.top + dp(12), screenH)
    return Rect(old.left, old.top, right, bottom)
}

internal fun AvatarService.finishManualAreaResizeImpl() {
    val areas = editableRects()
    if (resizingAreaIndex in areas.indices && resizingPreview != null) {
        val updated = areas.toMutableList()
        updated[resizingAreaIndex] = resizingPreview!!
        saveEditableRects(updated)
    }
    resizingAreaIndex = -1
    resizingTouchOffset = null
    resizingPreview = null
    overlay?.setResizeMode(false)
    setOverlayTouchable(false)
    addControl()
    doScan()
}

