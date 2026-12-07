package com.abo.avatarblackout

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import java.util.Date
import java.util.Locale
import java.text.SimpleDateFormat

/** Owns headset media-key interception and the time-announcement TTS lifecycle. */
class HeadsetTimeAnnouncer(
    private val context: Context,
    private val handler: Handler
) {
    companion object {
        private const val TAG = "Swizy"
        private const val LONG_PRESS_MS = 700L
        private const val SPEECH_TIMEOUT_MS = 20_000L
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsLocale: Locale? = null
    private var pendingText: String? = null
    private var pendingUtteranceId: String? = null
    private var activeUtteranceId: String? = null
    private var utteranceSequence = 0L
    private var speechTimeout: Runnable? = null
    private var pendingAnnouncement = false
    private var resumeAfterSpeech = false
    private var speaking = false

    private var keyDown = false
    private var keyDownTime = 0L
    private var longPressTriggered = false
    private var replayingMediaKey = false

    private val longPress = Runnable {
        if (keyDown && Prefs.headsetTime(context)) {
            longPressTriggered = true
            announceCurrentTime()
        }
    }

    fun initialize() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                Log.w(TAG, "text-to-speech failed to start: $status")
                tts = null
                ttsReady = false
                val failedId = pendingUtteranceId ?: activeUtteranceId
                pendingText = null
                pendingUtteranceId = null
                if (failedId != null) finishAnnouncement(failedId)
                return@TextToSpeech
            }

            configureSystemVoice(engine)
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            engine.setOnUtteranceProgressListener(
                object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        Log.d(TAG, "time announcement started: $utteranceId")
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        utteranceId?.let { id -> handler.post { finishAnnouncement(id) } }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        Log.w(TAG, "time announcement error $errorCode: $utteranceId")
                        utteranceId?.let { id -> handler.post { finishAnnouncement(id) } }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        utteranceId?.let { id -> handler.post { finishAnnouncement(id) } }
                    }

                    override fun onDone(utteranceId: String?) {
                        utteranceId?.let { id -> handler.post { finishAnnouncement(id) } }
                    }
                }
            )

            ttsReady = true
            val pending = pendingText
            val pendingId = pendingUtteranceId
            pendingText = null
            pendingUtteranceId = null
            if (pending != null && pendingId != null && pendingId == activeUtteranceId) {
                val result = engine.speak(pending, TextToSpeech.QUEUE_FLUSH, null, pendingId)
                if (result == TextToSpeech.ERROR) {
                    Log.w(TAG, "Android rejected the time announcement")
                    finishAnnouncement(pendingId)
                }
            }
        }
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (replayingMediaKey || !Prefs.headsetTime(context)) return false
        if (!isHeadsetKey(event.keyCode)) return false

        Log.d(
            TAG,
            "headset key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} " +
                "repeat=${event.repeatCount} device=${event.deviceId} downTime=${event.downTime}"
        )
        // Do not steal the headset button while Android is handling a call.
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && audio.mode != AudioManager.MODE_NORMAL) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // A fresh DOWN repairs a missed ACTION_UP from the previous press.
                if (!keyDown || event.repeatCount == 0) {
                    keyDown = true
                    keyDownTime = event.downTime
                    longPressTriggered = false
                    handler.removeCallbacks(longPress)
                    handler.postDelayed(longPress, LONG_PRESS_MS)
                }
                return true
            }

            KeyEvent.ACTION_UP -> {
                val matches = keyDown &&
                    (event.downTime == 0L || keyDownTime == 0L || event.downTime == keyDownTime)
                if (!matches) return true
                handler.removeCallbacks(longPress)
                val wasLongPress = longPressTriggered
                keyDown = false
                keyDownTime = 0L
                longPressTriggered = false
                if (!wasLongPress) dispatchMediaKey(event.keyCode)
                return true
            }

            else -> return true
        }
    }

    fun announceCurrentTime() {
        if (speaking) {
            pendingAnnouncement = true
            return
        }
        val locale = ttsLocale ?: Locale.getDefault()
        val pattern = if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a"
        val time = SimpleDateFormat(pattern, locale).format(Date())
        val text = if (locale.language == "en") "The time is $time" else time
        val audio = context.getSystemService(AudioManager::class.java)
        if (!resumeAfterSpeech) {
            resumeAfterSpeech = audio?.isMusicActive == true
            if (resumeAfterSpeech) dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        speaking = true
        val id = "swizy-time-${++utteranceSequence}"
        activeUtteranceId = id
        speechTimeout?.let { handler.removeCallbacks(it) }
        val timeout = Runnable { finishAnnouncement(id) }
        speechTimeout = timeout
        handler.postDelayed(timeout, SPEECH_TIMEOUT_MS)
        speak(text, id)
    }

    fun shutdown() {
        handler.removeCallbacks(longPress)
        speechTimeout?.let { handler.removeCallbacks(it) }
        speechTimeout = null
        pendingAnnouncement = false
        speaking = false
        activeUtteranceId = null
        pendingText = null
        pendingUtteranceId = null
        resumeAfterSpeech = false
        keyDown = false
        keyDownTime = 0L
        longPressTriggered = false
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
        ttsLocale = null
    }

    private fun isHeadsetKey(code: Int): Boolean =
        code == KeyEvent.KEYCODE_HEADSETHOOK ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_STOP

    private fun speak(text: String, utteranceId: String) {
        val engine = tts
        if (engine == null || !ttsReady) {
            pendingText = text
            pendingUtteranceId = utteranceId
            initialize()
            return
        }
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.ERROR) {
            Log.w(TAG, "Android rejected the time announcement")
            finishAnnouncement(utteranceId)
        }
    }

    private fun configureSystemVoice(engine: TextToSpeech) {
        val selected = engine.voice ?: engine.defaultVoice
        if (selected == null) {
            Log.w(TAG, "Android has no configured TTS voice")
            return
        }
        ttsLocale = selected.locale
        val result = engine.setLanguage(selected.locale)
        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "configured TTS language is unavailable: ${selected.locale}")
        }
        engine.voice = selected
        Log.d(TAG, "using Android configured TTS voice ${selected.name} (${selected.locale})")
    }

    private fun finishAnnouncement(utteranceId: String? = null) {
        if (utteranceId != null && utteranceId != activeUtteranceId) return
        speechTimeout?.let { handler.removeCallbacks(it) }
        speechTimeout = null
        if (!speaking) return
        speaking = false
        activeUtteranceId = null
        pendingText = null
        pendingUtteranceId = null
        if (pendingAnnouncement) {
            pendingAnnouncement = false
            // Keep media paused across a queued repeat; resume only after the final utterance.
            handler.post { announceCurrentTime() }
            return
        }
        if (resumeAfterSpeech) {
            resumeAfterSpeech = false
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        replayingMediaKey = true
        try {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } finally {
            replayingMediaKey = false
        }
    }
}
