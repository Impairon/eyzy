package com.abo.avatarblackout

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.PowerManager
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
import android.net.Uri
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AvatarService : AccessibilityService(), ProfileEditorHost {

    companion object {
        internal const val TAG = "Swizy"
        @Volatile var instance: AvatarService? = null
        private val TELEGRAM = setOf(
            "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus"
        )
        internal val TARGETS = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "com.linkedin.android", "org.thunderdog.challegram", "com.instagram.android"
        ) + TELEGRAM
        private const val LINKEDIN = "com.linkedin.android"
        /** Safety-tick interval while the foreground app needs no masking. */
        private const val IDLE_TICK_MS = 10_000L
        // view-id fragments that mark a profile picture

    }

    /** Everything found in one app window. Telegram guesses are kept apart so they can be dropped or replaced. */

    internal lateinit var wm: WindowManager
    override val context: Context get() = this
    override val icon get() = controlIcon
    internal var overlay: OverlayView? = null
    private var control: ControlView? = null
    private var closeTarget: CloseTargetView? = null
    override var manualSessionActive = false
        internal set
    override var temporaryRevealActive = false
        internal set
    private val temporaryRevealTimeout = Runnable { endTemporaryReveal() }
    override var selectionStart: Pair<Float, Float>? = null
    internal val profileEditor by lazy(LazyThreadSafetyMode.NONE) { ProfileEditor(this) }
    override var movingAreaIndex: Int
        get() = profileEditor.movingAreaIndex
        set(value) { profileEditor.movingAreaIndex = value }
    override var movingAreaStart: Pair<Float, Float>?
        get() = profileEditor.movingAreaStart
        set(value) { profileEditor.movingAreaStart = value }
    override var movingTouchOffset: Pair<Float, Float>?
        get() = profileEditor.movingTouchOffset
        set(value) { profileEditor.movingTouchOffset = value }
    override var movingPreview: Rect?
        get() = profileEditor.movingPreview
        set(value) { profileEditor.movingPreview = value }
    override var resizingAreaIndex: Int
        get() = profileEditor.resizingAreaIndex
        set(value) { profileEditor.resizingAreaIndex = value }
    override var resizingTouchOffset: Pair<Float, Float>?
        get() = profileEditor.resizingTouchOffset
        set(value) { profileEditor.resizingTouchOffset = value }
    override var resizingPreview: Rect?
        get() = profileEditor.resizingPreview
        set(value) { profileEditor.resizingPreview = value }
    override val profileCreationId: String? get() = profileEditor.id
    internal val profileCreationPackage: String? get() = profileEditor.packageName
    internal val profileCaptureRects: MutableList<Rect> get() = profileEditor.rects
    private val profileCreationNew: Boolean get() = profileEditor.isNew
    override var activePackage = ""
        internal set
    internal var lastEventPackage = ""
    internal var lastEventPackageAt = 0L
    internal var cachedProfileRects: List<Rect>? = null
    internal var cachedProfilePackage = ""
    internal var cachedManualRects: List<Rect>? = null
    internal var cachedKeyboardTop: Int? = null
    internal var cachedKeyboardTopTime = 0L
    internal var cachedHasProfile = false
    internal var cachedHasProfilePackage = ""
    private val headsetAnnouncer by lazy(LazyThreadSafetyMode.NONE) {
        HeadsetTimeAnnouncer(applicationContext, handler)
    }
    private val handler = Handler(Looper.getMainLooper())
    /**
     * Items last handed to the overlay, compared by value so an unchanged scan does not repaint.
     * null forces the next scan to render. (Replaces the old string "render key".)
     */
    internal var lastItems: List<OverlayItem>? = null
    internal val throttle = ScanThrottle()
    /** True after a scan found nothing to mask in the foreground app; slows the safety tick down. */
    internal var idleBackoff = false
    private val powerManager by lazy(LazyThreadSafetyMode.NONE) { getSystemService(PowerManager::class.java) }
    private fun isScreenOn() = powerManager?.isInteractive ?: true
    // Decode the 500px source at one-quarter size; the paw is drawn at roughly 32dp.
    private val controlIcon by lazy {
        val options = BitmapFactory.Options().apply { inSampleSize = 4 }
        BitmapFactory.decodeResource(resources, R.drawable.swizy_logo_small, options)
    }
    internal val scan = Runnable { doScan() }
    internal val screenScanner by lazy(LazyThreadSafetyMode.NONE) { ScreenScanner(this, TELEGRAM) }
    // Reuse one bounds object per recursion depth instead of allocating one for every node.
    // safety net: rescan every second so a missed event or a dropped overlay recovers by itself
    private val tick = object : Runnable {
        override fun run() {
            if (!Prefs.isEnabled(this@AvatarService)) return
            // A dark screen cannot change; the SCREEN_ON receiver restarts the tick.
            if (!isScreenOn()) return
            val base = if (Prefs.performanceMode(this@AvatarService)) 2000L else 1000L
            val interval = if (idleBackoff) IDLE_TICK_MS else base
            // Accessibility events are the fast path. Do not repeat a full tree traversal
            // when an event-driven scan has already run during this recovery interval.
            if (throttle.sinceLastScan(SystemClock.uptimeMillis()) >= interval) doScan()
            handler.postDelayed(this, interval)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    cancelScheduledScan()
                    handler.removeCallbacks(tick)
                }
                Intent.ACTION_SCREEN_ON -> if (Prefs.isEnabled(this@AvatarService)) refresh()
            }
        }
    }
    private var screenReceiverRegistered = false

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        )
        screenReceiverRegistered = true
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
    }

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        registerScreenReceiver()
        addOverlay()
        refresh()
        if (Prefs.headsetTime(this)) headsetAnnouncer.initialize()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        unregisterScreenReceiver()
        handler.removeCallbacks(tick)
        cancelScheduledScan()
        handler.removeCallbacks(temporaryRevealTimeout)
        temporaryRevealActive = false
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        control?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        control = null
        hideCloseTarget()
        headsetAnnouncer.shutdown()
        manualSessionActive = false
        profileEditor.reset()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    /**
     * Writes a debug-only, privacy-safe accessibility tree snapshot.
     * User-authored text, descriptions, hints, and labels are never read or stored.
     */
    override var lastExportWasUnsupported = false
        internal set

    override fun exportAccessibilityTree(): Uri? = exportAccessibilityTreeInternal()

    override fun saveProfileRects(rects: List<Rect>) = saveProfileRectsInternal(rects)

    override fun manualDisplayRect(rect: Rect): Rect = manualDisplayRectInternal(rect)

    override fun manualStoredRect(displayed: Rect, index: Int): Rect =
        manualStoredRectInternal(displayed, index)

    override fun editableDisplayRects() = editableDisplayRectsInternal()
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
        lastItems = null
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
        if (BuildConfig.DEBUG) ScanStats.onEvent(e?.eventType ?: -1)
        val eventPkg = e?.packageName?.toString().orEmpty()
        val eventType = e?.eventType
        val isContentOrScroll = eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        // Reject unrelated noisy events before querying all windows or parsing saved profiles.
        // Window-state/window-list events stay global so leaving a supported app clears the mask.
        if (isContentOrScroll && eventPkg.isNotBlank() && !isRelevantPackage(eventPkg)) return

        val windowChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        // The foreground app may have changed: leave idle mode so the next scan re-evaluates it.
        if (windowChange) idleBackoff = false

        if (eventPkg.isNotBlank()) {
            // Our own/System UI events invalidate an older app hint instead of leaving it stale.
            lastEventPackage = eventPkg
            lastEventPackageAt = if (isExternalPackage(eventPkg)) {
                SystemClock.elapsedRealtime()
            } else {
                0L
            }
        }

        // Typing indicators, timers and counters change text only; they cannot move or create an
        // avatar, so they do not need a tree walk.
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            isTextOnlyContentChange(e?.contentChangeTypes ?: 0)
        ) return

        val kbTop = keyboardTop() ?: 0
        if (kbTop != lastKeyboardTop) {
            lastKeyboardTop = kbTop
            requestScan(0L)
            return
        }

        val perf = Prefs.performanceMode(this)
        val minGapMs = when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> 0L
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> if (perf) 200L else 100L
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> if (perf) 350L else 150L
            else -> return
        }
        requestScan(minGapMs)
    }

    /**
     * Throttled scan request. The first request after a quiet period runs at once; requests that
     * arrive during the minimum gap collapse into a single scan at the end of it. Queued scans are
     * never cancelled by later events (see [ScanThrottle]).
     */
    private fun requestScan(minGapMs: Long) {
        val due = throttle.request(SystemClock.uptimeMillis(), minGapMs) ?: return
        handler.removeCallbacks(scan)
        handler.postAtTime(scan, due)
    }

    internal fun cancelScheduledScan() {
        handler.removeCallbacks(scan)
        throttle.cancel()
    }

    fun refresh() {
        applyHeadsetFilter()
        cancelScheduledScan()
        handler.removeCallbacks(tick)
        lastItems = null
        idleBackoff = false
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
        if (rescan && Prefs.isEnabled(this)) requestScan(100L)
    }

    /** Says the time out loud. Also used by the "Say the time now" button in Settings. */
    fun announceCurrentTime() = headsetAnnouncer.announceCurrentTime()

    /** Temporarily removes all masks while the reveal control is held. */
    override fun beginTemporaryReveal() {
        if (!Prefs.isEnabled(this)) return
        temporaryRevealActive = true
        handler.removeCallbacks(temporaryRevealTimeout)
        handler.postDelayed(temporaryRevealTimeout, 12_000L)
        lastItems = emptyList()
        overlay?.setItems(emptyList())
    }

    /** Restores protection on release, interruption, or the safety timeout. */
    override fun endTemporaryReveal() {
        if (!temporaryRevealActive) return
        temporaryRevealActive = false
        handler.removeCallbacks(temporaryRevealTimeout)
        lastItems = null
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

    override fun beginManualHideSelection() = beginManualHideSelectionImpl()
    override fun finishManualSelection(rect: Rect) = finishManualSelectionImpl(rect)
    override fun removeLastManualArea() = removeLastManualAreaImpl()
    override fun removeAllManualAreas() = removeAllManualAreasImpl()
    override fun toggleManualAreas() = toggleManualAreasImpl()
    override fun beginManualAreaMove() = beginManualAreaMoveImpl()
    override fun beginManualAreaResize() = beginManualAreaResizeImpl()
    override fun finishManualAreaMove(index: Int, start: Pair<Float, Float>, end: Pair<Float, Float>) =
        finishManualAreaMoveImpl(index, start, end)
    override fun areaAtTouch(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect =
        areaAtTouchImpl(old, x, y, offset)
    override fun resizedArea(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect =
        resizedAreaImpl(old, x, y, offset)
    override fun finishManualAreaResize() = finishManualAreaResizeImpl()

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

    override fun invalidateControl() { control?.invalidate() }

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

    override fun beginProfileCreation() = profileEditor.begin()

    override fun saveProfileCreation() = profileEditor.save()

    override fun cancelProfileCreation() = profileEditor.cancel()

    override fun removeControl() {
        control?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        control = null
        hideCloseTarget()
    }

    override fun showCloseTarget() {
        if (closeTarget != null) return
        val target = CloseTargetView(this, this)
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

    override fun menuLabel(value: String): String {
        val language = getSharedPreferences("avb", Context.MODE_PRIVATE)
            .getString("app_language", "ar") ?: "ar"
        return UiText.translate(value, language, this)
    }
    override fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun isExternalPackage(packageName: String?): Boolean =
        !packageName.isNullOrBlank() &&
            packageName != applicationContext.packageName &&
            packageName != "com.android.systemui"

    /**
     * Resolve only the top application window. Returning its root lets detection and masking
     * share the same node tree, and prevents us from walking background app windows.
     */
    override fun invalidateProfileCache() {
        relevanceCache.clear()
        cachedProfileRects = null
        cachedProfilePackage = ""
        cachedManualRects = null
        cachedHasProfile = false
        cachedHasProfilePackage = ""
    }

    override fun doScan(): Boolean {
        throttle.onScanStarted(SystemClock.uptimeMillis())
        handler.removeCallbacks(scan)           // a scan starting now makes any queued one redundant
        val startNs = System.nanoTime()
        try {
            return scanNow()
        } finally {
            val ns = System.nanoTime() - startNs
            throttle.onScanFinished(ns / 1_000_000L)
        }
    }

}