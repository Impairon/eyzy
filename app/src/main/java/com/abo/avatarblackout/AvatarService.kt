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
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.text.format.DateFormat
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

class AvatarService : AccessibilityService() {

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

    /** One black circle: where to draw it, and an optional area it must not leave (for half-visible rows). */
    private class Item(
        val rect: Rect,
        val clip: Rect? = null,
        val forceRect: Boolean = false
    )

    /** Everything found in one app window. Telegram guesses are kept apart so they can be dropped or replaced. */
    private class Scan {
        var nodeCount = 0
        val items = ArrayList<Item>()
        val avatarRects = ArrayList<Rect>()
        val tgRows = ArrayList<Item>()   // chat-list avatar guesses
        val msgRows = ArrayList<Rect>()  // message rows inside a chat
        var listRect: Rect? = null
        var scrollRect: Rect? = null
        var hasInput = false
    }

    private lateinit var wm: WindowManager
    private var overlay: OverlayView? = null
    private var control: ControlView? = null
    private var closeTarget: CloseTargetView? = null
    private var manualSessionActive = false
    private var temporaryRevealActive = false
    private val temporaryRevealTimeout = Runnable { endTemporaryReveal() }
    private var selectionStart: Pair<Float, Float>? = null
    private var movingAreaIndex = -1
    private var movingAreaStart: Pair<Float, Float>? = null
    private var movingTouchOffset: Pair<Float, Float>? = null
    private var movingPreview: Rect? = null
    private var resizingAreaIndex = -1
    private var resizingTouchOffset: Pair<Float, Float>? = null
    private var resizingPreview: Rect? = null
    private var profileCreationId: String? = null
    private var profileCreationPackage: String? = null
    private var profileCaptureRects = mutableListOf<Rect>()
    private var profileCreationNew = false
    private var activePackage = ""
    private var lastEventPackage = ""
    private var lastEventPackageAt = 0L
    private var cachedProfileRects: List<Rect>? = null
    private var cachedProfilePackage = ""
    private var cachedManualRects: List<Rect>? = null
    private var cachedHasProfile = false
    private var cachedHasProfilePackage = ""
    private var timeSpeaker: TextToSpeech? = null
    private var timeSpeakerReady = false
    private var configuredTtsLocale: Locale? = null
    private var pendingTimeText: String? = null
    private var pendingTimeUtteranceId: String? = null
    private var activeUtteranceId: String? = null
    private var utteranceSequence = 0L
    private var speechTimeout: Runnable? = null
    private var pendingTimeAnnouncement = false
    private var headsetKeyDown = false
    private var headsetKeyDownTime = 0L
    private var headsetLongPressTriggered = false
    private var replayingMediaKey = false
    private val headsetLongPress = Runnable {
        if (headsetKeyDown && Prefs.headsetTime(this)) {
            headsetLongPressTriggered = true
            announceCurrentTime()
        }
    }
    private var resumeAfterTime = false
    private var speakingTime = false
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
        if (Prefs.headsetTime(this)) initializeTimeSpeaker()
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
        handler.removeCallbacks(headsetLongPress)
        speechTimeout?.let { handler.removeCallbacks(it) }
        speechTimeout = null
        timeSpeaker?.stop()
        timeSpeaker?.shutdown()
        timeSpeaker = null
        timeSpeakerReady = false
        configuredTtsLocale = null
        pendingTimeText = null
        pendingTimeUtteranceId = null
        activeUtteranceId = null
        pendingTimeAnnouncement = false
        speakingTime = false
        headsetKeyDown = false
        headsetKeyDownTime = 0L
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
    private var lastExportWasUnsupported = false

