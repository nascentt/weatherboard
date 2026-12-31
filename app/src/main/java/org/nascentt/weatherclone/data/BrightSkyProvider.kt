package org.nascentt.weatherclone.data

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Bright Sky relays DWD data; forecasts are global but most detailed near Germany. */
class BrightSkyProvider : ForecastProvider {
    override val source = WeatherSource(
        id = "bright-sky",
        name = "Bright Sky · DWD",
        attribution = "Data: Deutscher Wetterdienst (DWD) via Bright Sky",
        attributionUrl = "https://brightsky.dev/docs/",
        coverageNote = "Global forecasts · strongest detail in Germany",
        cacheMillis = 30 * 60 * 1000L
    )

    override fun requestUrl(place: WeatherPlace): String {
        val zone = runCatching { ZoneId.of(place.timezone) }.getOrDefault(ZoneOffset.UTC)
        val start = Instant.now().atZone(zone).toLocalDate()
        val end = start.plusDays(6)
        return "https://api.brightsky.dev/weather?lat=${place.latitude}&lon=${place.longitude}" +
            "&date=${start.format(DateTimeFormatter.ISO_LOCAL_DATE)}&last_date=${end.format(DateTimeFormatter.ISO_LOCAL_DATE)}"
    }

    override fun parse(json: String, place: WeatherPlace, fetchedAtMillis: Long): ForecastSnapshot {
        val root = JSONObject(json)
        val array = root.getJSONArray("weather")
        require(array.length() > 0) { "Bright Sky returned no forecast rows for this place." }
        val zone = runCatching { ZoneId.of(place.timezone) }.getOrDefault(ZoneOffset.UTC)
        val rows = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        val all = rows.mapNotNull { row ->
            val temperature = row.optDouble("temperature").takeUnless { it.isNaN() } ?: return@mapNotNull null
            val time = row.optString("timestamp")
            val millis = runCatching { Instant.parse(time).toEpochMilli() }
                .getOrElse { java.time.OffsetDateTime.parse(time).toInstant().toEpochMilli() }
            WeatherPoint(
                timeMillis = millis,
                temperatureC = temperature,
                weatherCode = WeatherCodes.fromBrightSkyIcon(row.optString("icon").takeIf { it.isNotBlank() }),
                precipitationProbability = row.optInt("precipitation_probability")
                    .takeIf { row.has("precipitation_probability") && !row.isNull("precipitation_probability") },
                precipitationMm = row.optDouble("precipitation").takeUnless { it.isNaN() }
            )
        }.sortedBy { it.timeMillis }
        require(all.isNotEmpty()) { "Bright Sky returned forecast rows without temperatures." }
        val now = System.currentTimeMillis()
        val current = all.minByOrNull { kotlin.math.abs(it.timeMillis - now) } ?: all.first()
        val currentRow = rows.minByOrNull { row ->
            val time = row.optString("timestamp")
            val millis = runCatching { Instant.parse(time).toEpochMilli() }
                .getOrElse { runCatching { java.time.OffsetDateTime.parse(time).toInstant().toEpochMilli() }.getOrDefault(Long.MAX_VALUE) }
            kotlin.math.abs(millis - now)
        }
        val hourly = all.filter { it.timeMillis >= now - 90 * 60 * 1000L }.take(36).ifEmpty { all.take(24) }
        val days = all.groupBy { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate().toString() }
            .entries.sortedBy { it.key }.take(7).map { (date, points) ->
                DailyForecast(
                    date = date,
                    lowC = points.minOf { it.temperatureC },
                    highC = points.maxOf { it.temperatureC },
                    weatherCode = points.maxByOrNull { it.timeMillis }?.weatherCode ?: points.first().weatherCode,
                    precipitationProbability = points.mapNotNull { it.precipitationProbability }.maxOrNull()
                )
            }
        return ForecastSnapshot(
            providerId = source.id,
            providerName = source.name,
            place = place,
            current = CurrentConditions(
                timeMillis = current.timeMillis,
                temperatureC = current.temperatureC,
                feelsLikeC = null,
                humidityPercent = currentRow?.optDouble("relative_humidity")
                    ?.takeUnless { it.isNaN() }?.toInt(),
                windKmh = currentRow?.optDouble("wind_speed")?.takeUnless { it.isNaN() },
                weatherCode = current.weatherCode,
                precipitationMm = current.precipitationMm
            ),
            hourly = hourly,
            daily = days,
            fetchedAtMillis = fetchedAtMillis
        )
    }
}
