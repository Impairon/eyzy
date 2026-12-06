package com.abo.avatarblackout

import android.app.Application
import java.io.File
import java.io.RandomAccessFile
import java.util.Date

/**
 * Installs crash logging before any Activity or AccessibilityService is created.
 * The local log is deliberately bounded and is never uploaded automatically.
 */
class AvatarBlackoutApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { appendCrashLog(thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun appendCrashLog(threadName: String, error: Throwable) {
        val file = File(filesDir, CRASH_LOG_NAME)
        val entry = "${Date()} $threadName\n${error.stackTraceToString()}\n"
            .toByteArray(Charsets.UTF_8)
        synchronized(CRASH_LOG_LOCK) {
            file.parentFile?.mkdirs()
            file.appendBytes(entry)
            if (file.length() > MAX_LOG_BYTES) {
                val keepBytes = minOf(file.length(), KEEP_LOG_BYTES).toInt()
                val tail = ByteArray(keepBytes)
                RandomAccessFile(file, "r").use { input ->
                    input.seek(file.length() - keepBytes)
                    input.readFully(tail)
                }
                val firstLineEnd = tail.indexOf('\n'.code.toByte())
                val start = if (firstLineEnd >= 0) firstLineEnd + 1 else tail.size
                file.writeBytes("[older crash entries trimmed]\n".toByteArray(Charsets.UTF_8))
                file.appendBytes(tail.copyOfRange(start, tail.size))
            }
        }
    }

    private companion object {
        const val CRASH_LOG_NAME = "swizy-crash.log"
        const val MAX_LOG_BYTES = 64L * 1024L
        const val KEEP_LOG_BYTES = 32L * 1024L
        val CRASH_LOG_LOCK = Any()
    }
}
