package com.abo.avatarblackout

import android.graphics.Rect
import android.widget.Toast

/** Owns profile-creation state and manual rectangle move/resize interaction state. */
internal class ProfileEditor(private val host: ProfileEditorHost) {
    var id: String? = null
    var packageName: String? = null
    var rects: MutableList<Rect> = mutableListOf()
    var isNew = false

    var movingAreaIndex = -1
    var movingAreaStart: Pair<Float, Float>? = null
    var movingTouchOffset: Pair<Float, Float>? = null
    var movingPreview: Rect? = null
    var resizingAreaIndex = -1
    var resizingTouchOffset: Pair<Float, Float>? = null
    var resizingPreview: Rect? = null

    fun begin() {
        if (!Prefs.isEnabled(host.context) || !host.manualSessionActive) return
        val targetPackage = host.activePackage
        if (!host.isExternalPackage(targetPackage)) {
            Toast.makeText(host.context, host.menuLabel("Open the app you want to configure first"), Toast.LENGTH_SHORT).show()
            return
        }
        val hadProfile = Prefs.hasProfileForPackage(host.context, targetPackage)
        val existing = Prefs.profileForPackage(host.context, targetPackage)
        val profile = if (hadProfile) existing else Prefs.addProfile(
            host.context, "Profile ${targetPackage.substringAfterLast('.')}", targetPackage
        )
        id = profile.id
        packageName = targetPackage
        isNew = !hadProfile
        rects = if (hadProfile) {
            Prefs.profileHideRects(host.context, profile.id, host.orientationKey())
                .map { Rect(it) }.toMutableList()
        } else mutableListOf()
        host.invalidateProfileCache()
        host.removeControl()
        host.addControl()
        host.invalidateControl()
        host.doScan()
    }

    fun save() {
        val profileId = id ?: return
        val targetPackage = packageName
        if (targetPackage == null || targetPackage != host.activePackage) {
            Toast.makeText(host.context, host.menuLabel("Return to the app being configured before saving"), Toast.LENGTH_SHORT).show()
            return
        }
        host.saveProfileRects(rects)
        Prefs.renameProfile(
            host.context, profileId,
            targetPackage.substringAfterLast('.').ifBlank { "Profile" }
        )
        reset()
        host.invalidateProfileCache()
        host.invalidateControl()
        host.doScan()
    }

    fun cancel() {
        if (isNew) id?.let { Prefs.deleteProfile(host.context, it) }
        reset()
        host.invalidateProfileCache()
    }

    fun replaceRects(values: List<Rect>) {
        rects = values.map { Rect(it) }.toMutableList()
    }

    fun reset() {
        id = null
        packageName = null
        rects = mutableListOf()
        isNew = false
        movingAreaIndex = -1
        movingAreaStart = null
        movingTouchOffset = null
        movingPreview = null
        resizingAreaIndex = -1
        resizingTouchOffset = null
        resizingPreview = null
    }
}
