package com.abo.avatarblackout

import android.os.SystemClock
import android.util.Log

/**
 * Debug-only scan telemetry. All calls are made from the accessibility service main thread.
 * It records timing and event types only; it never reads or stores accessibility content.
 */
internal object ScanStats {
    private const val TAG = "SwizyPerf"
    private const val REPORT_INTERVAL_MS = 5_000L
    private val durationsNs = LongArray(256)
    private var durationCount = 0
    private var durationWriteIndex = 0
    private var events = 0
    private var scans = 0
    private var nodesLast = 0
    private val eventTypes = sortedMapOf<Int, Int>()
    private var windowStart = SystemClock.elapsedRealtime()

    @Synchronized
    fun onEvent(type: Int) {
        events++
        eventTypes[type] = (eventTypes[type] ?: 0) + 1
        reportIfDue()
    }

    @Synchronized
    fun onScan(durationNs: Long, nodes: Int) {
        scans++
        nodesLast = nodes
        durationsNs[durationWriteIndex] = durationNs
        durationWriteIndex = (durationWriteIndex + 1) % durationsNs.size
        durationCount = (durationCount + 1).coerceAtMost(durationsNs.size)
        reportIfDue()
    }

    private fun reportIfDue() {
        val now = SystemClock.elapsedRealtime()
        if (now - windowStart < REPORT_INTERVAL_MS) return

        val sorted = durationsNs.copyOf(durationCount).also { it.sort() }
        val timing = if (sorted.isEmpty()) {
            "p50=n/a p95=n/a max=n/a"
        } else {
            val p50 = sorted[sorted.size / 2] / 1_000_000.0
            val p95 = sorted[((sorted.size * 95) / 100).coerceAtMost(sorted.lastIndex)] / 1_000_000.0
            val max = sorted.last() / 1_000_000.0
            "p50=${"%.2f".format(java.util.Locale.US, p50)}ms " +
                "p95=${"%.2f".format(java.util.Locale.US, p95)}ms " +
                "max=${"%.2f".format(java.util.Locale.US, max)}ms"
        }
        val byType = eventTypes.entries.joinToString(prefix = "{", postfix = "}") {
            "${it.key}=${it.value}"
        }
        Log.i(TAG, "5s: events=$events scans=$scans nodes=$nodesLast $timing byType=$byType")

        events = 0
        scans = 0
        nodesLast = 0
        eventTypes.clear()
        durationCount = 0
        durationWriteIndex = 0
        windowStart = now
    }
}
