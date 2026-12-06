package com.abo.avatarblackout

/**
 * Immutable screen-space bounds used by avatar detection.
 *
 * Unlike android.graphics.Rect, a Box cannot be mutated by a later accessibility-tree scan,
 * so it is safe to retain in scan results and tests.
 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class MaskResult(val mask: Box, val clip: Box)

/** Pure geometry for avatars clipped by the top or bottom of a scrolling list. */
object AvatarGeometry {
    fun forPartiallyVisibleAvatar(visible: Box, screenHeight: Int): MaskResult? {
        val width = visible.width
        val height = visible.height
        if (width <= 0 || height < 0.25f * width || height >= 0.8f * width) return null

        val atBottom = (visible.top + visible.bottom) / 2 > screenHeight / 2
        val full = if (atBottom) {
            Box(visible.left, visible.top, visible.right, visible.top + width)
        } else {
            Box(visible.left, visible.bottom - width, visible.right, visible.bottom)
        }
        return MaskResult(full, visible)
    }
}
