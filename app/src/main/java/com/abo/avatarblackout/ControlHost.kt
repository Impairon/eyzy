package com.abo.avatarblackout

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import android.net.Uri

/** Service capabilities required by the floating control, with no implicit outer reference. */
internal interface ControlHost : OverlayHost {
    val context: Context
    val icon: Bitmap?
    val activePackage: String
    val profileCreationId: String?
    val temporaryRevealActive: Boolean
    val manualSessionActive: Boolean
    val lastExportWasUnsupported: Boolean

    fun exportAccessibilityTree(): Uri?
    fun orientationKey(): String
    fun updateControlLayout(view: View, params: WindowManager.LayoutParams)
    fun isCurrentControl(view: View): Boolean
    fun beginTemporaryReveal()
    fun endTemporaryReveal()
    fun showCloseTarget()
    fun hideCloseTarget()
    fun isOverCloseTarget(rawY: Float): Boolean
    fun closeManualSession()
    fun doScan(): Boolean
    fun beginManualHideSelection()
    fun saveProfileCreation()
    fun beginProfileCreation()
    fun cancelProfileCreation()
    fun removeLastManualArea()
    fun removeAllManualAreas()
    fun toggleManualAreas()
    fun beginManualAreaMove()
    fun beginManualAreaResize()
}
