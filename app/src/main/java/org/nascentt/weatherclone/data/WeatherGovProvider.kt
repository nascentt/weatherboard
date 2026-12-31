package org.nascentt.weatherclone.data

import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** U.S. National Weather Service forecast; NWS API coverage is limited to U.S. locations. */
class WeatherGovProvider : ForecastProvider {
    override val source = WeatherSource(
        id = "weather-gov",
        name = "Weather.gov · NWS",
        attribution = "Forecasts: NOAA / National Weather Service",
        attributionUrl = "https://www.weather.gov/",
        coverageNote = "United States locations only",
        cacheMillis = 60 * 60 * 1000L
    )

    override fun requestUrl(place: WeatherPlace): String = buildString {
        append("https://api.weather.gov/points/")
        append(String.format(Locale.US, "%.4f,%.4f", place.latitude, place.longitude))
    }

    override fun fetch(place: WeatherPlace): String {
        val country = place.country.trim().lowercase(Locale.ROOT)
        if (country.isNotBlank() && country !in setOf("us", "usa", "united states", "united states of america")) {
            throw IOException("Weather.gov only provides forecasts for U.S. locations.")
        }
        val userAgent = "Weatherboard/1.0.0 (Android; package=org.nascentt.weatherclone)"
        val points = JSONObject(HttpJson.get(requestUrl(place), userAgent, "application/geo+json"))
        val properties = points.optJSONObject("properties")
            ?: throw IOException("Weather.gov did not return forecast grid information for this place.")
        val hourlyUrl = properties.optString("forecastHourly")
        val dailyUrl = properties.optString("forecast")
        if (hourlyUrl.isBlank() || dailyUrl.isBlank()) {
            throw IOException("Weather.gov does not have forecast coverage for this place.")
        }
        val hourly = JSONObject(HttpJson.get(hourlyUrl, userAgent, "application/geo+json"))
        val daily = JSONObject(HttpJson.get(dailyUrl, userAgent, "application/geo+json"))
        return JSONObject().put("hourly", hourly).put("daily", daily).toString()
    }

