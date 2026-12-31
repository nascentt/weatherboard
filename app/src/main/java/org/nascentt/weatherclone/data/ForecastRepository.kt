package org.nascentt.weatherclone.data

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class ForecastRepository(context: Context) {
    private val cache = context.getSharedPreferences("forecast_cache", Context.MODE_PRIVATE)

    fun load(provider: ForecastProvider, place: WeatherPlace): ForecastSnapshot {
        val coordKey = String.format(Locale.US, "%.3f_%.3f", place.latitude, place.longitude)
        val key = "${provider.source.id}_$coordKey"
        val raw = cache.getString("$key.json", null)
        val savedAt = cache.getLong("$key.saved", 0L)
        val age = System.currentTimeMillis() - savedAt
        if (raw != null && savedAt > 0L && age in 0 until provider.source.cacheMillis) {
            return provider.parse(raw, place, savedAt).copy(fromCache = true)
        }
        return try {
            val body = provider.fetch(place)
            val fetchedAt = System.currentTimeMillis()
            cache.edit().putString("$key.json", body).putLong("$key.saved", fetchedAt).apply()
            provider.parse(body, place, fetchedAt)
        } catch (error: Exception) {
            if (raw != null && savedAt > 0L) {
                provider.parse(raw, place, savedAt).copy(fromCache = true, staleCache = true)
            } else {
                throw error
            }
        }
    }

    fun searchLocations(query: String): List<WeatherPlace> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=8&language=en&format=json"
        val results = JSONObject(HttpJson.get(url)).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name").trim()
            if (name.isBlank() || !item.has("latitude") || !item.has("longitude")) return@mapNotNull null
            WeatherPlace(
                name = name,
                region = item.optString("admin1"),
                country = item.optString("country"),
                latitude = item.getDouble("latitude"),
                longitude = item.getDouble("longitude"),
                timezone = item.optString("timezone", "UTC").ifBlank { "UTC" }
            )
        }
    }
}

internal object HttpJson {
    fun get(
        url: String,
        userAgent: String = "Weatherboard/1.0.0 (Android; package=org.nascentt.weatherclone)",
        accept: String = "application/json"
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 25_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", userAgent)
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IOException("Weather service returned HTTP $status")
            return body
        } finally {
            connection.disconnect()
        }
    }
}
