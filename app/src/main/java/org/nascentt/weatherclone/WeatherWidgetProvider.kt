package org.nascentt.weatherclone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import org.nascentt.weatherclone.data.ForecastRepository
import org.nascentt.weatherclone.data.ProviderRegistry
import org.nascentt.weatherclone.data.WeatherCodes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.roundToInt

open class WeatherWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context, manager, ids)
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor()

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val providerClasses = listOf(
                WeatherWidgetProvider::class.java,
                WeatherWidgetCompactProvider::class.java,
                WeatherWidgetForecastProvider::class.java
            )
            val ids = providerClasses.flatMap { providerClass ->
                manager.getAppWidgetIds(ComponentName(context, providerClass)).toList()
            }.toIntArray()
            if (ids.isNotEmpty()) update(context, manager, ids)
        }

        fun updateWidget(context: Context, appWidgetId: Int) {
            update(context, AppWidgetManager.getInstance(context), intArrayOf(appWidgetId))
        }

        private fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            ids.forEach { id ->
                worker.execute {
                    runCatching {
                        val place = WidgetPlaceStore.forWidget(context, id)
                        val appPrefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                        val provider = ProviderRegistry.byId(appPrefs.getString("provider", "open-meteo"))
                        val useFahrenheit = appPrefs.getBoolean("fahrenheit", false)
                        val forecast = ForecastRepository(context).load(provider, place)
                        val code = forecast.current.weatherCode
                        val palette = palette(code)
                        val transparency = WidgetPlaceStore.transparency(context, id)
                        val baseBackground = palette.background
                        val background = Color.argb(
                            ((100 - transparency) * 255 / 100f).roundToInt(),
                            Color.red(baseBackground),
                            Color.green(baseBackground),
                            Color.blue(baseBackground)
                        )
                        val temperature = (if (useFahrenheit) {
                            forecast.current.temperatureC * 9.0 / 5.0 + 32.0
                        } else forecast.current.temperatureC).roundToInt()
                        val rain = forecast.hourly.firstOrNull()?.precipitationProbability?.let { "☂ $it%" } ?: "☂ —%"
                        val showDate = WidgetPlaceStore.showDate(context, id)
                        val date = runCatching {
                            SimpleDateFormat("EEE, d MMM", Locale.getDefault()).apply {
                                timeZone = TimeZone.getTimeZone(place.timezone)
                            }.format(Date(forecast.current.timeMillis))
                        }.getOrDefault("")
                        val time = runCatching {
                            SimpleDateFormat(
                                if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a",
                                Locale.getDefault()
                            ).apply {
                                timeZone = TimeZone.getTimeZone(place.timezone)
                            }.format(Date(forecast.current.timeMillis))
                        }.getOrDefault("--:--")
                        val open = PendingIntent.getActivity(
                            context, id,
                            Intent(context, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        val layout = when (manager.getAppWidgetInfo(id)?.provider?.className) {
                            WeatherWidgetCompactProvider::class.java.name -> R.layout.weather_widget_compact
                            WeatherWidgetForecastProvider::class.java.name -> R.layout.weather_widget_forecast
                            else -> R.layout.weather_widget
                        }
                        val views = RemoteViews(context.packageName, layout).apply {
                            setTextViewText(R.id.widget_place, place.name)
                            setTextViewText(R.id.widget_summary, WeatherCodes.description(code))
                            setTextViewText(R.id.widget_temperature, "$temperature°${if (useFahrenheit) "F" else "C"}")
                            setTextViewText(R.id.widget_glyph, WeatherCodes.glyph(code))
                            setTextViewText(R.id.widget_rain, rain)
                            setTextViewText(R.id.widget_local_time, time)
                            setTextViewText(R.id.widget_date, date)
                            setViewVisibility(
                                R.id.widget_date,
                                if (showDate) android.view.View.VISIBLE else android.view.View.GONE
                            )
                            setInt(R.id.widget_root, "setBackgroundColor", background)
                            setTextColor(R.id.widget_place, palette.foreground)
                            setTextColor(R.id.widget_temperature, palette.foreground)
                            setTextColor(R.id.widget_glyph, palette.foreground)
                            setTextColor(R.id.widget_summary, palette.secondary)
                            setTextColor(R.id.widget_rain, palette.secondary)
                            setTextColor(R.id.widget_local_time, palette.secondary)
                            setOnClickPendingIntent(R.id.widget_root, open)
                        }
                        manager.updateAppWidget(id, views)
                    }
                }
            }
        }

        private data class Palette(val background: Int, val foreground: Int, val secondary: Int)

        private fun palette(code: Int): Palette = when (code) {
            0, 1 -> Palette(Color.rgb(237, 181, 87), Color.rgb(250, 250, 250), Color.rgb(255, 244, 221))
            2, 3, 45, 48 -> Palette(Color.rgb(128, 142, 158), Color.rgb(250, 250, 250), Color.rgb(236, 239, 243))
            in 51..67, in 80..82, in 95..99 -> Palette(Color.rgb(68, 111, 154), Color.rgb(250, 250, 250), Color.rgb(231, 238, 244))
            in 71..77, 85, 86 -> Palette(Color.rgb(240, 240, 240), Color.rgb(35, 35, 35), Color.rgb(90, 90, 90))
            else -> Palette(Color.rgb(128, 142, 158), Color.rgb(250, 250, 250), Color.rgb(236, 239, 243))
        }
    }
}

class WeatherWidgetCompactProvider : WeatherWidgetProvider()

class WeatherWidgetForecastProvider : WeatherWidgetProvider()
