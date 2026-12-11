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

internal fun Rect.area() = width() * height()

/** Orders application windows: focused first, then active, then topmost layer. */
private fun isBetterForeground(a: AccessibilityWindowInfo, b: AccessibilityWindowInfo): Boolean {
    if (a.isFocused != b.isFocused) return a.isFocused
    if (a.isActive != b.isActive) return a.isActive
    return a.layer > b.layer
}

internal fun AvatarService.foregroundWindow(): Pair<String, AccessibilityNodeInfo>? {
    // One window-list binder call per scan. The same list also gives the keyboard position, so
    // refresh that cache here instead of letting keyboardTop() query the window list again.
    val all = windows
    var best: AccessibilityWindowInfo? = null
    for (w in all) {
        if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            (best == null || isBetterForeground(w, best))
        ) best = w
    }
    cachedKeyboardTop = keyboardTopOf(all)
    cachedKeyboardTopTime = SystemClock.uptimeMillis()
    val window = best ?: run { recycleWindows(all); return null }

    return runCatching {
        val root = if (Build.VERSION.SDK_INT >= 33) {
            window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID)
        } else {
            window.root
        } ?: return@runCatching null
        val packageName = root.packageName?.toString()
        if (packageName.isNullOrBlank()) {
            recycleNode(root)
            null
        } else {
            packageName to root
        }
    }.getOrNull().also { recycleWindows(all) }
}

internal val relevanceCache = HashMap<String, Boolean>()

internal fun AvatarService.isRelevantPackage(packageName: String): Boolean =
    relevanceCache.getOrPut(packageName) {
        packageName in AvatarService.TARGETS || Prefs.hasProfileForPackage(this, packageName)
    }

internal fun AvatarService.hasProfileCached(): Boolean {
    val pkg = activePackage
    if (cachedHasProfilePackage == pkg) return cachedHasProfile
    cachedHasProfilePackage = pkg
    cachedHasProfile = Prefs.hasProfileForPackage(this, pkg)
    return cachedHasProfile
}

internal fun AvatarService.profileRectsCached(): List<Rect> {
    val pkg = activePackage
    if (cachedProfilePackage == pkg && cachedProfileRects != null) return cachedProfileRects!!
    cachedProfilePackage = pkg
    cachedProfileRects = if (profileCreationId != null) profileCaptureRects
        else Prefs.profileHideRects(this, profileId(), orientationKey())
    return cachedProfileRects!!
}

internal fun AvatarService.manualRectsCached(): List<Rect> {
    if (cachedManualRects != null) return cachedManualRects!!
    cachedManualRects = Prefs.manualHideRects(this, manualLayoutId(), orientationKey())
    return cachedManualRects!!
}

