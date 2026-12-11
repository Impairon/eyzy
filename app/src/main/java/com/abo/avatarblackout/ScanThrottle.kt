package com.abo.avatarblackout

/**
 * Decides when the next accessibility scan may run. It contains no Android types and takes the
 * clock as a parameter, so it is unit-tested on the plain JVM.
 *
 * Why this exists: the service used to *debounce* (cancel the queued scan on every event and wait
 * again). Scroll events arrive about every 50 ms (the service's notificationTimeout) while the
 * debounce delay was 65 ms, so during a continuous scroll every event cancelled the scan before it
 * could run and the masks only updated once scrolling stopped. This class *throttles* instead:
 *
 *  - the first event after a quiet period scans immediately (leading edge);
 *  - events during the minimum gap coalesce into ONE scan at the end of the gap (trailing edge);
 *  - a queued scan is never cancelled by a later event, so continuous events cannot starve it;
 *  - the gap grows to twice the previous scan's cost, so a slow scan cannot hog the main thread.
 */
internal class ScanThrottle {
    private var lastStartAt = NEVER
    private var pendingAt = NONE
    private var lastCostMs = 0L

    /**
     * Registers a scan request at time [now] (ms, any monotonic clock). Returns the time at which
     * the caller must (re)schedule the scan, or null when a scan queued for the same time or
     * earlier already covers this request.
     */
    fun request(now: Long, minGapMs: Long): Long? {
        val gap = if (minGapMs <= 0L) 0L else maxOf(minGapMs, (lastCostMs * 2).coerceAtMost(MAX_COST_GAP_MS))
        val earliest = if (lastStartAt == NEVER) now else lastStartAt + gap
        val due = maxOf(now, earliest)
        if (pendingAt != NONE && pendingAt <= due) return null
        pendingAt = due
        return due
    }

    /** Call when a scan begins, whether it was queued or started directly. Clears the queue marker. */
    fun onScanStarted(now: Long) {
        lastStartAt = now
        pendingAt = NONE
    }

    /** Call when a scan ends, with how long it took. */
    fun onScanFinished(costMs: Long) {
        lastCostMs = costMs.coerceAtLeast(0L)
    }

    /** Forget the queued scan (the caller must also remove the posted runnable). */
    fun cancel() {
        pendingAt = NONE
    }

    /** Milliseconds since the last scan started, or Long.MAX_VALUE if none has run yet. */
    fun sinceLastScan(now: Long): Long = if (lastStartAt == NEVER) Long.MAX_VALUE else now - lastStartAt

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val NONE = Long.MAX_VALUE
        const val MAX_COST_GAP_MS = 400L
    }
}
