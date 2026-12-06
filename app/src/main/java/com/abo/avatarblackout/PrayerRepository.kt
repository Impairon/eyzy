package com.abo.avatarblackout

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

sealed interface FetchResult<out T> {
    data class Ok<T>(val value: T) : FetchResult<T>
    data class HttpError(val code: Int) : FetchResult<Nothing>
    data class NetworkError(val cause: Throwable) : FetchResult<Nothing>
    data object BadPayload : FetchResult<Nothing>
}

/** Owns prayer API URL construction, HTTP lifecycle, response parsing and rate-limit backoff. */
class PrayerRepository(
    private val openConnection: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private var rateLimitUntilMillis = 0L
    private var rateLimitBackoffMillis = INITIAL_BACKOFF_MS

    @Synchronized
    fun daily(date: String, latitude: Double, longitude: Double, method: Int, school: Int): FetchResult<JSONObject> {
        val url = URL(
            "https://api.aladhan.com/v1/timings/$date?latitude=${encode(latitude)}" +
                "&longitude=${encode(longitude)}&method=$method&school=$school"
        )
        return request(url) { body ->
            JSONObject(body).getJSONObject("data").getJSONObject("timings")
        }
    }

    @Synchronized
    fun monthly(year: String, month: String, latitude: Double, longitude: Double, method: Int, school: Int): FetchResult<JSONArray> {
        val url = URL(
            "https://api.aladhan.com/v1/calendar/$year/$month?latitude=${encode(latitude)}" +
                "&longitude=${encode(longitude)}&method=$method&school=$school"
        )
        return request(url) { body -> JSONObject(body).getJSONArray("data") }
    }

    private fun <T> request(url: URL, parse: (String) -> T): FetchResult<T> {
        if (nowMillis() < rateLimitUntilMillis) return FetchResult.HttpError(429)
        var connection: HttpURLConnection? = null
        return try {
            connection = openConnection(url)
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = "GET"
            val code = connection.responseCode
            if (code !in 200..299) {
                if (code == 429) {
                    rateLimitUntilMillis = nowMillis() + rateLimitBackoffMillis
                    rateLimitBackoffMillis = (rateLimitBackoffMillis * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
                return FetchResult.HttpError(code)
            }
            val body = BufferedReader(InputStreamReader(connection.inputStream)).use { it.readText() }
            val value = runCatching { parse(body) }.getOrElse { return FetchResult.BadPayload }
            rateLimitUntilMillis = 0L
            rateLimitBackoffMillis = INITIAL_BACKOFF_MS
            FetchResult.Ok(value)
        } catch (error: IOException) {
            FetchResult.NetworkError(error)
        } catch (error: Exception) {
            FetchResult.NetworkError(error)
        } finally {
            connection?.disconnect()
        }
    }

    private fun encode(value: Double): String =
        URLEncoder.encode(String.format(Locale.US, "%.2f", value), "UTF-8")

    private companion object {
        const val TIMEOUT_MS = 12_000
        const val INITIAL_BACKOFF_MS = 60_000L
        const val MAX_BACKOFF_MS = 30 * 60_000L
    }
}
