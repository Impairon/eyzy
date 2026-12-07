package com.abo.avatarblackout

import android.graphics.Rect

/** Narrow state and callback bridge between the overlay surface and its service owner. */
internal interface OverlayHost {
    var selectionStart: Pair<Float, Float>?
    var movingAreaIndex: Int
    var movingAreaStart: Pair<Float, Float>?
    var movingTouchOffset: Pair<Float, Float>?
    var movingPreview: Rect?
    var resizingAreaIndex: Int
    var resizingTouchOffset: Pair<Float, Float>?
    var resizingPreview: Rect?

    fun areaAtTouch(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect
    fun resizedArea(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect
    fun finishManualSelection(rect: Rect)
    fun editableDisplayRects(): List<Rect>
    fun manualStoredRect(displayed: Rect, index: Int): Rect
    fun manualDisplayRect(rect: Rect): Rect
    fun finishManualAreaMove(index: Int, start: Pair<Float, Float>, end: Pair<Float, Float>)
    fun finishManualAreaResize()
    fun setOverlayTouchable(touchable: Boolean)
    fun addControl()
    fun dp(value: Int): Int
    fun menuLabel(value: String): String
}

/** A mask and optional clipping bounds. Rectangles are copied before being retained. */
internal data class OverlayItem(
    val rect: Rect,
    val clip: Rect? = null,
    val forceRect: Boolean = false
)
