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

internal fun AvatarService.profileId() =
    profileCreationId ?: Prefs.profileForPackage(this, activePackage).id

internal fun AvatarService.manualLayoutId() = "manual"

internal fun AvatarService.manualRects(): List<Rect> {
    return Prefs.manualHideRects(this, manualLayoutId(), orientationKey())
}

internal fun AvatarService.profileRects(): List<Rect> =
    if (profileCreationId != null) profileCaptureRects
    else Prefs.profileHideRects(this, profileId(), orientationKey())

internal fun AvatarService.saveManualRects(rects: List<Rect>) {
    Prefs.saveManualHideRects(this, manualLayoutId(), orientationKey(), rects)
    cachedManualRects = null
}

internal fun AvatarService.saveProfileRectsInternal(rects: List<Rect>) {
    Prefs.saveProfileHideRects(this, profileId(), orientationKey(), rects)
    cachedProfileRects = null
    cachedProfilePackage = ""
}


/** Top edge of the on-screen keyboard (smallest positive top among input-method windows), or null. */
internal fun keyboardTopOf(all: List<AccessibilityWindowInfo>): Int? {
    var top: Int? = null
    val bounds = Rect()
    for (w in all) {
        if (w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
        bounds.setEmpty()
        runCatching { w.getBoundsInScreen(bounds) }
        if (bounds.top > 0 && (top == null || bounds.top < top)) top = bounds.top
    }
    return top
}

/** AccessibilityWindowInfo objects are pooled on API < 33; return them when done. */
@Suppress("DEPRECATION")
internal fun recycleWindows(all: List<AccessibilityWindowInfo>) {
    if (android.os.Build.VERSION.SDK_INT < 33) all.forEach { runCatching { it.recycle() } }
}

internal fun AvatarService.keyboardTop(): Int? {
    // Cache for 100ms. foregroundWindow() refreshes this cache during every scan, so the window
    // list is normally queried once per scan cycle rather than once per caller.
    val now = android.os.SystemClock.uptimeMillis()
    if (cachedKeyboardTop != null && now - cachedKeyboardTopTime < 100) return cachedKeyboardTop
    cachedKeyboardTopTime = now
    val all = windows
    cachedKeyboardTop = keyboardTopOf(all)
    recycleWindows(all)
    return cachedKeyboardTop
}

internal fun AvatarService.manualDisplayRectInternal(rect: Rect): Rect {
    val top = keyboardTop() ?: return Rect(rect)
    val screenHeight = resources.displayMetrics.heightPixels
    val keyboardHeight = (screenHeight - top).coerceAtLeast(0)
    if (keyboardHeight == 0) return Rect(rect)
    val safeBottom = (top - dp(56)).coerceAtLeast(0)
    if (rect.bottom <= safeBottom) return Rect(rect)

    val shift = (rect.bottom - safeBottom).coerceAtLeast(0)
    val shiftedTop = rect.top - shift
    val shiftedBottom = rect.bottom - shift
    val visibleTop = shiftedTop.coerceAtLeast(0)
    val visibleBottom = shiftedBottom.coerceAtMost(safeBottom)
    if (visibleBottom <= visibleTop) return Rect(visibleTop, visibleTop, visibleTop, visibleTop)
    return Rect(rect.left, visibleTop, rect.right, visibleBottom)
}

internal fun AvatarService.manualStoredRectInternal(displayed: Rect, index: Int): Rect {
    val top = keyboardTop() ?: return Rect(displayed)
    val safeBottom = (top - dp(56)).coerceAtLeast(0)
    val original = editableRects().getOrNull(index) ?: return Rect(displayed)
    val shift = (original.bottom - safeBottom).coerceAtLeast(0)
    return Rect(
        displayed.left,
        displayed.top + shift,
        displayed.right,
        displayed.bottom + shift
    )
}

internal fun AvatarService.editableDisplayRectsInternal() = editableRects().map { manualDisplayRect(it) }

