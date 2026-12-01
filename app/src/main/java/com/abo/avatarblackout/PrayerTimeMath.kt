package com.abo.avatarblackout

import java.util.Calendar

/** Pure countdown calculation using raw 24-hour timetable values. */
internal object PrayerTimeMath {
    const val TRAVEL_REFRESH_DISTANCE_METERS = 20_000f
    private val order = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")

    fun shouldRefreshAfterTravel(distanceMeters: Float): Boolean =
        distanceMeters.isFinite() && distanceMeters >= TRAVEL_REFRESH_DISTANCE_METERS

    private fun timeOnDate(baseMillis: Long, raw: String, addDay: Boolean = false): Long? {
        val parts = raw.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return Calendar.getInstance().apply {
            timeInMillis = baseMillis
            if (addDay) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun nextPrayer(nowMillis: Long, times: Map<String, String>): Pair<String, Long>? {
        for (name in order) {
            val raw = times[name] ?: continue
            val candidate = timeOnDate(nowMillis, raw) ?: continue
            if (candidate > nowMillis) return name to candidate
        }
        val fajr = times["Fajr"] ?: return null
        val tomorrow = timeOnDate(nowMillis, fajr, addDay = true) ?: return null
        return "Fajr" to tomorrow
    }
}
