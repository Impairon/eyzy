package com.abo.avatarblackout

import android.graphics.Rect

/** Capabilities needed by the profile editor, extending the floating-control host. */
internal interface ProfileEditorHost : ControlHost {
    fun isExternalPackage(packageName: String?): Boolean
    fun invalidateProfileCache()
    fun removeControl()
    fun invalidateControl()
    fun saveProfileRects(rects: List<Rect>)
}
