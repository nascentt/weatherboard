package org.nascentt.weatherclone.data

import org.json.JSONObject
import java.net.URLEncoder
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class OpenMeteoProvider : ForecastProvider {
    override val source = WeatherSource(
        id = "open-meteo",
        name = "Open-Meteo",
        attribution = "Weather data by Open-Meteo · CC BY 4.0",
        attributionUrl = "https://open-meteo.com/en/terms",
        coverageNote = "Global forecasts · no account required",
        cacheMillis = 30 * 60 * 1000L
    )

    override fun requestUrl(place: WeatherPlace): String = buildString {
        append("https://api.open-meteo.com/v1/forecast?latitude=")
        append(String.format(Locale.US, "%.5f", place.latitude))
        append("&longitude=")
        append(String.format(Locale.US, "%.5f", place.longitude))
        append("&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m")
        append("&hourly=temperature_2m,precipitation_probability,precipitation,weather_code")
        append("&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max")
        append("&temperature_unit=celsius&wind_speed_unit=kmh&precipitation_unit=mm&timezone=auto&forecast_days=7&timeformat=iso8601")
    }

    override fun parse(json: String, place: WeatherPlace, fetchedAtMillis: Long): ForecastSnapshot {
        val root = JSONObject(json)
        val current = root.getJSONObject("current")
        val hourly = root.getJSONObject("hourly")
        val daily = root.getJSONObject("daily")
        val timezone = root.optString("timezone", place.timezone).ifBlank { place.timezone }
        val zone = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneOffset.UTC)

        val hourTimes = hourly.getJSONArray("time")
        val hourTemps = hourly.getJSONArray("temperature_2m")
        val hourCodes = hourly.getJSONArray("weather_code")
        val hourProb = hourly.optJSONArray("precipitation_probability")
        val hourRain = hourly.optJSONArray("precipitation")
        val hours = (0 until minOf(hourTimes.length(), 48)).mapNotNull { index ->
            val temp = hourTemps.doubleOrNull(index) ?: return@mapNotNull null
            WeatherPoint(
                timeMillis = timestampMillis(hourTimes.optString(index), timezone),
                temperatureC = temp,
                weatherCode = hourCodes.optInt(index, 3),
                precipitationProbability = hourProb?.intOrNull(index),
                precipitationMm = hourRain?.doubleOrNull(index)
            )
        }

        val dayTimes = daily.getJSONArray("time")
        val dayLow = daily.getJSONArray("temperature_2m_min")
        val dayHigh = daily.getJSONArray("temperature_2m_max")
        val dayCodes = daily.getJSONArray("weather_code")
        val dayProb = daily.optJSONArray("precipitation_probability_max")
        val days = (0 until dayTimes.length()).mapNotNull { index ->
            val low = dayLow.doubleOrNull(index) ?: return@mapNotNull null
            val high = dayHigh.doubleOrNull(index) ?: return@mapNotNull null
            DailyForecast(
                date = dayTimes.optString(index),
                lowC = low,
                highC = high,
                weatherCode = dayCodes.optInt(index, 3),
                precipitationProbability = dayProb?.intOrNull(index)
            )
        }

        return ForecastSnapshot(
            providerId = source.id,
            providerName = source.name,
            place = place.copy(timezone = timezone),
            current = CurrentConditions(
                timeMillis = timestampMillis(current.getString("time"), timezone),
                temperatureC = current.getDouble("temperature_2m"),
                feelsLikeC = current.optDouble("apparent_temperature").takeUnless { it.isNaN() },
                humidityPercent = current.optInt("relative_humidity_2m").takeIf { current.has("relative_humidity_2m") && !current.isNull("relative_humidity_2m") },
                windKmh = current.optDouble("wind_speed_10m").takeUnless { it.isNaN() },
                weatherCode = current.optInt("weather_code", 3),
                precipitationMm = current.optDouble("precipitation").takeUnless { it.isNaN() }
            ),
            hourly = hours,
            daily = days,
            fetchedAtMillis = fetchedAtMillis
        )
    }
}
