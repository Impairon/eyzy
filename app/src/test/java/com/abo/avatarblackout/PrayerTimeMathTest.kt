package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class PrayerTimeMathTest {
    @Test fun returnsNextUpcomingPrayer() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 2, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val result = PrayerTimeMath.nextPrayer(now, mapOf("Fajr" to "05:00", "Dhuhr" to "12:15", "Asr" to "15:30"))
        assertEquals("Dhuhr", result?.first)
        assertEquals(now + 2 * 60 * 60 * 1000 + 15 * 60 * 1000, result?.second)
    }

    @Test fun travelRefreshRequiresARealCityScaleMove() {
        assertEquals(false, PrayerTimeMath.shouldRefreshAfterTravel(19_999f))
        assertEquals(true, PrayerTimeMath.shouldRefreshAfterTravel(20_000f))
        assertEquals(false, PrayerTimeMath.shouldRefreshAfterTravel(Float.NaN))
        assertEquals(false, PrayerTimeMath.shouldRefreshAfterTravel(Float.POSITIVE_INFINITY))
    }

    @Test fun rollsOverToTomorrowFajrAfterIsha() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 2, 23, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val result = PrayerTimeMath.nextPrayer(now, mapOf("Fajr" to "05:10", "Dhuhr" to "12:00"))
        assertEquals("Fajr", result?.first)
        val expected = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 5); set(Calendar.MINUTE, 10); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        assertEquals(expected, result?.second)
    }
}
