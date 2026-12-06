package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class PrayerRepositoryTest {
    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val body: String = ""
    ) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() {}
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
    }

    @Test
    fun dailyParsesPrayerTimingsAndDisconnects() {
        lateinit var connection: FakeConnection
        val repository = PrayerRepository(openConnection = { url ->
            connection = FakeConnection(
                url, 200,
                """{"data":{"timings":{"Fajr":"04:12 (EET)","Dhuhr":"11:50"}}}"""
            )
            connection
        })

        val result = repository.daily("06-12-2026", 30.04, 31.23, 5, 0)

        assertTrue(result is FetchResult.Ok)
        assertEquals("04:12 (EET)", (result as FetchResult.Ok).value.getString("Fajr"))
        assertTrue(connection.disconnected)
        assertTrue(connection.url.toString().contains("latitude=30.04"))
    }

    @Test
    fun monthlyParsesCalendarArray() {
        val repository = PrayerRepository(openConnection = { url ->
            FakeConnection(url, 200, """{"data":[{"date":{"gregorian":{"date":"06-12-2026"}}}]}""")
        })

        val result = repository.monthly("2026", "12", 30.04, 31.23, 5, 0)

        assertTrue(result is FetchResult.Ok)
        assertEquals(1, (result as FetchResult.Ok).value.length())
    }

    @Test
    fun httpErrorsAreTypedAnd429IsBackedOff() {
        var requests = 0
        var now = 1_000L
        val repository = PrayerRepository(
            openConnection = { url ->
                requests++
                FakeConnection(url, 429)
            },
            nowMillis = { now }
        )

        assertEquals(FetchResult.HttpError(429), repository.daily("06-12-2026", 30.0, 31.0, 5, 0))
        assertEquals(FetchResult.HttpError(429), repository.daily("06-12-2026", 30.0, 31.0, 5, 0))
        assertEquals(1, requests)

        now += 60_001L
        assertEquals(FetchResult.HttpError(429), repository.daily("06-12-2026", 30.0, 31.0, 5, 0))
        assertEquals(2, requests)
    }

    @Test
    fun malformedPayloadReturnsBadPayload() {
        val repository = PrayerRepository(openConnection = { url -> FakeConnection(url, 200, "not-json") })

        assertEquals(FetchResult.BadPayload, repository.daily("06-12-2026", 30.0, 31.0, 5, 0))
    }

    @Test
    fun connectionFailureReturnsNetworkError() {
        val repository = PrayerRepository(openConnection = { throw IOException("offline") })

        assertTrue(repository.daily("06-12-2026", 30.0, 31.0, 5, 0) is FetchResult.NetworkError)
    }
}
