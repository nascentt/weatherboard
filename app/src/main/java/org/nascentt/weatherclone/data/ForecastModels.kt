package org.nascentt.weatherclone.data

import org.json.JSONArray
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Provider-independent location and forecast types; the UI never parses a provider payload. */
data class WeatherPlace(
    val name: String,
    val region: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String
) {
    val displayName: String get() = listOf(name, region, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

data class WeatherPoint(
    val timeMillis: Long,
    val temperatureC: Double,
    val weatherCode: Int,
    val precipitationProbability: Int? = null,
    val precipitationMm: Double? = null
)

data class CurrentConditions(
    val timeMillis: Long,
    val temperatureC: Double,
    val feelsLikeC: Double?,
    val humidityPercent: Int?,
    val windKmh: Double?,
    val weatherCode: Int,
    val precipitationMm: Double? = null
)

data class DailyForecast(
    val date: String,
    val lowC: Double,
    val highC: Double,
    val weatherCode: Int,
    val precipitationProbability: Int? = null
)

data class ForecastSnapshot(
    val providerId: String,
    val providerName: String,
    val place: WeatherPlace,
    val current: CurrentConditions,
    val hourly: List<WeatherPoint>,
    val daily: List<DailyForecast>,
    val fetchedAtMillis: Long,
    val fromCache: Boolean = false,
    val staleCache: Boolean = false
)

data class WeatherSource(
    val id: String,
    val name: String,
    val attribution: String,
    val attributionUrl: String,
    val coverageNote: String,
    val cacheMillis: Long
)

interface ForecastProvider {
    val source: WeatherSource
    fun requestUrl(place: WeatherPlace): String
    fun fetch(place: WeatherPlace): String = HttpJson.get(requestUrl(place))
    fun parse(json: String, place: WeatherPlace, fetchedAtMillis: Long): ForecastSnapshot
}

internal fun JSONArray.doubleOrNull(index: Int): Double? {
    if (index < 0 || index >= length() || isNull(index)) return null
    return optDouble(index).takeIf { it.isFinite() }
}

internal fun JSONArray.intOrNull(index: Int): Int? {
    if (index < 0 || index >= length() || isNull(index)) return null
    return optInt(index)
}

internal fun timestampMillis(value: String, timezone: String): Long {
    runCatching { return Instant.parse(value).toEpochMilli() }
    runCatching { return OffsetDateTime.parse(value).toInstant().toEpochMilli() }
    val zone = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneOffset.UTC)
    return LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
}

object WeatherCodes {
    fun description(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71 -> "Light snow"
        73 -> "Snow"
        75, 77 -> "Heavy snow"
        80 -> "Rain showers"
        81, 82 -> "Heavy showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Cloudy"
    }

    fun glyph(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3 -> "☁"
        45, 48 -> "〰"
        in 51..67, in 80..82 -> "☂"
        in 71..77, 85, 86 -> "❄"
        in 95..99 -> "ϟ"
        else -> "☁"
    }

    fun fromBrightSkyIcon(icon: String?): Int = when (icon?.lowercase()?.replace('_', '-') ) {
        "clear-day", "clear-night" -> 0
        "partly-cloudy-day", "partly-cloudy-night" -> 2
        "cloudy" -> 3
        "fog" -> 45
        "rain" -> 61
        "sleet" -> 66
        "snow" -> 71
        "hail" -> 96
        "thunderstorm" -> 95
        else -> 3
    }

    fun fromMetNoSymbol(symbol: String?): Int {
        val name = symbol?.substringBefore('_')?.lowercase().orEmpty()
        return when {
            name.startsWith("clearsky") -> 0
            name.startsWith("fair") -> 1
            name.startsWith("partlycloudy") -> 2
            name.startsWith("cloudy") -> 3
            name.contains("fog") -> 45
            name.contains("thunder") -> 95
            name.contains("snow") -> 73
            name.contains("sleet") -> 66
            name.contains("rain") -> if (name.contains("heavy")) 65 else 61
            else -> 3
        }
    }

    fun fromNwsForecast(summary: String?): Int {
        val text = summary?.lowercase().orEmpty()
        return when {
            "thunder" in text -> 95
            "hail" in text -> 96
            "freezing rain" in text || "ice" in text || "sleet" in text -> 66
            "snow" in text || "flurr" in text -> if ("heavy" in text) 75 else 73
            "fog" in text || "haze" in text -> 45
            "drizzle" in text -> 51
            "rain" in text || "shower" in text -> when {
                "heavy" in text -> 65
                "slight" in text || "chance" in text || "scattered" in text -> 61
                else -> 63
            }
            "overcast" in text || text == "cloudy" || "mostly cloudy" in text -> 3
            "cloud" in text || "partly sunny" in text -> 2
            "mostly sunny" in text || "partly clear" in text -> 1
            "sunny" in text || "clear" in text -> 0
            else -> 3
        }
    }
}
