package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanThrottleTest {

    /** Tiny event loop: feeds events, runs the scan the throttle asked for when its time comes. */
    private class Sim(private val gapFor: (String) -> Long, private val cost: Long = 0L) {
        val throttle = ScanThrottle()
        val scanTimes = ArrayList<Long>()
        private var scheduledFor = Long.MAX_VALUE

        fun event(now: Long, kind: String) {
            runDue(now)
            throttle.request(now, gapFor(kind))?.let { scheduledFor = it }   // replaces any later pending scan
            runDue(now)
        }

        fun runDue(now: Long) {
            while (scheduledFor <= now) {
                val at = scheduledFor
                scheduledFor = Long.MAX_VALUE
                throttle.onScanStarted(at)
                scanTimes += at
                throttle.onScanFinished(cost)
            }
        }

        fun finish(until: Long) { runDue(until) }
    }

    @Test
    fun firstEventAfterQuietScansImmediately() {
        val t = ScanThrottle()
        assertEquals(1_000L, t.request(1_000L, 100L))
    }

    @Test
    fun eventsDuringTheGapCoalesceIntoOneTrailingScan() {
        val t = ScanThrottle()
        t.onScanStarted(1_000L)
        assertEquals(1_100L, t.request(1_020L, 100L))   // trailing scan at end of gap
        assertNull(t.request(1_050L, 100L))             // already covered
        assertNull(t.request(1_090L, 100L))             // still covered, never pushed back
    }

    @Test
    fun aQueuedScanIsNeverStarvedByContinuousEvents() {
        // scroll events every 50 ms for 3 s (what notificationTimeout=50 produces during a fling)
        val sim = Sim({ 100L })
        for (i in 0 until 60) sim.event(i * 50L, "scroll")
        sim.finish(3_500L)
        val duringScroll = sim.scanTimes.count { it <= 2_950L }
        assertTrue("expected a scan about every 100 ms, got $duringScroll", duringScroll >= 28)
        val gaps = sim.scanTimes.zipWithNext { a, b -> b - a }
        assertTrue("longest gap was ${gaps.max()}", gaps.max() <= 100L)
    }

    @Test
    fun theLastEventAlwaysGetsATrailingScan() {
        val sim = Sim({ 100L })
        sim.event(0L, "scroll")
        sim.event(30L, "scroll")
        sim.event(60L, "scroll")        // last event, inside the gap
        sim.finish(1_000L)
        assertEquals(listOf(0L, 100L), sim.scanTimes)
    }

    @Test
    fun anUrgentRequestOvertakesALaterQueuedScan() {
        val t = ScanThrottle()
        t.onScanStarted(1_000L)
        assertEquals(1_150L, t.request(1_010L, 150L))   // queued for 1150
        assertEquals(1_020L, t.request(1_020L, 0L))     // window change: run now, earlier than queued
    }

    @Test
    fun gapGrowsToTwiceTheLastScanCost() {
        val t = ScanThrottle()
        t.onScanStarted(1_000L)
        t.onScanFinished(80L)
        assertEquals(1_160L, t.request(1_010L, 100L))   // 2 x 80 ms beats the 100 ms minimum
    }

    @Test
    fun costBasedGapIsCapped() {
        val t = ScanThrottle()
        t.onScanStarted(0L)
        t.onScanFinished(5_000L)
        assertEquals(400L, t.request(1L, 100L))
    }

    @Test
    fun urgentRequestsIgnoreTheCostBasedGap() {
        val t = ScanThrottle()
        t.onScanStarted(1_000L)
        t.onScanFinished(300L)
        assertEquals(1_001L, t.request(1_001L, 0L))
    }

    @Test
    fun startingAScanClearsTheQueueMarker() {
        val t = ScanThrottle()
        t.onScanStarted(0L)
        assertEquals(100L, t.request(10L, 100L))
        t.onScanStarted(100L)
        assertEquals(200L, t.request(110L, 100L))       // not suppressed by the finished one
    }

    @Test
    fun cancelAllowsRescheduling() {
        val t = ScanThrottle()
        t.onScanStarted(0L)
        assertEquals(100L, t.request(10L, 100L))
        t.cancel()
        assertEquals(100L, t.request(20L, 100L))
    }

    @Test
    fun sinceLastScanReportsElapsedTime() {
        val t = ScanThrottle()
        assertEquals(Long.MAX_VALUE, t.sinceLastScan(5_000L))
        t.onScanStarted(1_000L)
        assertEquals(250L, t.sinceLastScan(1_250L))
    }
}
