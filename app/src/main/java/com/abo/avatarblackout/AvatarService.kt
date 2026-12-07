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

class AvatarService : AccessibilityService(), ControlHost {

    companion object {
        private const val TAG = "Swizy"
        @Volatile var instance: AvatarService? = null
        private val TELEGRAM = setOf(
            "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus"
        )
        private val TARGETS = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "com.linkedin.android", "org.thunderdog.challegram", "com.instagram.android"
        ) + TELEGRAM
        private const val LINKEDIN = "com.linkedin.android"
        // view-id fragments that mark a profile picture

    }

    /** Everything found in one app window. Telegram guesses are kept apart so they can be dropped or replaced. */
    private class Scan {
        var nodeCount = 0
        val items = ArrayList<OverlayItem>()
        val avatarRects = ArrayList<Rect>()
        val tgRows = ArrayList<OverlayItem>()   // chat-list avatar guesses
        val msgRows = ArrayList<Rect>()  // message rows inside a chat
        var listRect: Rect? = null
        var scrollRect: Rect? = null
        var hasInput = false
    }

    private lateinit var wm: WindowManager
    override val context: Context get() = this
    override val icon get() = controlIcon
    private var overlay: OverlayView? = null
    private var control: ControlView? = null
    private var closeTarget: CloseTargetView? = null
    override var manualSessionActive = false
        private set
    override var temporaryRevealActive = false
        private set
    private val temporaryRevealTimeout = Runnable { endTemporaryReveal() }
    override var selectionStart: Pair<Float, Float>? = null
    override var movingAreaIndex = -1
    override var movingAreaStart: Pair<Float, Float>? = null
    override var movingTouchOffset: Pair<Float, Float>? = null
    override var movingPreview: Rect? = null
    override var resizingAreaIndex = -1
    override var resizingTouchOffset: Pair<Float, Float>? = null
    override var resizingPreview: Rect? = null
    override var profileCreationId: String? = null
        private set
    private var profileCreationPackage: String? = null
    private var profileCaptureRects = mutableListOf<Rect>()
    private var profileCreationNew = false
    override var activePackage = ""
        private set
    private var lastEventPackage = ""
    private var lastEventPackageAt = 0L
    private var cachedProfileRects: List<Rect>? = null
    private var cachedProfilePackage = ""
    private var cachedManualRects: List<Rect>? = null
    private var cachedHasProfile = false
    private var cachedHasProfilePackage = ""
    private val headsetAnnouncer by lazy(LazyThreadSafetyMode.NONE) {
        HeadsetTimeAnnouncer(applicationContext, handler)
    }
    private val handler = Handler(Looper.getMainLooper())
    private var lastRenderKey: String? = null
    private var lastScanAt = 0L
    // Decode the 500px source at one-quarter size; the paw is drawn at roughly 32dp.
    private val controlIcon by lazy {
        val options = BitmapFactory.Options().apply { inSampleSize = 4 }
        BitmapFactory.decodeResource(resources, R.drawable.swizy_logo_small, options)
    }
    private val scan = Runnable { doScan() }
    // Reuse one bounds object per recursion depth instead of allocating one for every node.
    private val scanBounds = Array(46) { Rect() }
    // safety net: rescan every second so a missed event or a dropped overlay recovers by itself
    private val tick = object : Runnable {
        override fun run() {
            if (Prefs.isEnabled(this@AvatarService)) {
                val interval = if (Prefs.performanceMode(this@AvatarService)) 2000L else 1000L
                // Accessibility events are the fast path. Do not repeat a full tree traversal
                // when an event-driven scan has already run during this recovery interval.
                if (SystemClock.elapsedRealtime() - lastScanAt >= interval) doScan()
                handler.postDelayed(this, interval)
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        addOverlay()
        refresh()
        if (Prefs.headsetTime(this)) headsetAnnouncer.initialize()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        handler.removeCallbacks(tick)
        handler.removeCallbacks(scan)
        handler.removeCallbacks(temporaryRevealTimeout)
        temporaryRevealActive = false
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        control?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        control = null
        hideCloseTarget()
        headsetAnnouncer.shutdown()
        manualSessionActive = false
        profileCreationId = null
        profileCreationPackage = null
        profileCaptureRects = mutableListOf()
        profileCreationNew = false
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    /**
     * Writes a debug-only, privacy-safe accessibility tree snapshot.
     * User-authored text, descriptions, hints, and labels are never read or stored.
     */
    override var lastExportWasUnsupported = false
        private set

    override fun exportAccessibilityTree(): File? {
        lastExportWasUnsupported = false
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return null
        val root = rootInActiveWindow ?: return null
        return try {
            val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg !in TARGETS) {
                lastExportWasUnsupported = true
                Log.w(TAG, "Refusing to export an unsupported package")
                return null
            }
            val snapshot = StructureSanitizer.sanitize(TreeCapture.capture(root))
            val metrics = resources.displayMetrics
            val directory = File(filesDir, "diagnostics")
            if (!directory.exists() && !directory.mkdirs()) return null
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val output = File(directory, "tree-$stamp.json")
            val document = JSONObject().apply {
                put("schemaVersion", 2)
                put("source", "swizy-debug-export")
                put("privacy", "Structure only. No text, descriptions, hints, labels, or user-authored content.")
                put("device", JSONObject().apply {
                    put("density", metrics.density.toDouble())
                    put("widthPx", metrics.widthPixels)
                    put("heightPx", metrics.heightPixels)
                    put("sdk", Build.VERSION.SDK_INT)
                })
                put("root", snapshot.toJson())
            }
            output.writeText(document.toString(), Charsets.US_ASCII)
            output
        } catch (error: Exception) {
            Log.e(TAG, "Could not export accessibility structure", error)
            null
        } finally {
            runCatching { root.recycle() }
        }
    }

    /**
     * Key filtering is requested only while the headset feature is on, so with it off the service
     * never sees (or delays) a single key press.
     */
    private fun applyHeadsetFilter() {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val want = Prefs.headsetTime(this)
        val has = info.flags and flag != 0
        if (want == has) return
        info.flags = if (want) info.flags or flag else info.flags and flag.inv()
        serviceInfo = info
    }

    override fun onKeyEvent(event: KeyEvent): Boolean =
        headsetAnnouncer.onKeyEvent(event)


    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        control?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        control = null
        overlay?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        overlay = null
        lastRenderKey = null
        lastEventPackage = ""
        lastEventPackageAt = 0L
        lastKeyboardTop = 0
        cachedKeyboardTop = null
        invalidateProfileCache()
        ensureOverlay()
        if (Prefs.isEnabled(this) && manualSessionActive) {
            addControl()
        } else {
            removeControl()
        }
        doScan()
    }

    private var lastKeyboardTop = 0

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (!Prefs.isEnabled(this)) return
        val eventPkg = e?.packageName?.toString().orEmpty()
        val eventType = e?.eventType
        val isContentOrScroll = eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        // Reject unrelated noisy events before querying all windows or parsing saved profiles.
        // Window-state/window-list events stay global so leaving a supported app clears the mask.
        if (isContentOrScroll && eventPkg.isNotBlank() && !isRelevantPackage(eventPkg)) return

        if (eventPkg.isNotBlank()) {
            // Our own/System UI events invalidate an older app hint instead of leaving it stale.
            lastEventPackage = eventPkg
            lastEventPackageAt = if (isExternalPackage(eventPkg)) {
                SystemClock.elapsedRealtime()
            } else {
                0L
            }
        }
        val kbTop = keyboardTop() ?: 0
        if (kbTop != lastKeyboardTop) {
            lastKeyboardTop = kbTop
            scheduleScan(0L)
            return
        }

        val delay = when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> 0L
            AccessibilityEvent.TYPE_VIEW_SCROLLED ->
                if (Prefs.performanceMode(this)) 130L else 65L
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                if (Prefs.performanceMode(this)) 240L else 110L
            else -> return
        }
        scheduleScan(delay)
    }

    private fun scheduleScan(delay: Long) {
        handler.removeCallbacks(scan)
        if (delay <= 0L) handler.post(scan) else handler.postDelayed(scan, delay)
    }

    fun refresh() {
        applyHeadsetFilter()
        handler.removeCallbacks(scan)
        handler.removeCallbacks(tick)
        lastRenderKey = null
        invalidateProfileCache()
        control?.refreshOpacity()
        if (Prefs.isEnabled(this)) {
            doScan()
            handler.postDelayed(
                tick,
                if (Prefs.performanceMode(this)) 2000 else 1000
            )
        } else {
            endTemporaryReveal()
            manualSessionActive = false
            cancelProfileCreation()
            overlay?.setItems(emptyList())
            removeControl()
        }
        if (Prefs.headsetTime(this)) headsetAnnouncer.initialize()
    }

    /** Repaint settings changes without restarting detection or traversing accessibility nodes. */
    fun refreshAppearance(rescan: Boolean = false) {
        control?.refreshOpacity()
        overlay?.invalidate()
        if (rescan && Prefs.isEnabled(this)) scheduleScan(100L)
    }

    /** Says the time out loud. Also used by the "Say the time now" button in Settings. */
    fun announceCurrentTime() = headsetAnnouncer.announceCurrentTime()

    /** Temporarily removes all masks while the reveal control is held. */
    override fun beginTemporaryReveal() {
        if (!Prefs.isEnabled(this)) return
        temporaryRevealActive = true
        handler.removeCallbacks(temporaryRevealTimeout)
        handler.postDelayed(temporaryRevealTimeout, 12_000L)
        lastRenderKey = "temporary-reveal"
        overlay?.setItems(emptyList())
    }

    /** Restores protection on release, interruption, or the safety timeout. */
    override fun endTemporaryReveal() {
        if (!temporaryRevealActive) return
        temporaryRevealActive = false
        handler.removeCallbacks(temporaryRevealTimeout)
        lastRenderKey = null
        if (Prefs.isEnabled(this)) doScan() else overlay?.setItems(emptyList())
    }

    fun summonManualHideControl() {
        if (!Prefs.isEnabled(this)) return
        doScan()
        manualSessionActive = true
        addControl()
        doScan()
    }

    /** Ends a paw session started from Quick Settings or an earlier app session. */
    fun dismissManualHideControl() {
        manualSessionActive = false
        selectionStart = null
        overlay?.setSelectionMode(false)
        setOverlayTouchable(false)
        removeControl()
        doScan()
    }

    override fun beginManualHideSelection() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        selectionStart = null
        removeControl()
        overlay?.setSelectionMode(true)
        setOverlayTouchable(true)
    }

    override fun finishManualSelection(rect: Rect) {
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

    override fun removeLastManualArea() {
        val areas = editableRects()
        if (areas.isEmpty()) return
        saveEditableRects(areas.dropLast(1))
        doScan()
    }

    override fun removeAllManualAreas() {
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

    private fun editableRects(): List<Rect> {
        if (profileCreationId != null) return profileCaptureRects
        val profile = profileRects()
        return if (profile.isNotEmpty() && manualRects().isEmpty()) profile else manualRects()
    }

    private fun saveEditableRects(rects: List<Rect>) {
        if (profileCreationId != null) {
            profileCaptureRects = rects.map { Rect(it) }.toMutableList()
            cachedProfileRects = null
            cachedProfilePackage = ""
        } else if (profileRects().isNotEmpty() && manualRects().isEmpty()) {
            saveProfileRects(rects)
        } else {
            saveManualRects(rects)
        }
    }

    override fun toggleManualAreas() {
        Prefs.setManualHideVisible(this, !Prefs.manualHideVisible(this))
        doScan()
    }

    override fun beginManualAreaMove() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        movingAreaIndex = -1
        movingAreaStart = null
        movingTouchOffset = null
        movingPreview = null
        removeControl()
        overlay?.setMoveMode(true)
        setOverlayTouchable(true)
    }

    override fun beginManualAreaResize() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        resizingAreaIndex = -1
        resizingTouchOffset = null
        resizingPreview = null
        removeControl()
        overlay?.setResizeMode(true)
        setOverlayTouchable(true)
    }

    override fun finishManualAreaMove(index: Int, start: Pair<Float, Float>, end: Pair<Float, Float>) {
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

    private fun movedArea(old: Rect, start: Pair<Float, Float>, end: Pair<Float, Float>): Rect {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val left = (old.left + end.first - start.first).toInt()
            .coerceIn(0, (screenW - old.width()).coerceAtLeast(0))
        val top = (old.top + end.second - start.second).toInt()
            .coerceIn(0, (screenH - old.height()).coerceAtLeast(0))
        return Rect(left, top, left + old.width(), top + old.height())
    }

    override fun areaAtTouch(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val left = (x - offset.first).toInt()
            .coerceIn(0, (screenW - old.width()).coerceAtLeast(0))
        val top = (y - offset.second).toInt()
            .coerceIn(0, (screenH - old.height()).coerceAtLeast(0))
        return Rect(left, top, left + old.width(), top + old.height())
    }

    override fun resizedArea(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val right = (x - offset.first).toInt().coerceIn(old.left + dp(12), screenW)
        val bottom = (y - offset.second).toInt().coerceIn(old.top + dp(12), screenH)
        return Rect(old.left, old.top, right, bottom)
    }

    override fun finishManualAreaResize() {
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

    override fun setOverlayTouchable(touchable: Boolean) {
        overlay?.let {
            val lp = it.layoutParams as WindowManager.LayoutParams
            val interactionFlags = if (touchable) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            lp.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or interactionFlags
            wm.updateViewLayout(it, lp)
        }
    }

    override fun updateControlLayout(view: View, params: WindowManager.LayoutParams) {
        wm.updateViewLayout(view, params)
    }

    override fun isCurrentControl(view: View): Boolean = control === view

    override fun addControl() {
        if (control != null || !manualSessionActive) return
        val v = ControlView(this, this)
        val lp = WindowManager.LayoutParams(
            dp(58), dp(58), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = getSharedPreferences("avb", Context.MODE_PRIVATE)
            val screenW = resources.displayMetrics.widthPixels
            val screenH = resources.displayMetrics.heightPixels
            val oriKey = orientationKey()
            x = prefs.getInt("control_x_$oriKey", prefs.getInt("control_x", screenW - dp(70)))
                .coerceIn(0, (screenW - dp(58)).coerceAtLeast(0))
            y = prefs.getInt("control_y_$oriKey", prefs.getInt("control_y", screenH / 2))
                .coerceIn(0, (screenH - dp(58)).coerceAtLeast(0))
        }

        try {
            wm.addView(v, lp)
            control = v
        } catch (ex: Exception) {
            Log.w(TAG, "addControl failed", ex)
        }
    }

    override fun orientationKey() =
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            "landscape"
        } else {
            "portrait"
        }

    private fun profileId() =
        profileCreationId ?: Prefs.profileForPackage(this, activePackage).id

    private fun manualLayoutId() = "manual"

    private fun manualRects(): List<Rect> {
        return Prefs.manualHideRects(this, manualLayoutId(), orientationKey())
    }

    private fun profileRects(): List<Rect> =
        if (profileCreationId != null) profileCaptureRects
        else Prefs.profileHideRects(this, profileId(), orientationKey())

    private fun saveManualRects(rects: List<Rect>) {
        Prefs.saveManualHideRects(this, manualLayoutId(), orientationKey(), rects)
        cachedManualRects = null
    }

    private fun saveProfileRects(rects: List<Rect>) {
        Prefs.saveProfileHideRects(this, profileId(), orientationKey(), rects)
        cachedProfileRects = null
        cachedProfilePackage = ""
    }

    private var cachedKeyboardTop: Int? = null
    private var cachedKeyboardTopTime = 0L

    private fun keyboardTop(): Int? {
        // Cache for 100ms so multiple manualDisplayRect calls in one scan don't re-query windows
        val now = System.currentTimeMillis()
        if (cachedKeyboardTop != null && now - cachedKeyboardTopTime < 100) return cachedKeyboardTop
        cachedKeyboardTopTime = now
        cachedKeyboardTop = windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .mapNotNull { window ->
                Rect().also { bounds ->
                    runCatching { window.getBoundsInScreen(bounds) }.getOrNull()
                }
            }
            .map { it.top }
            .filter { it > 0 }
            .minOrNull()
        return cachedKeyboardTop
    }

    override fun manualDisplayRect(rect: Rect): Rect {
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

    override fun manualStoredRect(displayed: Rect, index: Int): Rect {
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

    override fun editableDisplayRects() = editableRects().map { manualDisplayRect(it) }

    override fun beginProfileCreation() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        val packageName = activePackage
        if (!isExternalPackage(packageName)) {
            Toast.makeText(
                this,
                menuLabel("Open the app you want to configure first"),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val hadProfile = Prefs.hasProfileForPackage(this, packageName)
        val existing = Prefs.profileForPackage(this, packageName)
        val profile = if (hadProfile) existing else Prefs.addProfile(
            this,
            "Profile ${packageName.substringAfterLast('.')}",
            packageName
        )
        profileCreationId = profile.id
        profileCreationPackage = packageName
        profileCreationNew = !hadProfile
        profileCaptureRects = if (hadProfile) {
            Prefs.profileHideRects(this, profile.id, orientationKey())
                .map { Rect(it) }.toMutableList()
        } else mutableListOf()
        invalidateProfileCache()
        removeControl()
        addControl()
        control?.invalidate()
        doScan()
    }

    override fun saveProfileCreation() {
        val id = profileCreationId ?: return
        val packageName = profileCreationPackage
        if (packageName == null || packageName != activePackage) {
            Toast.makeText(
                this,
                menuLabel("Return to the app being configured before saving"),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        saveProfileRects(profileCaptureRects)
        Prefs.renameProfile(this, id, packageName.substringAfterLast('.').ifBlank { "Profile" })
        profileCreationId = null
        profileCreationPackage = null
        profileCaptureRects = mutableListOf()
        profileCreationNew = false
        invalidateProfileCache()
        control?.invalidate()
        doScan()
    }

    override fun cancelProfileCreation() {
        if (profileCreationNew) {
            profileCreationId?.let { Prefs.deleteProfile(this, it) }
        }
        profileCreationId = null
        profileCreationPackage = null
        profileCaptureRects = mutableListOf()
        profileCreationNew = false
        invalidateProfileCache()
    }

    private fun removeControl() {
        control?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        control = null
        hideCloseTarget()
    }

    override fun showCloseTarget() {
        if (closeTarget != null) return
        val target = CloseTargetView(this)
        val lp = WindowManager.LayoutParams(
            dp(76), dp(76), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(24) }
        runCatching { wm.addView(target, lp); closeTarget = target }
    }

    override fun hideCloseTarget() {
        closeTarget?.let { runCatching { wm.removeView(it) } }
        closeTarget = null
    }

    override fun isOverCloseTarget(rawY: Float): Boolean =
        rawY >= resources.displayMetrics.heightPixels - dp(112)

    override fun closeManualSession() {
        cancelProfileCreation()
        manualSessionActive = false
        removeControl()
        doScan()
    }

    private inner class CloseTargetView(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            p.color = Color.argb(225, 29, 23, 43)
            canvas.drawCircle(cx, cy, dp(30).toFloat(), p)
            p.color = Color.rgb(139, 92, 246)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2).toFloat()
            canvas.drawCircle(cx, cy, dp(30).toFloat(), p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(3).toFloat()
            p.strokeCap = Paint.Cap.ROUND
            val d = dp(9).toFloat()
            canvas.drawLine(cx-d, cy-d, cx+d, cy+d, p)
            canvas.drawLine(cx+d, cy-d, cx-d, cy+d, p)
            p.style = Paint.Style.FILL
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(10).toFloat()
            p.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            canvas.drawText(menuLabel("Close"), cx, height - dp(3).toFloat(), p)
        }
    }

    override fun menuLabel(value: String): String {
        if (getSharedPreferences("avb", Context.MODE_PRIVATE).getString("app_language", "ar") != "ar") return value
        return when (value) {
            "Scan completed" -> "اكتمل الفحص"
            "Structure saved" -> "تم حفظ البنية"
            "Unsupported app" -> "تطبيق غير مدعوم"
            "Could not capture structure" -> "تعذر حفظ البنية"
            "Add hidden area" -> "إضافة منطقة إخفاء"
            "Temporary reveal" -> "إظهار مؤقت"
            "Add profile" -> "إضافة ملف"
            "Open the app you want to configure first" -> "افتح التطبيق الذي تريد ضبطه أولًا"
            "Return to the app being configured before saving" -> "عُد إلى التطبيق الذي تعدّل ملفه قبل الحفظ"
            "Edit profile" -> "تعديل الملف"
            "Save profile" -> "حفظ الملف"
            "Cancel profile" -> "إلغاء التعديل"
            "Remove last added area" -> "إزالة آخر منطقة"
            "Remove all black boxes" -> "إزالة الكل"
            "Hide all black boxes" -> "إخفاء الكل"
            "Show all black boxes" -> "إظهار الكل"
            "Move black boxes" -> "تحريك المناطق"
            "Resize black boxes" -> "تغيير الحجم"
            "Drag over the area to hide" -> "اسحب فوق المنطقة لإخفائها"
            "Drag a black box to move it" -> "اسحب منطقة الإخفاء لتحريكها"
            "Drag the lower-right corner to resize" -> "اسحب الزاوية السفلية اليمنى لتغيير الحجم"
            "Close" -> "إغلاق"
            else -> value
        }
    }
    override fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun ensureOverlay() {
        val v = overlay
        if (v == null || !v.isAttachedToWindow) {
            v?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
            overlay = null
            addOverlay()
        }
    }

    private fun addOverlay() {
        val v = OverlayView(this, this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(v, lp)
        overlay = v
    }

    private fun Rect.area() = width() * height()

    private fun isExternalPackage(packageName: String?): Boolean =
        !packageName.isNullOrBlank() &&
            packageName != applicationContext.packageName &&
            packageName != "com.android.systemui"

    /**
     * Resolve only the top application window. Returning its root lets detection and masking
     * share the same node tree, and prevents us from walking background app windows.
     */
    private fun foregroundWindow(): Pair<String, AccessibilityNodeInfo>? {
        val window = windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxWithOrNull(
                compareBy<AccessibilityWindowInfo> { it.isFocused }
                    .thenBy { it.isActive }
                    .thenBy { it.layer }
            ) ?: return null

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
        }.getOrNull()
    }

    private val relevanceCache = HashMap<String, Boolean>()

    private fun isRelevantPackage(packageName: String): Boolean =
        relevanceCache.getOrPut(packageName) {
            packageName in TARGETS || Prefs.hasProfileForPackage(this, packageName)
        }

    private fun invalidateProfileCache() {
        relevanceCache.clear()
        cachedProfileRects = null
        cachedProfilePackage = ""
        cachedManualRects = null
        cachedHasProfile = false
        cachedHasProfilePackage = ""
    }

    private fun hasProfileCached(): Boolean {
        val pkg = activePackage
        if (cachedHasProfilePackage == pkg) return cachedHasProfile
        cachedHasProfilePackage = pkg
        cachedHasProfile = Prefs.hasProfileForPackage(this, pkg)
        return cachedHasProfile
    }

    private fun profileRectsCached(): List<Rect> {
        val pkg = activePackage
        if (cachedProfilePackage == pkg && cachedProfileRects != null) return cachedProfileRects!!
        cachedProfilePackage = pkg
        cachedProfileRects = if (profileCreationId != null) profileCaptureRects
            else Prefs.profileHideRects(this, profileId(), orientationKey())
        return cachedProfileRects!!
    }

    private fun manualRectsCached(): List<Rect> {
        if (cachedManualRects != null) return cachedManualRects!!
        cachedManualRects = Prefs.manualHideRects(this, manualLayoutId(), orientationKey())
        return cachedManualRects!!
    }

    override fun doScan(): Boolean {
        lastScanAt = SystemClock.elapsedRealtime()
        var rootToRecycle: AccessibilityNodeInfo? = null
        try {
            // The Quick Settings master switch is authoritative. Lifecycle callbacks and delayed
            // scans must never resurrect profile boxes or the floating paw while it is off.
            if (!Prefs.isEnabled(this)) {
                overlay?.setStyle(false, false, Color.BLACK, 255)
                lastRenderKey = "empty"
                overlay?.setItems(emptyList())
                manualSessionActive = false
                removeControl()
                if (profileCreationId != null) cancelProfileCreation()
                return false
            }
            if (temporaryRevealActive) {
                lastRenderKey = "temporary-reveal"
                overlay?.setItems(emptyList())
                return false
            }
            ensureOverlay()
            val maskMode = Prefs.maskMode(this)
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
                Log.d(TAG, "foreground package changed to $activePackage")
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
                        profileCaptureRects = legacyProfileRects.map { Rect(it) }.toMutableList()
                    }
                    currentProfileRects = legacyProfileRects
                }
            }
            val manualVisible = Prefs.manualHideVisible(this)
            val isTarget = activePackage in TARGETS
            // Short-circuit: no profile, no manual boxes, not a target app → nothing to draw
            if (!hasActiveProfile &&
                (currentManualRects.isEmpty() || !manualVisible) &&
                !isTarget &&
                profileCreationId == null
            ) {
                if (lastRenderKey != "empty") {
                    lastRenderKey = "empty"
                    overlay?.setItems(emptyList())
                }
                return true
            }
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
                    it.first == activePackage && it.first in TARGETS
                }?.second
                if (activeRoot != null) {
                    val sc = Scan()
                    val structure = walk(activeRoot, sc, 0)
                    if (structure != null) {
                        AvatarDetectionEngine.detectAll(
                            structure, resources.displayMetrics.density,
                            resources.displayMetrics.heightPixels
                        ).forEach { candidate ->
                            val mask = candidate.mask
                            sc.items.add(OverlayItem(
                                maskFor(Rect(mask.left, mask.top, mask.right, mask.bottom)),
                                candidate.clip?.let { Rect(it.left, it.top, it.right, it.bottom) }
                            ))
                            sc.avatarRects.add(Rect(mask.left, mask.top, mask.right, mask.bottom))
                        }
                    }
                    if (maskMode == Prefs.MaskMode.SIMPLE) {
                        if (activePackage in TELEGRAM) {
                            if (!sc.hasInput) tgListLine(sc, out) else tgChat(sc, out)
                        } else {
                            lineFor(sc)?.let { out.add(it) }
                        }
                    } else {
                        out.addAll(sc.items)
                        if (activePackage in TELEGRAM) {
                            if (!sc.hasInput) out.addAll(sc.tgRows) else tgChat(sc, out)
                        }
                    }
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
            val renderKey = uniqueItems.joinToString("|") {
                "${it.rect.left},${it.rect.top},${it.rect.right},${it.rect.bottom}," +
                "${it.clip?.left},${it.clip?.top},${it.clip?.right},${it.clip?.bottom},${it.forceRect}"
            }
            if (renderKey != lastRenderKey) {
                lastRenderKey = renderKey
                overlay?.setItems(uniqueItems)
            }
            return true
        } catch (e: Exception) {
            Log.w(TAG, "scan failed", e)
            return false
        } finally {
            rootToRecycle?.let(::recycleNode)
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleNode(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < 33) node.recycle()
    }

    private fun walk(n: AccessibilityNodeInfo, sc: Scan, depth: Int): NodeInfo? {
        if (depth > 45 || sc.nodeCount >= 3000 || !n.isVisibleToUser) return null
        sc.nodeCount++
        val bounds = scanBounds[depth]
        n.getBoundsInScreen(bounds)
        val stable = Rect(bounds)
        val cls = n.className?.toString().orEmpty()
        val pkg = n.packageName?.toString().orEmpty()
        if (cls.contains("EditText")) sc.hasInput = true

        if (runCatching { n.isPassword }.getOrDefault(false)) {
            return NodeInfo("", "<password-field>", null,
                NodeBounds(stable.left, stable.top, stable.right, stable.bottom), true)
        }
        if (n.isScrollable || cls.contains("RecyclerView") || cls.contains("ListView") || cls.contains("ScrollView")) {
            if (sc.scrollRect == null || stable.area() > sc.scrollRect!!.area()) sc.scrollRect = Rect(stable)
        }
        val telegramList = pkg in TELEGRAM &&
            (cls.contains("RecyclerView") || cls.contains("RecyclerListView"))
        val listBounds = if (telegramList) stable else null
        if (listBounds != null) {
            val current = sc.listRect
            if (current == null || listBounds.area() > current.area()) sc.listRect = Rect(listBounds)
        }

        val children = ArrayList<NodeInfo>()
        for (index in 0 until n.childCount) {
            if (sc.nodeCount >= 3000) break
            val child = n.getChild(index) ?: continue
            try {
                if (listBounds != null) {
                    telegramRow(child, listBounds, sc.tgRows)
                    telegramMsgRow(child, sc.msgRows)
                }
                walk(child, sc, depth + 1)?.let(children::add)
            } finally {
                recycleNode(child)
            }
        }
        return NodeInfo(
            pkg = pkg, className = cls, viewId = runCatching { n.viewIdResourceName }.getOrNull(),
            bounds = NodeBounds(stable.left, stable.top, stable.right, stable.bottom),
            visible = true, children = children,
            clickable = runCatching { n.isClickable }.getOrDefault(false),
            scrollable = runCatching { n.isScrollable }.getOrDefault(false),
            enabled = runCatching { n.isEnabled }.getOrDefault(false),
            focusable = runCatching { n.isFocusable }.getOrDefault(false)
        )
    }

    private fun lineFor(sc: Scan): OverlayItem? {
        if (sc.avatarRects.isEmpty()) return null
        val dp = resources.displayMetrics.density
        val centers = sc.avatarRects.map { it.centerX() }.sorted()
        val center = centers[centers.size / 2]
        val scroll = sc.scrollRect
        val top = max(
            (93 * dp).toInt(),
            scroll?.top ?: sc.avatarRects.minOf { it.top }
        )
        val bottom = (scroll?.bottom ?: sc.avatarRects.maxOf { it.bottom })
            .coerceAtMost(resources.displayMetrics.heightPixels)
        if (bottom <= top) return null
        val width = (Prefs.lineThicknessDp(this) * dp).toInt()
        return OverlayItem(
            Rect(center - width / 2, top, center + width / 2, bottom),
            Rect(0, top, resources.displayMetrics.widthPixels, bottom)
        )
    }

    private fun tgListLine(sc: Scan, out: MutableList<OverlayItem>) {
        val row = sc.tgRows.firstOrNull() ?: return
        val list = sc.listRect ?: row.clip ?: return
        val dp = resources.displayMetrics.density
        val width = (Prefs.lineThicknessDp(this) * dp).toInt()
        val center = row.rect.centerX()
        val top = max((93 * dp).toInt(), list.top)
        val bottom = list.bottom.coerceAtMost(resources.displayMetrics.heightPixels)
        if (bottom > top) {
            out.add(OverlayItem(
                Rect(center - width / 2, top, center + width / 2, bottom),
                Rect(list.left, top, list.right, bottom)
            ))
        }
    }

    /** Contact rows expose a name and a secondary status/metadata label; section shortcuts do not. */
    private fun hasContactRowContent(node: AccessibilityNodeInfo, depth: Int): Boolean {
        if (depth > 8 || !node.isVisibleToUser) return false
        var labels = if (!node.text.isNullOrBlank()) 1 else 0
        if (labels >= 2) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                if (hasContactRowContent(child, depth + 1)) return true
                if (!child.text.isNullOrBlank()) labels++
                if (labels >= 2) return true
            } finally {
                recycleNode(child)
            }
        }
        return false
    }

    /**
     * Telegram Contacts rows expose their avatar as a generic android.view.View inside a
     * CheckBox row. Use that real child bound instead of estimating from the row height.
     * UIAutomator/Accessibility clips partially visible child bounds, so reconstruct the
     * full circle at the clipped edge and let the row/list intersection clip the overlay.
     */
    private fun telegramRow(c: AccessibilityNodeInfo, list: Rect, out: MutableList<OverlayItem>) {
        if (!c.isVisibleToUser || c.childCount == 0 || !hasContactRowContent(c, 0)) return
        val row = Rect().also { c.getBoundsInScreen(it) }
        if (row.isEmpty || row.width() < resources.displayMetrics.widthPixels * 0.9f) return

        val dp = resources.displayMetrics.density
        val visibleClip = Rect(row)
        if (!visibleClip.intersect(list)) return

        // This is the Contacts-screen structure from Telegram's accessibility tree:
        // CheckBox -> android.view.View (avatar), TextView (name), Switch, TextView (status).
        // Deliberately do not classify photos versus initials: both use this same avatar view.
        if (c.className?.toString() == "android.widget.CheckBox") {
            for (i in 0 until c.childCount) {
                val child = c.getChild(i) ?: continue
                try {
                    if (child.className?.toString() != "android.view.View" ||
                        !child.isVisibleToUser
                    ) continue

                    val avatar = Rect().also { child.getBoundsInScreen(it) }
                    val width = avatar.width()
                    val height = avatar.height()
                    val minAvatar = (32 * dp).toInt()
                    val maxAvatar = (56 * dp).toInt()
                    val leftInset = avatar.left - row.left
                    if (width !in minAvatar..maxAvatar ||
                        leftInset !in (8 * dp).toInt()..(24 * dp).toInt() ||
                        height <= 0
                    ) continue

                    val fullAvatar = if (height.toFloat() / width >= 0.8f) {
                        Rect(avatar)
                    } else {
                        // A clipped top/bottom row still exposes the original avatar width.
                        // Rebuild the missing part from the visible edge, then clip to the row.
                        if (height.toFloat() / width < 0.25f) continue
                        val clippedAtBottom = avatar.centerY() >
                            resources.displayMetrics.heightPixels / 2
                        if (clippedAtBottom) {
                            Rect(avatar.left, avatar.top, avatar.right, avatar.top + width)
                        } else {
                            Rect(avatar.left, avatar.bottom - width, avatar.right, avatar.bottom)
                        }
                    }
                    out.add(OverlayItem(maskFor(fullAvatar), visibleClip))
                    return
                } finally {
                    recycleNode(child)
                }
            }
        }

        // Keep the older Telegram row-layout fallback for versions/screens that do not expose
        // the generic avatar child. The Contacts hierarchy above is handled without this guess.
        val full = 72 * dp
        val h = row.height()
        val whole = h >= (66 * dp).toInt() && h <= (80 * dp).toInt()
        val partial = h in 1 until (66 * dp).toInt()
        val rowH: Float
        val rowTop: Float
        when {
            whole -> { rowH = h.toFloat(); rowTop = row.top.toFloat() }
            partial && row.top <= list.top + 2 -> { rowH = full; rowTop = row.bottom - full }
            partial && row.bottom >= list.bottom - 2 -> { rowH = full; rowTop = row.top.toFloat() }
            else -> return
        }
        val size = rowH * 0.75f
        val left = row.left + rowH * 0.125f
        val top = rowTop + (rowH - size) / 2f
        out.add(OverlayItem(
            maskFor(Rect(left.toInt(), top.toInt(), (left + size).toInt(), (top + size).toInt())),
            visibleClip
        ))
    }
    /** A full-width Telegram row; inside a chat these are the messages. */
    private fun telegramMsgRow(c: AccessibilityNodeInfo, out: MutableList<Rect>) {
        if (!c.isVisibleToUser || c.className?.contains("ViewGroup") != true) return
        val r = Rect(); c.getBoundsInScreen(r)
        if (r.width() < resources.displayMetrics.widthPixels * 0.9f) return
        out.add(r)
    }

    // ---------------------------------------------------------------------------------------
    // Telegram inside a chat: avatars are not in the accessibility tree, so derive their
    // fixed left-side position from the visible message rows.
    // ---------------------------------------------------------------------------------------

    private fun tgChat(sc: Scan, out: MutableList<OverlayItem>) {
        val list = sc.listRect ?: return
        val dp = resources.displayMetrics.density
        // skip date pills / service lines (too short for an avatar) and rows cut off at the bottom
        val rows = sc.msgRows.filter { it.height() >= 44 * dp && it.bottom < list.bottom - 2 }
        if (rows.isEmpty()) return
        val toolbarBottom = (93 * dp).toInt()
        if (Prefs.maskMode(this) == Prefs.MaskMode.SIMPLE) {
            val top = max(toolbarBottom, rows.minOf { it.top })
            val bottom = rows.maxOf { it.bottom }.coerceAtMost(list.bottom)
            val column = Rect(
                (6 * dp).toInt(),
                top,
                (48 * dp).toInt(),
                bottom
            )
            out.add(OverlayItem(barFor(column), Rect(list.left, top, list.right, bottom)))
            return
        }
        for (r in rows) {
            val avatar = dynamicSlot(r, dp)
            val clip = Rect(r.left, max(r.top, toolbarBottom), r.left + (54 * dp).toInt(), r.bottom)
            out.add(OverlayItem(maskFor(avatar), clip))
        }
    }

    private fun dynamicSlot(r: Rect, dp: Float): Rect {
        val size = (42 * dp).toInt()
        val left = (r.left + 6 * dp).toInt()
        val bottom = r.bottom - (2.3f * dp).toInt()
        return Rect(left, bottom - size, left + size, bottom)
    }

    private fun maskFor(r: Rect): Rect {
        return if (Prefs.maskMode(this) == Prefs.MaskMode.DYNAMIC) circleFor(r) else barFor(r)
    }

    private fun barFor(r: Rect): Rect {
        val width = (Prefs.lineThicknessDp(this) * resources.displayMetrics.density).toInt()
        val center = (r.left + r.right) / 2
        return Rect(center - width / 2, r.top, center + width / 2, r.bottom)
    }

    private fun circleFor(r: Rect): Rect {
        val size = (Prefs.circleSizeDp(this) * resources.displayMetrics.density).toInt()
        val actual = minOf(size, r.width(), r.height())
        val cx = (r.left + r.right) / 2
        val cy = (r.top + r.bottom) / 2
        return Rect(cx - actual / 2, cy - actual / 2, cx + actual / 2, cy + actual / 2)
    }

}