internal fun AvatarService.scanNow(): Boolean {
    val measurePerformance = BuildConfig.DEBUG
    val scanStartedNs = if (measurePerformance) System.nanoTime() else 0L
    if (measurePerformance) {
        screenScanner.lastNodeCount = 0
        android.os.Trace.beginSection("swizy.scan")
    }
    var rootToRecycle: AccessibilityNodeInfo? = null
    try {
        // The Quick Settings master switch is authoritative. Lifecycle callbacks and delayed
        // scans must never resurrect profile boxes or the floating paw while it is off.
        if (!Prefs.isEnabled(this)) {
            overlay?.setStyle(false, false, Color.BLACK, 255)
            lastItems = emptyList()
            overlay?.setItems(emptyList())
            manualSessionActive = false
            removeControl()
            if (profileCreationId != null) cancelProfileCreation()
            return false
        }
        if (temporaryRevealActive) {
            lastItems = emptyList()
            overlay?.setItems(emptyList())
            return false
        }
        ensureOverlay()
        val maskMode = Prefs.maskMode(this)
        // Read every scan-time preference and display metric once, not once per detected avatar.
        val style = ScanStyle.read(this, maskMode)
        val overlayColor = when (Prefs.boxColor(this)) {
            Prefs.BoxColor.BLACK -> Color.BLACK
            Prefs.BoxColor.PURPLE -> Color.rgb(139, 92, 246)
            Prefs.BoxColor.WHITE -> Color.WHITE
        }
        overlay?.setStyle(
            maskMode == Prefs.MaskMode.DYNAMIC,
            Prefs.privacyIndicator(this),
            overlayColor,
            Prefs.boxOpacity(this) * 255 / 100
        )
        // Prefer the actual top window. Use a recent event package only during the brief
        // transition where Android has not exposed a root yet.
        val foreground = foregroundWindow()
        rootToRecycle = foreground?.second
        val topPackage = foreground?.first
        val hintAge = SystemClock.elapsedRealtime() - lastEventPackageAt
        val eventPackage = lastEventPackage.takeIf {
            topPackage == null && isExternalPackage(it) &&
                lastEventPackageAt > 0L && hintAge in 0L..1500L
        }
        val detectedPackage = when {
            topPackage != null -> topPackage.takeIf(::isExternalPackage).orEmpty()
            else -> eventPackage.orEmpty()
        }
        if (detectedPackage != activePackage) {
            activePackage = detectedPackage
            invalidateProfileCache()
            if (hasProfileCached()) Prefs.setManualHideVisible(this, true)
            Log.d(AvatarService.TAG, "foreground package changed to $activePackage")
        }
        val out = ArrayList<OverlayItem>()
        val hasActiveProfile = hasProfileCached()
        var currentProfileRects = profileRectsCached()
        var currentManualRects = manualRectsCached()
        // Migrate the pre-profile global rectangle once, preserving its visibility setting.
        if (currentManualRects.isEmpty()) {
            val legacyManualRects = Prefs.manualHideRects(this)
            if (legacyManualRects.isNotEmpty()) {
                saveManualRects(legacyManualRects)
                Prefs.clearLegacyManualHideRects(this)
                currentManualRects = legacyManualRects
            }
        }
        // Legacy profile data is only consulted when the current profile has no saved areas.
        if (hasActiveProfile && currentProfileRects.isEmpty() &&
            (profileCreationId == null || profileCreationPackage == activePackage)
        ) {
            val legacyProfileRects = Prefs.manualHideRects(this, profileId(), orientationKey())
            if (legacyProfileRects.isNotEmpty()) {
                saveProfileRects(legacyProfileRects)
                Prefs.clearManualHideRects(this, profileId(), orientationKey())
                if (profileCreationId != null && profileCreationPackage == activePackage) {
                    profileEditor.replaceRects(legacyProfileRects)
                }
                currentProfileRects = legacyProfileRects
            }
        }
        val manualVisible = Prefs.manualHideVisible(this)
        val isTarget = activePackage in AvatarService.TARGETS
        // Short-circuit: no profile, no manual boxes, not a target app → nothing to draw
        if (!hasActiveProfile &&
            (currentManualRects.isEmpty() || !manualVisible) &&
            !isTarget &&
            profileCreationId == null
        ) {
            if (lastItems?.isEmpty() != true) {
                lastItems = emptyList()
                overlay?.setItems(emptyList())
            }
            // Nothing here needs masking: let the safety tick idle until the window changes.
            idleBackoff = true
            return true
        }
        idleBackoff = false
        val manualItems = if (manualVisible && currentManualRects.isNotEmpty()) {
            currentManualRects.map { OverlayItem(manualDisplayRect(it), forceRect = true) }
        } else emptyList()
        val isEditingThisApp =
            profileCreationId != null && profileCreationPackage == activePackage
        val profileItems = if (manualVisible &&
            (isEditingThisApp || (profileCreationId == null && hasActiveProfile)) &&
            currentProfileRects.isNotEmpty()
        ) {
            currentProfileRects.map { OverlayItem(manualDisplayRect(it), forceRect = true) }
        } else emptyList()
        out.addAll(manualItems)
        out.addAll(profileItems)
        if (maskMode != Prefs.MaskMode.NONE) {
            val activeRoot = foreground?.takeIf {
                it.first == activePackage && it.first in AvatarService.TARGETS
            }?.second
            if (activeRoot != null) {
                out.addAll(screenScanner.scan(activeRoot, activePackage, style))
            }
        }
        // if a big container and a bigger-than-half child both matched, keep the child
        val finalItems = out.filter { a ->
            out.none { b ->
                b !== a && a.rect != b.rect && a.rect.contains(b.rect) &&
                    b.rect.area() * 2 >= a.rect.area()
            }
        }
        val uniqueItems = finalItems.distinctBy { it.rect }.toMutableList()
        manualItems.asReversed().forEach { manual ->
            if (uniqueItems.none { it.rect == manual.rect }) uniqueItems.add(0, manual)
        }
        // OverlayItem is a data class of Rects, so list equality is a cheap value comparison;
        // no per-scan string is built just to detect "nothing changed".
        if (uniqueItems != lastItems) {
            lastItems = uniqueItems
            overlay?.setItems(uniqueItems)
        }
        return true
    } catch (e: Exception) {
        Log.w(AvatarService.TAG, "scan failed", e)
        return false
    } finally {
        rootToRecycle?.let(::recycleNode)
        if (measurePerformance) {
            android.os.Trace.endSection()
            ScanStats.onScan(System.nanoTime() - scanStartedNs, screenScanner.lastNodeCount)
        }
    }
}

@Suppress("DEPRECATION")
internal fun AvatarService.recycleNode(node: AccessibilityNodeInfo) {
    if (Build.VERSION.SDK_INT < 33) node.recycle()
}