    override fun parse(json: String, place: WeatherPlace, fetchedAtMillis: Long): ForecastSnapshot {
        val root = JSONObject(json)
        val hourlyRows = root.getJSONObject("hourly").getJSONObject("properties").getJSONArray("periods")
        val dailyRows = root.getJSONObject("daily").getJSONObject("properties").getJSONArray("periods")
        val zone = runCatching { ZoneId.of(place.timezone) }.getOrDefault(ZoneOffset.UTC)
        val points = (0 until hourlyRows.length()).mapNotNull { index ->
            val row = hourlyRows.optJSONObject(index) ?: return@mapNotNull null
            val temperature = temperatureCelsius(row.optDouble("temperature", Double.NaN), row.optString("temperatureUnit"))
                ?: return@mapNotNull null
            val start = row.optString("startTime")
            val millis = runCatching { Instant.parse(start).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
            val probability = row.optJSONObject("probabilityOfPrecipitation")
                ?.optDouble("value", Double.NaN)?.takeIf { it.isFinite() }?.toInt()
            WeatherPoint(
                timeMillis = millis,
                temperatureC = temperature,
                weatherCode = WeatherCodes.fromNwsForecast(row.optString("shortForecast")),
                precipitationProbability = probability
            )
        }.sortedBy { it.timeMillis }
        require(points.isNotEmpty()) { "Weather.gov returned no usable hourly forecast periods." }

        val now = System.currentTimeMillis()
        val currentRow = (0 until hourlyRows.length()).mapNotNull { hourlyRows.optJSONObject(it) }
            .firstOrNull { row ->
                val start = runCatching { Instant.parse(row.optString("startTime")).toEpochMilli() }.getOrDefault(Long.MAX_VALUE)
                val end = runCatching { Instant.parse(row.optString("endTime")).toEpochMilli() }.getOrDefault(Long.MIN_VALUE)
                now in start until end
            }
            ?: (0 until hourlyRows.length()).mapNotNull { hourlyRows.optJSONObject(it) }
                .minByOrNull { row ->
                    runCatching { kotlin.math.abs(Instant.parse(row.optString("startTime")).toEpochMilli() - now) }
                        .getOrDefault(Long.MAX_VALUE)
                }
        val currentPoint = currentRow?.let { row ->
            val start = runCatching { Instant.parse(row.optString("startTime")).toEpochMilli() }.getOrDefault(points.first().timeMillis)
            val temp = temperatureCelsius(row.optDouble("temperature", Double.NaN), row.optString("temperatureUnit"))
                ?: points.first().temperatureC
            WeatherPoint(
                timeMillis = start,
                temperatureC = temp,
                weatherCode = WeatherCodes.fromNwsForecast(row.optString("shortForecast")),
                precipitationProbability = row.optJSONObject("probabilityOfPrecipitation")
                    ?.optDouble("value", Double.NaN)?.takeIf { it.isFinite() }?.toInt()
            )
        } ?: points.first()

        val daily = (0 until dailyRows.length()).mapNotNull { dailyRows.optJSONObject(it) }
            .mapNotNull { row ->
                val start = runCatching { Instant.parse(row.optString("startTime")) }.getOrNull() ?: return@mapNotNull null
                val date = start.atZone(zone).toLocalDate().toString()
                val temperature = temperatureCelsius(row.optDouble("temperature", Double.NaN), row.optString("temperatureUnit"))
                    ?: return@mapNotNull null
                val probability = row.optJSONObject("probabilityOfPrecipitation")
                    ?.optDouble("value", Double.NaN)?.takeIf { it.isFinite() }?.toInt()
                Triple(date, row.optBoolean("isDaytime"), DailyPeriod(temperature, WeatherCodes.fromNwsForecast(row.optString("shortForecast")), probability))
            }
            .groupBy { it.first }
            .entries.sortedBy { it.key }.take(7).map { (date, rows) ->
                val dayPeriods = rows.filter { it.second }.map { it.third }
                val nightPeriods = rows.filter { !it.second }.map { it.third }
                val allPeriods = rows.map { it.third }
                val highs = dayPeriods.ifEmpty { allPeriods }.map { it.temperatureC }
                val lows = nightPeriods.ifEmpty { allPeriods }.map { it.temperatureC }
                DailyForecast(
                    date = date,
                    lowC = lows.minOrNull() ?: allPeriods.minOf { it.temperatureC },
                    highC = highs.maxOrNull() ?: allPeriods.maxOf { it.temperatureC },
                    weatherCode = dayPeriods.firstOrNull()?.weatherCode ?: allPeriods.first().weatherCode,
                    precipitationProbability = allPeriods.mapNotNull { it.precipitationProbability }.maxOrNull()
                )
            }

        val humidity = currentRow?.optJSONObject("relativeHumidity")
            ?.optDouble("value", Double.NaN)?.takeIf { it.isFinite() }?.toInt()
        val windKmh = currentRow?.optString("windSpeed")?.let(::windSpeedKmh)
        return ForecastSnapshot(
            providerId = source.id,
            providerName = source.name,
            place = place,
            current = CurrentConditions(
                timeMillis = currentPoint.timeMillis,
                temperatureC = currentPoint.temperatureC,
                feelsLikeC = null,
                humidityPercent = humidity,
                windKmh = windKmh,
                weatherCode = currentPoint.weatherCode
            ),
            hourly = points.take(48),
            daily = daily,
            fetchedAtMillis = fetchedAtMillis
        )
    }

    internal fun temperatureCelsius(value: Double, unit: String): Double? {
        if (!value.isFinite()) return null
        return when (unit.uppercase(Locale.ROOT)) {
            "F" -> (value - 32.0) * 5.0 / 9.0
            "C" -> value
            else -> null
        }
    }

    internal fun windSpeedKmh(value: String): Double? {
        val numbers = Regex("\\d+(?:\\.\\d+)?").findAll(value).mapNotNull { it.value.toDoubleOrNull() }.toList()
        if (numbers.isEmpty()) return null
        val speed = if (numbers.size > 1) (numbers.first() + numbers.last()) / 2.0 else numbers.first()
        val unit = value.lowercase(Locale.ROOT)
        return when {
            "mph" in unit -> speed * 1.609344
            "kt" in unit || "knot" in unit -> speed * 1.852
            "km/h" in unit -> speed
            else -> speed
        }
    }

    private data class DailyPeriod(val temperatureC: Double, val weatherCode: Int, val precipitationProbability: Int?)
}
