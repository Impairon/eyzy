package com.abo.avatarblackout

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Pure countdown calculation using raw 24-hour timetable values. */
internal object PrayerTimeMath {
    private val order = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")

    fun nextPrayer(nowMillis: Long, times: Map<String, String>): Pair<String, Long>? {
        val parser = SimpleDateFormat("HH:mm", Locale.US).apply { isLenient = false }
        for (name in order) {
            val raw = times[name] ?: continue
            val parsed = runCatching { parser.parse(raw) }.getOrNull() ?: continue
            val candidate = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, parsed.hours)
                set(Calendar.MINUTE, parsed.minutes)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            if (candidate > nowMillis) return name to candidate
        }
        val fajrRaw = times["Fajr"] ?: return null
        val fajr = runCatching { parser.parse(fajrRaw) }.getOrNull() ?: return null
        val tomorrow = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, fajr.hours)
            set(Calendar.MINUTE, fajr.minutes)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return "Fajr" to tomorrow
    }
}