    fun exportAccessibilityTree(): File? {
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

    private fun isHeadsetKey(code: Int) =
        // HEADSETHOOK is the middle button of most wired headsets, and the key behind the
        // "long press starts the voice assistant" behaviour
        code == KeyEvent.KEYCODE_HEADSETHOOK ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_STOP

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (replayingMediaKey || !Prefs.headsetTime(this)) return false
        if (!isHeadsetKey(event.keyCode)) return false
        Log.d(TAG, "headset key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} " +
            "repeat=${event.repeatCount} device=${event.deviceId} downTime=${event.downTime}")
        // Do not steal the headset button while Android is handling a call.
        val audio = getSystemService(AudioManager::class.java)
        if (audio != null && audio.mode != AudioManager.MODE_NORMAL) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // A missing ACTION_UP must not poison the next press. A fresh DOWN
                // (repeatCount == 0) always starts a new press, even if the previous
                // headset event was never paired with its UP event.
                if (!headsetKeyDown || event.repeatCount == 0) {
                    headsetKeyDown = true
                    headsetKeyDownTime = event.downTime
                    headsetLongPressTriggered = false
                    handler.removeCallbacks(headsetLongPress)
                    handler.postDelayed(headsetLongPress, 700L)
                }
                // Consume repeats too, otherwise Android may launch its voice assistant.
                return true
            }
            KeyEvent.ACTION_UP -> {
                val matchesCurrentPress = headsetKeyDown &&
                    (event.downTime == 0L || headsetKeyDownTime == 0L ||
                        event.downTime == headsetKeyDownTime)
                if (!matchesCurrentPress) return true
                handler.removeCallbacks(headsetLongPress)
                val wasLongPress = headsetLongPressTriggered
                headsetKeyDown = false
                headsetKeyDownTime = 0L
                headsetLongPressTriggered = false
                if (!wasLongPress) dispatchMediaKey(event.keyCode)
                return true
            }
            else -> return true
        }
    }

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
        if (Prefs.headsetTime(this)) initializeTimeSpeaker()
    }

    /** Repaint settings changes without restarting detection or traversing accessibility nodes. */
    fun refreshAppearance(rescan: Boolean = false) {
        control?.refreshOpacity()
        overlay?.invalidate()
        if (rescan && Prefs.isEnabled(this)) scheduleScan(100L)
    }

    /** Says the time out loud. Also used by the "Say the time now" button in Settings. */
    fun announceCurrentTime() {
        // Keep one repeat request instead of silently dropping a press while TTS is busy.
        if (speakingTime) {
            pendingTimeAnnouncement = true
            return
        }
        val locale = configuredTtsLocale ?: Locale.getDefault()
        val pattern = if (DateFormat.is24HourFormat(this)) "H:mm" else "h:mm a"
        val time = SimpleDateFormat(pattern, locale).format(Date())
        val text = if (locale.language == "en") "The time is $time" else time
        val audio = getSystemService(AudioManager::class.java)
        if (!resumeAfterTime) {
            resumeAfterTime = audio?.isMusicActive == true
            if (resumeAfterTime) dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        speakingTime = true
        val utteranceId = "swizy-time-${++utteranceSequence}"
        activeUtteranceId = utteranceId
        speechTimeout?.let { handler.removeCallbacks(it) }
        val timeout = Runnable { finishTimeAnnouncement(utteranceId) }
        speechTimeout = timeout
        handler.postDelayed(timeout, 20_000L)
        speakTimeText(text, utteranceId)
    }

    /** Prepare Android TTS before the first headset press instead of paying its cold-start cost. */
    private fun initializeTimeSpeaker() {
        if (timeSpeaker != null) return
        timeSpeaker = TextToSpeech(applicationContext) { status ->
            val tts = timeSpeaker
            if (status != TextToSpeech.SUCCESS || tts == null) {
                Log.w(TAG, "text-to-speech failed to start: $status")
                timeSpeaker = null
                timeSpeakerReady = false
                val failedId = pendingTimeUtteranceId ?: activeUtteranceId
                pendingTimeText = null
                pendingTimeUtteranceId = null
                if (failedId != null) finishTimeAnnouncement(failedId)
                return@TextToSpeech
            }
            configureSystemVoice(tts)
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    Log.d(TAG, "time announcement started: $utteranceId")
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { id -> handler.post { finishTimeAnnouncement(id) } }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    Log.w(TAG, "time announcement error $errorCode: $utteranceId")
                    utteranceId?.let { id -> handler.post { finishTimeAnnouncement(id) } }
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    utteranceId?.let { id -> handler.post { finishTimeAnnouncement(id) } }
                }
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { id -> handler.post { finishTimeAnnouncement(id) } }
                }
            })
            timeSpeakerReady = true
            val pending = pendingTimeText
            val pendingId = pendingTimeUtteranceId
            pendingTimeText = null
            pendingTimeUtteranceId = null
            if (pending != null && pendingId != null && pendingId == activeUtteranceId) {
                val result = tts.speak(pending, TextToSpeech.QUEUE_FLUSH, null, pendingId)
                if (result == TextToSpeech.ERROR) {
                    Log.w(TAG, "Android rejected the time announcement")
                    finishTimeAnnouncement(pendingId)
                }
            }
        }
    }

    private fun speakTimeText(text: String, utteranceId: String) {
        val engine = timeSpeaker
        if (engine == null || !timeSpeakerReady) {
            pendingTimeText = text
            pendingTimeUtteranceId = utteranceId
            initializeTimeSpeaker()
            return
        }
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            Log.w(TAG, "Android rejected the time announcement")
            finishTimeAnnouncement(utteranceId)
        }
    }

    private fun configureSystemVoice(tts: TextToSpeech) {
        val selected = tts.voice ?: tts.defaultVoice
        if (selected == null) {
            Log.w(TAG, "Android has no configured TTS voice")
            return
        }
        configuredTtsLocale = selected.locale
        val result = tts.setLanguage(selected.locale)
        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "configured TTS language is unavailable: ${selected.locale}")
        }
        tts.voice = selected
        Log.d(TAG, "using Android configured TTS voice ${selected.name} (${selected.locale})")
    }

    private fun finishTimeAnnouncement(utteranceId: String? = null) {
        if (utteranceId != null && utteranceId != activeUtteranceId) return
        speechTimeout?.let { handler.removeCallbacks(it) }
        speechTimeout = null
        if (!speakingTime) return
        speakingTime = false
        activeUtteranceId = null
        pendingTimeText = null
        pendingTimeUtteranceId = null
        if (pendingTimeAnnouncement) {
            pendingTimeAnnouncement = false
            // Keep media paused across a queued repeat; resume only after the final utterance.
            handler.post { announceCurrentTime() }
            return
        }
        if (resumeAfterTime) {
            resumeAfterTime = false
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        replayingMediaKey = true
        try {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } finally {
            replayingMediaKey = false
        }
    }

    /** Temporarily removes all masks while the reveal control is held. */
    fun beginTemporaryReveal() {
        if (!Prefs.isEnabled(this)) return
        temporaryRevealActive = true
        handler.removeCallbacks(temporaryRevealTimeout)
        handler.postDelayed(temporaryRevealTimeout, 12_000L)
        lastRenderKey = "temporary-reveal"
        overlay?.setItems(emptyList())
    }

    /** Restores protection on release, interruption, or the safety timeout. */
    fun endTemporaryReveal() {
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

    private fun beginManualHideSelection() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        selectionStart = null
        removeControl()
        overlay?.setSelectionMode(true)
        setOverlayTouchable(true)
    }

    private fun finishManualSelection(rect: Rect) {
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

    private fun removeLastManualArea() {
        val areas = editableRects()
        if (areas.isEmpty()) return
        saveEditableRects(areas.dropLast(1))
        doScan()
    }

    private fun removeAllManualAreas() {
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

    private fun toggleManualAreas() {
        Prefs.setManualHideVisible(this, !Prefs.manualHideVisible(this))
        doScan()
    }

    private fun beginManualAreaMove() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        movingAreaIndex = -1
        movingAreaStart = null
        movingTouchOffset = null
        movingPreview = null
        removeControl()
        overlay?.setMoveMode(true)
        setOverlayTouchable(true)
    }

    private fun beginManualAreaResize() {
        if (!Prefs.isEnabled(this) || !manualSessionActive) return
        resizingAreaIndex = -1
        resizingTouchOffset = null
        resizingPreview = null
        removeControl()
        overlay?.setResizeMode(true)
        setOverlayTouchable(true)
    }

    private fun finishManualAreaMove(index: Int, start: Pair<Float, Float>, end: Pair<Float, Float>) {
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

    private fun areaAtTouch(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val left = (x - offset.first).toInt()
            .coerceIn(0, (screenW - old.width()).coerceAtLeast(0))
        val top = (y - offset.second).toInt()
            .coerceIn(0, (screenH - old.height()).coerceAtLeast(0))
        return Rect(left, top, left + old.width(), top + old.height())
    }

    private fun resizedArea(old: Rect, x: Float, y: Float, offset: Pair<Float, Float>): Rect {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val right = (x - offset.first).toInt().coerceIn(old.left + dp(12), screenW)
        val bottom = (y - offset.second).toInt().coerceIn(old.top + dp(12), screenH)
        return Rect(old.left, old.top, right, bottom)
    }

    private fun finishManualAreaResize() {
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

    private fun setOverlayTouchable(touchable: Boolean) {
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

    private fun addControl() {
        if (control != null || !manualSessionActive) return
        val v = ControlView(this)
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

    private fun orientationKey() =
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

    private fun manualDisplayRect(rect: Rect): Rect {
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

    private fun manualStoredRect(displayed: Rect, index: Int): Rect {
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

    private fun editableDisplayRects() = editableRects().map { manualDisplayRect(it) }

    private fun beginProfileCreation() {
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

    private fun saveProfileCreation() {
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

    private fun cancelProfileCreation() {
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

    private fun showCloseTarget() {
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

    private fun hideCloseTarget() {
        closeTarget?.let { runCatching { wm.removeView(it) } }
        closeTarget = null
    }

    private fun isOverCloseTarget(rawY: Float): Boolean =
        rawY >= resources.displayMetrics.heightPixels - dp(112)

    private fun closeManualSession() {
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

    private fun menuLabel(value: String): String {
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
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun ensureOverlay() {
        val v = overlay
        if (v == null || !v.isAttachedToWindow) {
            v?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
            overlay = null
            addOverlay()
        }
    }

    private fun addOverlay() {
        val v = OverlayView(this)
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

    private fun doScan(): Boolean {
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
            val out = ArrayList<Item>()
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
                currentManualRects.map { Item(manualDisplayRect(it), forceRect = true) }
            } else emptyList()
            val isEditingThisApp =
                profileCreationId != null && profileCreationPackage == activePackage
            val profileItems = if (manualVisible &&
                (isEditingThisApp || (profileCreationId == null && hasActiveProfile)) &&
                currentProfileRects.isNotEmpty()
            ) {
                currentProfileRects.map { Item(manualDisplayRect(it), forceRect = true) }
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
                            sc.items.add(Item(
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

    private fun lineFor(sc: Scan): Item? {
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
        return Item(
            Rect(center - width / 2, top, center + width / 2, bottom),
            Rect(0, top, resources.displayMetrics.widthPixels, bottom)
        )
    }

    private fun tgListLine(sc: Scan, out: MutableList<Item>) {
        val row = sc.tgRows.firstOrNull() ?: return
        val list = sc.listRect ?: row.clip ?: return
        val dp = resources.displayMetrics.density
        val width = (Prefs.lineThicknessDp(this) * dp).toInt()
        val center = row.rect.centerX()
        val top = max((93 * dp).toInt(), list.top)
        val bottom = list.bottom.coerceAtMost(resources.displayMetrics.heightPixels)
        if (bottom > top) {
            out.add(Item(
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
    private fun telegramRow(c: AccessibilityNodeInfo, list: Rect, out: MutableList<Item>) {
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
                    out.add(Item(maskFor(fullAvatar), visibleClip))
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
        out.add(Item(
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

    private fun tgChat(sc: Scan, out: MutableList<Item>) {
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
            out.add(Item(barFor(column), Rect(list.left, top, list.right, bottom)))
            return
        }
        for (r in rows) {
            val avatar = dynamicSlot(r, dp)
            val clip = Rect(r.left, max(r.top, toolbarBottom), r.left + (54 * dp).toInt(), r.bottom)
            out.add(Item(maskFor(avatar), clip))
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

    private inner class OverlayView(c: Context) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private val resizeHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(139, 92, 246)
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dp(16).toFloat()
        }
        private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ovalRect = RectF()
        private val selectionRect = RectF()
        private var dynamicMask = false
        private var showPrivacyIndicator = false
        private var styleColor = Color.BLACK
        private var styleAlpha = 255
        private var locationDirty = true
        private var items: List<Item> = emptyList()
        private var selection = false
        private var moveMode = false
        private var resizeMode = false
        private var selectionEnd: Pair<Float, Float>? = null
        private val loc = IntArray(2)

        fun setItems(i: List<Item>) { items = i; invalidate() }
        fun setStyle(dynamic: Boolean, showIndicator: Boolean, color: Int, alpha: Int) {
            val normalizedAlpha = alpha.coerceIn(0, 255)
            val changed = dynamicMask != dynamic ||
                showPrivacyIndicator != showIndicator ||
                styleColor != color || styleAlpha != normalizedAlpha
            if (!changed) return
            dynamicMask = dynamic
            showPrivacyIndicator = showIndicator
            styleColor = color
            styleAlpha = normalizedAlpha
            paint.color = color
            paint.alpha = normalizedAlpha
            invalidate()
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            locationDirty = true
        }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            locationDirty = true
        }
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (changed) locationDirty = true
        }
        fun setSelectionMode(enabled: Boolean) {
            selection = enabled
            selectionEnd = null
            invalidate()
        }
        fun setMoveMode(enabled: Boolean) {
            moveMode = enabled
            movingAreaIndex = -1
            movingAreaStart = null
            movingTouchOffset = null
            movingPreview = null
            invalidate()
        }
        fun setResizeMode(enabled: Boolean) {
            resizeMode = enabled
            resizingAreaIndex = -1
            resizingTouchOffset = null
            resizingPreview = null
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!selection && !moveMode && !resizeMode) return false
            getLocationOnScreen(loc)
            val screenX = event.x + loc[0]
            val screenY = event.y + loc[1]
            if (moveMode) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val areas = editableDisplayRects()
                        movingAreaIndex = areas.indexOfLast { it.contains(screenX.toInt(), screenY.toInt()) }
                        if (movingAreaIndex >= 0) {
                            movingAreaStart = screenX to screenY
                            val area = areas[movingAreaIndex]
                            movingTouchOffset = (
                                screenX - area.left.toFloat()
                            ) to (
                                screenY - area.top.toFloat()
                            )
                            movingPreview = manualStoredRect(areas[movingAreaIndex], movingAreaIndex)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val index = movingAreaIndex
                        val offset = movingTouchOffset
                        if (index >= 0 && offset != null) {
                            val areas = editableDisplayRects()
                            val area = areas.getOrNull(index) ?: return true
                            movingPreview = manualStoredRect(areaAtTouch(
                                area,
                                screenX, screenY, offset
                            ), index)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        val start = movingAreaStart
                        if (movingAreaIndex >= 0 && start != null) {
                            finishManualAreaMove(
                                movingAreaIndex, start, screenX to screenY
                            )
                        } else {
                            setMoveMode(false)
                            setOverlayTouchable(false)
                            addControl()
                        }
                    }
                }
                return true
            }
            if (resizeMode) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val areas = editableDisplayRects()
                        val handle = dp(48)
                        resizingAreaIndex = areas.indexOfLast {
                            screenX >= it.right - handle && screenX <= it.right &&
                                screenY >= it.bottom - handle && screenY <= it.bottom
                        }
                        if (resizingAreaIndex >= 0) {
                            val area = areas[resizingAreaIndex]
                            resizingTouchOffset = (
                                screenX - area.right.toFloat()
                            ) to (
                                screenY - area.bottom.toFloat()
                            )
                            resizingPreview = manualStoredRect(area, resizingAreaIndex)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val index = resizingAreaIndex
                        val offset = resizingTouchOffset
                        if (index >= 0 && offset != null) {
                            val areas = editableDisplayRects()
                            val area = areas.getOrNull(index) ?: return true
                            resizingPreview = manualStoredRect(resizedArea(
                                area,
                                screenX, screenY, offset
                            ), index)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (resizingAreaIndex >= 0) {
                            finishManualAreaResize()
                        } else {
                            setResizeMode(false)
                            setOverlayTouchable(false)
                            addControl()
                        }
                    }
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    selectionStart = screenX to screenY
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    selectionEnd = screenX to screenY
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val start = selectionStart
                    if (start != null) {
                        selectionEnd = screenX to screenY
                        finishManualSelection(Rect(
                            minOf(start.first, screenX).toInt(),
                            minOf(start.second, screenY).toInt(),
                            maxOf(start.first, screenX).toInt(),
                            maxOf(start.second, screenY).toInt()
                        ))
                    }
                    selectionStart = null
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            if (locationDirty) {
                getLocationOnScreen(loc)
                locationDirty = false
            }
            val dx = loc[0]; val dy = loc[1]
            val editableDisplay = if (movingAreaIndex >= 0 || resizingAreaIndex >= 0) {
                editableDisplayRects()
            } else {
                emptyList()
            }
            val movingSource = editableDisplay.getOrNull(movingAreaIndex)
            val resizingSource = editableDisplay.getOrNull(resizingAreaIndex)
            for (item in items) {
                canvas.save()
                try {
                    val rect = item.rect
                    val isPreviewed = item.forceRect &&
                        (rect == movingSource || rect == resizingSource)
                    if (!isPreviewed) {
                        item.clip?.let { clip ->
                            canvas.clipRect(
                                (clip.left - dx).toFloat(), (clip.top - dy).toFloat(),
                                (clip.right - dx).toFloat(), (clip.bottom - dy).toFloat()
                            )
                        }
                        val left = (rect.left - dx).toFloat()
                        val top = (rect.top - dy).toFloat()
                        val right = (rect.right - dx).toFloat()
                        val bottom = (rect.bottom - dy).toFloat()
                        if (!item.forceRect && dynamicMask) {
                            ovalRect.set(left, top, right, bottom)
                            canvas.drawOval(ovalRect, paint)
                        } else {
                            canvas.drawRect(left, top, right, bottom, paint)
                        }
                    }
                } finally {
                    canvas.restore()
                }
            }
            movingPreview?.takeIf { movingAreaIndex >= 0 }?.let { preview ->
                val displayed = manualDisplayRect(preview)
                canvas.drawRect(
                    displayed.left - dx.toFloat(), displayed.top - dy.toFloat(),
                    displayed.right - dx.toFloat(), displayed.bottom - dy.toFloat(), paint
                )
            }
            resizingPreview?.takeIf { resizingAreaIndex >= 0 }?.let { preview ->
                val displayed = manualDisplayRect(preview)
                canvas.drawRect(
                    displayed.left - dx.toFloat(), displayed.top - dy.toFloat(),
                    displayed.right - dx.toFloat(), displayed.bottom - dy.toFloat(), paint
                )
            }
            if (showPrivacyIndicator) {
                indicatorPaint.color = Color.argb(220, 35, 29, 46)
                canvas.drawRoundRect(
                    dp(12).toFloat(), dp(12).toFloat(),
                    dp(106).toFloat(), dp(42).toFloat(),
                    dp(15).toFloat(), dp(15).toFloat(), indicatorPaint
                )
                indicatorPaint.color = Color.rgb(139, 92, 246)
                canvas.drawCircle(dp(27).toFloat(), dp(27).toFloat(), dp(5).toFloat(), indicatorPaint)
                indicatorPaint.color = Color.WHITE
                indicatorPaint.textSize = dp(12).toFloat()
                canvas.drawText("swizy", dp(39).toFloat(), dp(31).toFloat(), indicatorPaint)
            }
            if (resizeMode) {
                val activeIndex = resizingAreaIndex
                val activePreview = resizingPreview
                editableDisplay.forEachIndexed { index, displayedArea ->
                    val handleArea = if (index == activeIndex && activePreview != null) {
                        manualDisplayRect(activePreview)
                    } else {
                        displayedArea
                    }
                    val handle = dp(18).toFloat()
                    canvas.drawRoundRect(
                        handleArea.right - handle - dx,
                        handleArea.bottom - handle - dy,
                        handleArea.right.toFloat() - dx,
                        handleArea.bottom.toFloat() - dy,
                        dp(4).toFloat(),
                        dp(4).toFloat(),
                        resizeHandlePaint
                    )
                }
            }
            if (selection) {
                val start = selectionStart
                val end = selectionEnd
                if (start != null && end != null) {
                    val localDx = dx.toFloat()
                    val localDy = dy.toFloat()
                    selectionRect.set(
                        minOf(start.first, end.first) - localDx,
                        minOf(start.second, end.second) - localDy,
                        maxOf(start.first, end.first) - localDx,
                        maxOf(start.second, end.second) - localDy
                    )
                    canvas.drawRect(selectionRect, guidePaint)
                }
                canvas.drawText(menuLabel("Drag over the area to hide"), dp(16).toFloat(), dp(48).toFloat(), textPaint)
            }
            if (moveMode) {
                canvas.drawText(menuLabel("Drag a black box to move it"), dp(16).toFloat(), dp(48).toFloat(), textPaint)
            }
            if (resizeMode) {
                canvas.drawText(
                    menuLabel("Drag the lower-right corner to resize"),
                    dp(16).toFloat(), dp(48).toFloat(), textPaint
                )
            }
        }
    }

    private inner class ControlView(c: Context) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val icon get() = controlIcon
        private var menu = false
        private var pressedMenuIndex = -1
        private var dragging = false
        private var menuOriginX = 0
        private var menuOriginY = 0
        private var touchStartX = 0f
        private var touchStartY = 0f
        private var controlStartX = 0
        private var controlStartY = 0
        private var pendingDragX = 0
        private var pendingDragY = 0
        private var dragFrameScheduled = false
        private var exportTreeLongPressTriggered = false
        private val exportTreeLongPress = Runnable {
            if (!menu && !dragging && isAttachedToWindow) {
                exportTreeLongPressTriggered = true
                val output = this@AvatarService.exportAccessibilityTree()
                val message = when {
                    output != null -> "Structure saved"
                    lastExportWasUnsupported -> "Unsupported app"
                    else -> "Could not capture structure"
                }
                Toast.makeText(this@AvatarService, menuLabel(message), Toast.LENGTH_LONG).show()
            }
        }
        private val dragFrame = Runnable {
            dragFrameScheduled = false
            if (!dragging || menu || !isAttachedToWindow) return@Runnable
            val lp = layoutParams as? WindowManager.LayoutParams ?: return@Runnable
            lp.x = pendingDragX
            lp.y = pendingDragY
            runCatching { wm.updateViewLayout(this, lp) }
                .onFailure { Log.w(TAG, "Could not update floating control position", it) }
        }
        private val fade = Runnable { dock() }

        /** Coalesce touch events to one WindowManager update per display frame. */
        private fun queueDragPosition(x: Int, y: Int) {
            pendingDragX = x
            pendingDragY = y
            if (!dragFrameScheduled) {
                dragFrameScheduled = true
                postOnAnimation(dragFrame)
            }
        }

        /** Apply the last finger position before ending or cancelling a drag. */
        private fun flushDragPosition() {
            removeCallbacks(dragFrame)
            dragFrameScheduled = false
            if (!dragging || menu || !isAttachedToWindow) return
            val lp = layoutParams as? WindowManager.LayoutParams ?: return
            lp.x = pendingDragX
            lp.y = pendingDragY
            runCatching { wm.updateViewLayout(this, lp) }
                .onFailure { Log.w(TAG, "Could not finish floating control drag", it) }
        }

        init {
            alpha = idleAlpha()
            postDelayed(fade, 900)
        }

        fun refreshOpacity() {
            if (!menu) alpha = idleAlpha()
            invalidate()
        }

        private fun idleAlpha() = Prefs.controlOpacity(this@AvatarService) / 100f

        private fun wake() {
            removeCallbacks(fade)
            animate().cancel()
            translationX = 0f
            translationY = 0f
            animate().alpha(1f).setDuration(120).start()
            postDelayed(fade, 2200)
        }

        private fun dock() {
            if (menu || dragging || !isAttachedToWindow) return
            val lp = layoutParams as? WindowManager.LayoutParams ?: return

            // This overlay uses TOP|START gravity, so lp.x/lp.y are already the
            // screen-relative coordinates used by dragging and by the saved position.
            // Project onto each edge while preserving the other coordinate.
            val maxX = (resources.displayMetrics.widthPixels - lp.width).coerceAtLeast(0)
            val maxY = (resources.displayMetrics.heightPixels - lp.height).coerceAtLeast(0)
            val currentX = lp.x.coerceIn(0, maxX)
            val currentY = lp.y.coerceIn(0, maxY)
            val candidates = listOf(
                0 to currentY,
                maxX to currentY,
                currentX to 0,
                currentX to maxY
            )
            val target = candidates.minByOrNull { (x, y) ->
                val dx = (x - currentX).toDouble()
                val dy = (y - currentY).toDouble()
                dx * dx + dy * dy
            } ?: return
            val targetX = target.first
            val targetY = target.second
            val deltaX = targetX - lp.x
            val deltaY = targetY - lp.y

            // If already on an edge, don't animate or drift.
            if (deltaX == 0 && deltaY == 0) {
                alpha = idleAlpha()
                return
            }

            animate().cancel()
            animate()
                .translationX(deltaX.toFloat())
                .translationY(deltaY.toFloat())
                .alpha(idleAlpha())
                .setDuration(240)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction {
                    if (!isAttachedToWindow || menu || dragging) return@withEndAction
                    // Commit the animated offset to the actual overlay window position.
                    lp.x = targetX
                    lp.y = targetY
                    translationX = 0f
                    translationY = 0f
                    runCatching { wm.updateViewLayout(this, lp) }
                    getSharedPreferences("avb", Context.MODE_PRIVATE).edit()
                        .putInt("control_x_${this@AvatarService.orientationKey()}", lp.x)
                        .putInt("control_y_${this@AvatarService.orientationKey()}", lp.y)
                        .apply()
                }
                .start()
        }

        override fun onDraw(canvas: Canvas) {
            val ballX = if (menu) (width - dp(29)).toFloat() else width / 2f
            val ballY = height / 2f
            if (menu) {
                val panelRight = (width - dp(58)).toFloat()
                val panelRect = RectF(0f, 0f, panelRight, height.toFloat())
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(29, 23, 43)
                canvas.drawRoundRect(panelRect, dp(16).toFloat(), dp(16).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1).toFloat()
                paint.color = Color.rgb(105, 79, 151)
                canvas.drawRoundRect(
                    RectF(dp(1).toFloat(), dp(1).toFloat(), panelRight - dp(1), height - dp(1).toFloat()),
                    dp(16).toFloat(), dp(16).toFloat(), paint
                )
                paint.style = Paint.Style.FILL

                // A branded first row: the same transparent mascot sits on a plum surface.
                paint.color = if (pressedMenuIndex == 0) Color.rgb(82, 58, 124)
                    else Color.rgb(62, 43, 94)
                canvas.drawRoundRect(
                    RectF(dp(7).toFloat(), dp(6).toFloat(), panelRight - dp(7), dp(52).toFloat()),
                    dp(12).toFloat(), dp(12).toFloat(), paint
                )
                val menuIcon = icon
                if (menuIcon != null) {
                    canvas.drawBitmap(
                        menuIcon, null,
                        RectF(dp(13).toFloat(), dp(12).toFloat(), dp(43).toFloat(), dp(42).toFloat()),
                        paint
                    )
                }
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.LEFT
                paint.typeface = android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.BOLD
                )
                paint.textSize = dp(13).toFloat()
                canvas.drawText(menuLabel("Add hidden area"), dp(51).toFloat(), dp(33).toFloat(), paint)

                val hasProfile = Prefs.hasProfileForPackage(this@AvatarService, activePackage)
                val rows = buildList {
                    add("Temporary reveal")
                    if (profileCreationId != null) {
                        add("Save profile")
                        add("Cancel profile")
                    } else {
                        add(if (hasProfile) "Edit profile" else "Add profile")
                    }
                    add("Remove last added area")
                    add("Remove all black boxes")
                    add(if (Prefs.manualHideVisible(this@AvatarService)) "Hide all black boxes" else "Show all black boxes")
                    add("Move black boxes")
                    add("Resize black boxes")
                    add("Close")
                }
                val rowTop = dp(58)
                val rowHeight = dp(44)
                rows.forEachIndexed { index, label ->
                    val top = rowTop + index * rowHeight
                    val bottom = top + rowHeight - dp(2)
                    if (pressedMenuIndex == index + 1) {
                        paint.color = Color.rgb(68, 49, 101)
                        canvas.drawRoundRect(
                            RectF(dp(7).toFloat(), top.toFloat(), panelRight - dp(7), bottom.toFloat()),
                            dp(9).toFloat(), dp(9).toFloat(), paint
                        )
                    }
                    paint.color = if (index == rows.lastIndex) Color.rgb(213, 190, 255)
                        else Color.rgb(238, 233, 247)
                    paint.textSize = dp(12).toFloat()
                    paint.typeface = android.graphics.Typeface.create(
                        "sans-serif", android.graphics.Typeface.NORMAL
                    )
                    canvas.drawText(menuLabel(label), dp(16).toFloat(), (top + dp(27)).toFloat(), paint)
                    if (index < rows.lastIndex) {
                        paint.color = Color.argb(55, 190, 170, 225)
                        canvas.drawLine(
                            dp(14).toFloat(), bottom.toFloat(),
                            panelRight - dp(14), bottom.toFloat(), paint
                        )
                    }
                }
            }

            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(139, 92, 246)
            canvas.drawCircle(ballX, ballY, dp(27).toFloat(), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            paint.color = Color.rgb(205, 183, 255)
            canvas.drawCircle(ballX, ballY, dp(27).toFloat(), paint)
            paint.style = Paint.Style.FILL
            val ballIcon = icon
            if (ballIcon != null) {
                canvas.drawBitmap(
                    ballIcon, null,
                    RectF(ballX - dp(16), ballY - dp(16), ballX + dp(16), ballY + dp(16)),
                    paint
                )
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && menu) {
                if (temporaryRevealActive) endTemporaryReveal()
                pressedMenuIndex = -1
                collapseMenu()
                wake()
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (menu && event.x < width - dp(58)) {
                        pressedMenuIndex = ((event.y - dp(58)) / dp(44)).toInt() + 1
                        if (event.y < dp(58)) pressedMenuIndex = 0
                        if (event.y in dp(58).toFloat()..dp(102).toFloat()) {
                            beginTemporaryReveal()
                        }
                        invalidate()
                    }
                    wake()
                    animate().cancel()
                    translationX = 0f
                    translationY = 0f
                    alpha = 1f
                    removeCallbacks(fade)
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    val start = layoutParams as WindowManager.LayoutParams
                    controlStartX = start.x
                    controlStartY = start.y
                    removeCallbacks(dragFrame)
                    dragFrameScheduled = false
                    pendingDragX = start.x
                    pendingDragY = start.y
                    dragging = false
                    exportTreeLongPressTriggered = false
                    removeCallbacks(exportTreeLongPress)
                    if (!menu) postDelayed(exportTreeLongPress, 700)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (exportTreeLongPressTriggered && !menu) return true
                    if (!menu) {
                        val totalDx = event.rawX - touchStartX
                        val totalDy = event.rawY - touchStartY
                        if (kotlin.math.hypot(totalDx.toDouble(), totalDy.toDouble()) > dp(4)) {
                            removeCallbacks(exportTreeLongPress)
                            if (!dragging) showCloseTarget()
                            dragging = true
                        }
                        if (dragging) {
                            val targetX = (controlStartX + totalDx).toInt().coerceIn(
                                0, (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                            )
                            val targetY = (controlStartY + totalDy).toInt().coerceIn(
                                0, (resources.displayMetrics.heightPixels - height).coerceAtLeast(0)
                            )
                            queueDragPosition(targetX, targetY)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(exportTreeLongPress)
                    if (exportTreeLongPressTriggered) {
                        exportTreeLongPressTriggered = false
                        return true
                    }
                    if (dragging && !menu) {
                        pendingDragX = (controlStartX + event.rawX - touchStartX).toInt().coerceIn(
                            0, (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                        )
                        pendingDragY = (controlStartY + event.rawY - touchStartY).toInt().coerceIn(
                            0, (resources.displayMetrics.heightPixels - height).coerceAtLeast(0)
                        )
                        flushDragPosition()
                        val lp = layoutParams as WindowManager.LayoutParams
                        dragging = false
                        hideCloseTarget()
                        if (isOverCloseTarget(event.rawY)) {
                            closeManualSession()
                            return true
                        }
                        getSharedPreferences("avb", Context.MODE_PRIVATE).edit()
                            .putInt("control_x_${this@AvatarService.orientationKey()}", lp.x)
                            .putInt("control_y_${this@AvatarService.orientationKey()}", lp.y)
                            .apply()
                        // A manual release is a true stop: keep the exact dropped position.
                        // The delayed idle action may dock the ball later when it needs to hide.
                        animate().cancel()
                        translationX = 0f
                        translationY = 0f
                        postDelayed(fade, 2200)
                    } else if (!menu) {
                        if (doScan()) {
                            Toast.makeText(
                                this@AvatarService,
                                menuLabel("Scan completed"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        menu = true
                        val lp = layoutParams as WindowManager.LayoutParams
                        menuOriginX = lp.x
                        menuOriginY = lp.y
                        lp.width = dp(250)
                        lp.height = dp(58 + (if (profileCreationId != null) 9 else 8) * 44)
                        lp.x = (lp.x - dp(192)).coerceAtLeast(0)
                        lp.y = (menuOriginY - (lp.height - dp(58)) / 2).coerceIn(
                            0, (resources.displayMetrics.heightPixels - lp.height).coerceAtLeast(0)
                        )
                        translationX = 0f
                        lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        wm.updateViewLayout(this, lp)
                        isFocusableInTouchMode = true
                        requestFocus()
                        invalidate()
                    } else {
                        if (temporaryRevealActive) {
                            endTemporaryReveal()
                            pressedMenuIndex = -1
                            collapseMenu()
                            wake()
                            return true
                        }
                        if (event.x >= width - dp(58)) {
                            collapseMenu()
                            wake()
                            return true
                        }
                        val y = event.y
                        pressedMenuIndex = -1
                        when {
                            y < dp(58) -> beginManualHideSelection()
                            y < dp(102) -> Unit
                            y < dp(146) -> {
                                if (profileCreationId != null) saveProfileCreation()
                                else beginProfileCreation()
                            }
                            profileCreationId != null && y < dp(190) -> cancelProfileCreation().also { doScan() }
                            y < dp(if (profileCreationId != null) 234 else 190) -> removeLastManualArea()
                            y < dp(if (profileCreationId != null) 278 else 234) -> removeAllManualAreas()
                            y < dp(if (profileCreationId != null) 322 else 278) -> toggleManualAreas()
                            y < dp(if (profileCreationId != null) 366 else 322) -> beginManualAreaMove()
                            y < dp(if (profileCreationId != null) 410 else 366) -> beginManualAreaResize()
                            else -> closeManualSession()
                        }
                        if (control === this && manualSessionActive) {
                            collapseMenu()
                        }
                        if (control === this) wake()
                    }

                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(exportTreeLongPress)
                    exportTreeLongPressTriggered = false
                    if (temporaryRevealActive) endTemporaryReveal()
                    pressedMenuIndex = -1
                    if (dragging) {
                        flushDragPosition()
                        hideCloseTarget()
                    }
                    dragging = false
                    invalidate()
                    if (control === this) postDelayed(fade, 900)
                    return true
                }
            }
            return true
        }

        private fun collapseMenu() {
            menu = false
            val lp = layoutParams as WindowManager.LayoutParams
            lp.width = dp(58)
            lp.height = dp(58)
            lp.x = menuOriginX.coerceIn(0, (resources.displayMetrics.widthPixels - dp(58)).coerceAtLeast(0))
            lp.y = menuOriginY.coerceIn(0, (resources.displayMetrics.heightPixels - dp(58)).coerceAtLeast(0))
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            translationX = 0f
            wm.updateViewLayout(this, lp)
            clearFocus()
            invalidate()
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(exportTreeLongPress)
            removeCallbacks(dragFrame)
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (menu && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    collapseMenu()
                    wake()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        private fun purple() = Color.rgb(139, 92, 246)
    }
}
