package com.abo.avatarblackout

import android.content.Context

/**
 * Everything the scanner needs from preferences and display metrics, read ONCE per scan.
 * Before this, every detected avatar caused several SharedPreferences lookups (mask mode, line
 * thickness, circle size) plus an enum parse, i.e. dozens of lookups per scan.
 */
internal data class ScanStyle(
    val mode: Prefs.MaskMode,
    val lineWidthPx: Int,
    val circleSizePx: Int,
    val density: Float,
    val screenW: Int,
    val screenH: Int
) {
    companion object {
        fun read(c: Context, mode: Prefs.MaskMode = Prefs.maskMode(c)): ScanStyle {
            val dm = c.resources.displayMetrics
            return ScanStyle(
                mode = mode,
                lineWidthPx = (Prefs.lineThicknessDp(c) * dm.density).toInt(),
                circleSizePx = (Prefs.circleSizeDp(c) * dm.density).toInt(),
                density = dm.density,
                screenW = dm.widthPixels,
                screenH = dm.heightPixels
            )
        }
    }
}
