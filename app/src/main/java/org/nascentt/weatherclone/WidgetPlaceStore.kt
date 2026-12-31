package org.nascentt.weatherclone

import android.content.Context
import org.json.JSONArray
import org.nascentt.weatherclone.data.WeatherPlace
import java.util.Locale

object WidgetPlaceStore {
    private const val WIDGET_PREFS = "weather_widget_instances"

    fun availablePlaces(context: Context): List<WeatherPlace> {
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        val result = mutableListOf<WeatherPlace>()
        val encodedPlaces = prefs.getString("saved_places", null)
        val places = encodedPlaces?.let { runCatching { JSONArray(it) }.getOrNull() }
        if (places != null) {
            for (index in 0 until places.length()) {
                val item = places.optJSONObject(index) ?: continue
                val latitude = item.optDouble("latitude", Double.NaN)
                val longitude = item.optDouble("longitude", Double.NaN)
                if (!latitude.isFinite() || !longitude.isFinite()) continue
                result += WeatherPlace(
                    name = item.optString("name", "Place"),
                    region = item.optString("region"),
                    country = item.optString("country"),
                    latitude = latitude,
                    longitude = longitude,
                    timezone = item.optString("timezone", "UTC").ifBlank { "UTC" }
                )
            }
        }
        if (result.isNotEmpty()) return result.distinctBy(::key)
        return listOf(
            WeatherPlace(
                name = prefs.getString("place_name", "London") ?: "London",
                region = prefs.getString("place_region", "England") ?: "England",
                country = prefs.getString("place_country", "United Kingdom") ?: "United Kingdom",
                latitude = prefs.getString("place_lat", "51.5072")?.toDoubleOrNull() ?: 51.5072,
                longitude = prefs.getString("place_lon", "-0.1276")?.toDoubleOrNull() ?: -0.1276,
                timezone = prefs.getString("place_timezone", "Europe/London") ?: "Europe/London"
            )
        )
    }

    fun forWidget(context: Context, appWidgetId: Int): WeatherPlace {
        val widgetPrefs = context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
        val prefix = "widget_$appWidgetId."
        val lat = widgetPrefs.getString(prefix + "latitude", null)?.toDoubleOrNull()
        val lon = widgetPrefs.getString(prefix + "longitude", null)?.toDoubleOrNull()
        if (lat != null && lon != null) {
            return WeatherPlace(
                name = widgetPrefs.getString(prefix + "name", "Place") ?: "Place",
                region = widgetPrefs.getString(prefix + "region", "") ?: "",
                country = widgetPrefs.getString(prefix + "country", "") ?: "",
                latitude = lat,
                longitude = lon,
                timezone = widgetPrefs.getString(prefix + "timezone", "UTC") ?: "UTC"
            )
        }
        val available = availablePlaces(context)
        val selectedKey = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getString("selected_place", null)
        return available.firstOrNull { key(it) == selectedKey } ?: available.first()
    }

    fun transparency(context: Context, appWidgetId: Int): Int =
        context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            .getInt("widget_$appWidgetId.transparency", 10).coerceIn(0, 100)

    fun showDate(context: Context, appWidgetId: Int): Boolean =
        context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            .getBoolean("widget_$appWidgetId.show_date", false)

    fun saveForWidget(
        context: Context,
        appWidgetId: Int,
        place: WeatherPlace,
        transparency: Int,
        showDate: Boolean
    ) {
        val prefix = "widget_$appWidgetId."
        context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE).edit()
            .putString(prefix + "name", place.name)
            .putString(prefix + "region", place.region)
            .putString(prefix + "country", place.country)
            .putString(prefix + "latitude", place.latitude.toString())
            .putString(prefix + "longitude", place.longitude.toString())
            .putString(prefix + "timezone", place.timezone)
            .putInt(prefix + "transparency", transparency.coerceIn(0, 100))
            .putBoolean(prefix + "show_date", showDate)
            .apply()
    }

    private fun key(place: WeatherPlace): String = String.format(Locale.US, "%.3f,%.3f", place.latitude, place.longitude)
}
