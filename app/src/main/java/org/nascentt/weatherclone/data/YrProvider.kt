package org.nascentt.weatherclone.data

import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** MET Norway/Yr compact location forecast. Coordinates are truncated to four decimals per API policy. */
class YrProvider : ForecastProvider {
    override val source = WeatherSource(
        id = "yr",
        name = "Yr · MET Norway",
        attribution = "Weather data: MET Norway / yr.no",
        attributionUrl = "https://www.yr.no/en",
        coverageNote = "Global forecast · conservative 3-hour refresh interval",
        cacheMillis = 3 * 60 * 60 * 1000L
    )

    override fun requestUrl(place: WeatherPlace): String =
        "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=${formatCoordinate(place.latitude)}&lon=${formatCoordinate(place.longitude)}"

    internal fun formatCoordinate(value: Double): String =
        BigDecimal.valueOf(value).setScale(4, RoundingMode.DOWN).toPlainString()

    override fun parse(json: String, place: WeatherPlace, fetchedAtMillis: Long): ForecastSnapshot {
        val rows = JSONObject(json).getJSONObject("properties").getJSONArray("timeseries")
        val zone = runCatching { ZoneId.of(place.timezone) }.getOrDefault(ZoneOffset.UTC)
        val points = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val data = row.optJSONObject("data") ?: return@mapNotNull null
            val details = data.optJSONObject("instant")?.optJSONObject("details") ?: return@mapNotNull null
            val temperature = details.optDouble("air_temperature", Double.NaN)
            if (!temperature.isFinite()) return@mapNotNull null
            val next = data.optJSONObject("next_1_hours")
                ?: data.optJSONObject("next_6_hours")
                ?: data.optJSONObject("next_12_hours")
            val symbol = next?.optJSONObject("summary")?.optString("symbol_code")
            val precip = next?.optJSONObject("details")?.optDouble("precipitation_amount", Double.NaN)
                ?.takeIf { it.isFinite() }
            WeatherPoint(
                timeMillis = timestampMillis(row.optString("time"), place.timezone),
                temperatureC = temperature,
                weatherCode = WeatherCodes.fromMetNoSymbol(symbol),
                precipitationMm = precip
            )
        }.sortedBy { it.timeMillis }
        require(points.isNotEmpty()) { "Yr returned no usable forecast points." }

        val now = System.currentTimeMillis()
        val currentPoint = points.minByOrNull { kotlin.math.abs(it.timeMillis - now) } ?: points.first()
        val currentRow = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .minByOrNull { row ->
                runCatching { kotlin.math.abs(timestampMillis(row.optString("time"), place.timezone) - now) }
                    .getOrDefault(Long.MAX_VALUE)
            }
        val instant = currentRow?.optJSONObject("data")?.optJSONObject("instant")?.optJSONObject("details")
        val hourly = points.filter { it.timeMillis >= now - 60 * 60 * 1000L }.take(48).ifEmpty { points.take(24) }
        val daily = points.groupBy { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate().toString() }
            .entries.sortedBy { it.key }.take(7).map { (date, dayPoints) ->
                DailyForecast(
                    date = date,
                    lowC = dayPoints.minOf { it.temperatureC },
                    highC = dayPoints.maxOf { it.temperatureC },
                    weatherCode = dayPoints.getOrNull(dayPoints.size / 2)?.weatherCode ?: dayPoints.first().weatherCode,
                    precipitationProbability = null
                )
            }
        val windKmh = instant?.optDouble("wind_speed", Double.NaN)?.takeIf { it.isFinite() }?.times(3.6)
        val humidity = instant?.optDouble("relative_humidity", Double.NaN)?.takeIf { it.isFinite() }?.toInt()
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
                weatherCode = currentPoint.weatherCode,
                precipitationMm = currentPoint.precipitationMm
            ),
            hourly = hourly,
            daily = daily,
            fetchedAtMillis = fetchedAtMillis
        )
    }
}
