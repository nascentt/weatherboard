package org.nascentt.weatherclone

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.nascentt.weatherclone.data.ForecastSnapshot
import org.nascentt.weatherclone.data.SevereWeatherAlert
import org.nascentt.weatherclone.data.WeatherCodes

object WeatherNotifications {
    private const val CHANNEL_STATUS = "weatherboard_status"
    private const val CHANNEL_ALERTS = "weatherboard_alerts"
    private const val STATUS_ID = 2401
    private const val PREFS = "notification_state"
    private const val SEEN_ALERTS = "seen_alert_ids"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_STATUS, "Persistent weather", NotificationManager.IMPORTANCE_LOW).apply {
            description = "An ongoing summary of the selected place's weather"
            setShowBadge(false)
        })
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS, "Severe weather alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Official severe and extreme weather warnings for supported regions"
            enableVibration(true)
        })
    }

    fun updatePersistent(context: Context, forecast: ForecastSnapshot, fahrenheit: Boolean) {
        if (!context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean("persistent_notification", false)) return
        if (!notificationsAllowed(context)) return
        createChannels(context)
        val temperature = if (fahrenheit) (forecast.current.temperatureC * 9.0 / 5.0 + 32).toInt() else forecast.current.temperatureC.toInt()
        val unit = if (fahrenheit) "°F" else "°C"
        val description = WeatherCodes.description(forecast.current.weatherCode)
        val notification = builder(context, CHANNEL_STATUS)
            .setContentTitle("${forecast.place.name} weather")
            .setContentText("$temperature$unit · $description")
            .setStyle(Notification.BigTextStyle().bigText("${forecast.place.displayName}\n$temperature$unit · $description"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(STATUS_ID, notification)
    }

    fun cancelPersistent(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(STATUS_ID)
    }

    fun notifyNewSevereAlerts(context: Context, alerts: List<SevereWeatherAlert>) {
        if (!notificationsAllowed(context)) return
        createChannels(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(SEEN_ALERTS, emptySet()).orEmpty().toMutableSet()
        alerts.forEach { alert ->
            if (alert.id.isBlank() || !seen.add(alert.id)) return@forEach
            val body = listOf(alert.placeName, alert.description.ifBlank { alert.instruction })
                .filter { it.isNotBlank() }.joinToString(" · ")
            context.getSystemService(NotificationManager::class.java).notify(
                alert.id.hashCode(),
                builder(context, CHANNEL_ALERTS)
                    .setContentTitle("${alert.severity.uppercase()}: ${alert.headline}")
                    .setContentText(body.ifBlank { "Official severe weather warning" })
                    .setStyle(Notification.BigTextStyle().bigText("$body\nSource: ${alert.source}"))
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setAutoCancel(true)
                    .build()
            )
        }
        prefs.edit().putStringSet(SEEN_ALERTS, seen.toList().takeLast(300).toSet()).apply()
    }

    fun cancelSevereAlerts(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getStringSet(SEEN_ALERTS, emptySet()).orEmpty().forEach { id ->
            context.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
        }
        prefs.edit().remove(SEEN_ALERTS).apply()
    }

    private fun builder(context: Context, channel: String): Notification.Builder {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, channel)
            else Notification.Builder(context).setPriority(if (channel == CHANNEL_ALERTS) Notification.PRIORITY_HIGH else Notification.PRIORITY_LOW)
        return result.setSmallIcon(R.drawable.ic_forecast_icon).setContentIntent(openApp(context))
    }

    private fun notificationsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
