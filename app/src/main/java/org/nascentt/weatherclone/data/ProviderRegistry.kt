package org.nascentt.weatherclone.data

object ProviderRegistry {
    val all: List<ForecastProvider> = listOf(
        OpenMeteoProvider(),
        BrightSkyProvider(),
        YrProvider(),
        WeatherGovProvider()
    )
    fun byId(id: String?): ForecastProvider = all.firstOrNull { it.source.id == id } ?: all.first()
}
