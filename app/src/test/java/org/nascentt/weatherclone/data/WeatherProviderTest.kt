package org.nascentt.weatherclone.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherProviderTest {
    @Test
    fun providersHaveDistinctStableIdsAndLabels() {
        val providers = ProviderRegistry.all
        assertEquals(4, providers.size)
        assertEquals(4, providers.map { it.source.id }.distinct().size)
        assertTrue(providers.any { it.source.id == "open-meteo" })
        assertTrue(providers.any { it.source.id == "bright-sky" })
        assertTrue(providers.any { it.source.id == "yr" })
        assertTrue(providers.any { it.source.id == "weather-gov" })
        assertTrue(ProviderRegistry.byId("weather-gov").source.coverageNote.contains("United States"))
    }

    @Test
    fun weatherCodesMapToReadableSharedDescriptions() {
        assertEquals("Clear sky", WeatherCodes.description(0))
        assertEquals("Thunderstorm", WeatherCodes.description(95))
        assertEquals("❄", WeatherCodes.glyph(73))
    }

    @Test
    fun providerSpecificSymbolsNormalizeToSharedWeatherCodes() {
        assertEquals(61, WeatherCodes.fromBrightSkyIcon("rain"))
        assertEquals(45, WeatherCodes.fromBrightSkyIcon("fog"))
        assertEquals(95, WeatherCodes.fromMetNoSymbol("thunderstorm"))
    }

    @Test
    fun yrRequestTruncatesCoordinatesAndUsesCompliantRefreshInterval() {
        val provider = YrProvider()
        val place = WeatherPlace("London", "England", "UK", 51.50729, -0.12769, "Europe/London")
        assertEquals("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=51.5072&lon=-0.1276", provider.requestUrl(place))
        assertEquals(3 * 60 * 60 * 1000L, provider.source.cacheMillis)
    }

    @Test
    fun weatherGovNormalizesUsUnitsAndConditions() {
        val provider = WeatherGovProvider()
        assertEquals(7.2222, provider.temperatureCelsius(45.0, "F")!!, 0.001)
        assertEquals(16.0934, provider.windSpeedKmh("10 mph")!!, 0.001)
        assertEquals(2, WeatherCodes.fromNwsForecast("Partly Sunny"))
        assertEquals(95, WeatherCodes.fromNwsForecast("Chance Showers And Thunderstorms"))
    }

    @Test
    fun meteoAlarmFeedMappingCoversEuropeanCountriesAndKeepsUsOnNws() {
        assertEquals("italy", MeteoAlarmFeed.slugFor("Italy"))
        assertEquals("united-kingdom", MeteoAlarmFeed.slugFor("UK"))
        assertEquals("germany", MeteoAlarmFeed.slugFor("Deutschland"))
        assertEquals("czech-republic", MeteoAlarmFeed.slugFor("Czechia"))
        assertEquals(null, MeteoAlarmFeed.slugFor("South Korea"))
    }

    @Test
    fun severeAlertProviderSelectionHonorsCoverageAndAutomaticMode() {
        assertEquals("meteoalarm", SevereAlertProviderSelection.resolve("Italy", "auto"))
        assertEquals("weather-gov", SevereAlertProviderSelection.resolve("United States", "auto"))
        assertEquals("meteoalarm", SevereAlertProviderSelection.resolve("Germany", "meteoalarm"))
        assertEquals("weather-gov", SevereAlertProviderSelection.resolve("US", "weather-gov"))
        assertEquals("none", SevereAlertProviderSelection.resolve("Italy", "weather-gov"))
        assertEquals("none", SevereAlertProviderSelection.resolve("South Korea", "auto"))
    }

    @Test
    fun openMeteoRequestAsksForCurrentHourlyAndDailyData() {
        val place = WeatherPlace("London", "England", "UK", 51.5, -0.12, "Europe/London")
        val url = OpenMeteoProvider().requestUrl(place)
        assertTrue(url.contains("current=temperature_2m"))
        assertTrue(url.contains("hourly=temperature_2m"))
        assertTrue(url.contains("daily=weather_code"))
    }
}
