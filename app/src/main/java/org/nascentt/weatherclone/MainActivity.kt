package org.nascentt.weatherclone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.icu.util.LocaleData
import android.icu.util.ULocale
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.nascentt.weatherclone.data.DailyForecast
import org.nascentt.weatherclone.data.ForecastProvider
import org.nascentt.weatherclone.data.ForecastRepository
import org.nascentt.weatherclone.data.ForecastSnapshot
import org.nascentt.weatherclone.data.ProviderRegistry
import org.nascentt.weatherclone.data.SevereAlertRepository
import org.nascentt.weatherclone.data.WeatherCodes
import org.nascentt.weatherclone.data.WeatherPlace
import org.nascentt.weatherclone.data.WeatherPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val repository by lazy { ForecastRepository(applicationContext) }
    private val alertRepository by lazy { SevereAlertRepository() }
    private val preferences by lazy { getSharedPreferences("app_settings", MODE_PRIVATE) }
    private val forecasts = mutableMapOf<String, ForecastSnapshot>()
    private val savedPlaces = mutableListOf<WeatherPlace>()

    private lateinit var root: FrameLayout
    private lateinit var placesPane: LinearLayout
    private lateinit var placeList: LinearLayout
    private lateinit var detailPane: LinearLayout
    private lateinit var settingsPane: LinearLayout
    private lateinit var removeDropTarget: TextView
    private lateinit var settingsContent: LinearLayout
    private lateinit var detailUnitLabel: TextView
    private lateinit var detailScroll: ScrollView
    private lateinit var forecastContent: LinearLayout
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var placeTitle: TextView
    private lateinit var fab: Button

    private var selectedPlace: WeatherPlace = london()
    private var activeProvider: ForecastProvider = ProviderRegistry.byId(null)
    private var useFahrenheit = false
    private var requestToken = 0
    private var showDetailOnPhone = false
    private var settingsReturnToDetail = false
    private var splitLayout = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BACKGROUND
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = 0
        restoreSettings()
        buildScreen()
        refreshPlaces()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val settingsWereVisible = ::settingsPane.isInitialized && settingsPane.visibility == View.VISIBLE
        val detailWasVisible = !splitLayout && showDetailOnPhone &&
            ::detailPane.isInitialized && detailPane.visibility == View.VISIBLE
        buildScreen()
        refreshPlaceCards()
        forecasts[selectedKey()]?.let(::renderForecast)
        if (settingsWereVisible) {
            placesPane.visibility = View.GONE
            detailPane.visibility = View.GONE
            fab.visibility = View.GONE
            settingsPane.visibility = View.VISIBLE
            settingsReturnToDetail = detailWasVisible
        } else if (splitLayout) {
            placesPane.visibility = View.VISIBLE
            detailPane.visibility = View.VISIBLE
            fab.visibility = View.VISIBLE
        } else if (detailWasVisible) {
            showSelectedPlace()
        } else {
            showPlaces()
        }
        refreshPlaces()
    }

    override fun onBackPressed() {
        if (::settingsPane.isInitialized && settingsPane.visibility == View.VISIBLE) {
            closeSettings()
        } else if (!splitLayout && showDetailOnPhone) {
            showPlaces()
        } else {
            super.onBackPressed()
        }
    }

    private fun restoreSettings() {
        val legacyPlace = WeatherPlace(
            name = preferences.getString("place_name", "London") ?: "London",
            region = preferences.getString("place_region", "England") ?: "England",
            country = preferences.getString("place_country", "United Kingdom") ?: "United Kingdom",
            latitude = preferences.getString("place_lat", "51.5072")?.toDoubleOrNull() ?: 51.5072,
            longitude = preferences.getString("place_lon", "-0.1276")?.toDoubleOrNull() ?: -0.1276,
            timezone = preferences.getString("place_timezone", "Europe/London") ?: "Europe/London"
        )
        val encoded = preferences.getString("saved_places", null)
        if (encoded != null) {
            runCatching {
                val array = JSONArray(encoded)
                for (index in 0 until array.length()) array.optJSONObject(index)?.let { savedPlaces += it.toPlace() }
            }
        }
        if (savedPlaces.isEmpty()) savedPlaces += legacyPlace
        selectedPlace = legacyPlace
        preferences.getString("selected_place", null)?.let { selected ->
            savedPlaces.firstOrNull { placeKey(it) == selected }?.let { selectedPlace = it }
        }
        if (savedPlaces.none { placeKey(it) == placeKey(selectedPlace) }) selectedPlace = savedPlaces.first()
        useFahrenheit = if (preferences.contains("fahrenheit")) {
            preferences.getBoolean("fahrenheit", false)
        } else systemPrefersFahrenheit()
        activeProvider = ProviderRegistry.byId(preferences.getString("provider", "open-meteo"))
    }

    private fun systemPrefersFahrenheit(): Boolean = runCatching {
        LocaleData.getMeasurementSystem(ULocale.getDefault()) == LocaleData.MeasurementSystem.US
    }.getOrDefault(false)

    private fun buildScreen() {
        // Side-by-side is opt-in and only applies on wide landscape screens.
        splitLayout = preferences.getBoolean("side_by_side", false) &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            resources.configuration.screenWidthDp >= 900
        root = FrameLayout(this).apply { setBackgroundColor(BACKGROUND) }
        val panes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(BACKGROUND) }
        root.addView(panes, FrameLayout.LayoutParams(-1, -1))

        placesPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(10))
            setBackgroundColor(BACKGROUND)
        }
        if (splitLayout) panes.addView(placesPane, LinearLayout.LayoutParams(0, -1, 0.43f))
        else panes.addView(placesPane, LinearLayout.LayoutParams(-1, -1))

        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(label("Places", 23, WHITE, true), LinearLayout.LayoutParams(0, dp(54), 1f).apply { gravity = Gravity.CENTER_VERTICAL })
        val menuButton = label("⋮", 28, WHITE, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Weather settings"
            setOnClickListener { showOptions(it) }
        }
        toolbar.addView(menuButton, LinearLayout.LayoutParams(dp(42), dp(48)))
        placesPane.addView(toolbar)
        status = label("", 12, SUBTLE, false)
        placesPane.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ACCENT)
        }
        placesPane.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))

        val placeScroll = ScrollView(this).apply { isFillViewport = false; isVerticalScrollBarEnabled = false }
        placeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(13), 0, dp(84)) }
        placeScroll.addView(placeList, FrameLayout.LayoutParams(-1, -2))
        placesPane.addView(placeScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        detailPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            setBackgroundColor(BACKGROUND)
            visibility = if (splitLayout) View.VISIBLE else View.GONE
        }
        if (splitLayout) {
            val divider = View(this).apply { setBackgroundColor(Color.rgb(50, 50, 50)) }
            panes.addView(divider, LinearLayout.LayoutParams(dp(1), -1))
            panes.addView(detailPane, LinearLayout.LayoutParams(0, -1, 0.57f))
        } else {
            panes.addView(detailPane, LinearLayout.LayoutParams(-1, -1))
        }
        val detailToolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = label("‹", 34, WHITE, false).apply {
            gravity = Gravity.CENTER
            contentDescription = "Back to places"
            visibility = if (splitLayout) View.GONE else View.VISIBLE
            setOnClickListener { showPlaces() }
        }
        detailToolbar.addView(back, LinearLayout.LayoutParams(dp(42), dp(52)))
        placeTitle = label(selectedPlace.name, 22, WHITE, true)
        detailToolbar.addView(placeTitle, LinearLayout.LayoutParams(0, -2, 1f))
        detailUnitLabel = label(if (useFahrenheit) "°F" else "°C", 14, SUBTLE, true).apply { gravity = Gravity.CENTER }
        detailToolbar.addView(detailUnitLabel, LinearLayout.LayoutParams(dp(44), dp(44)))
        detailToolbar.addView(label("⚙", 21, WHITE, false).apply {
            gravity = Gravity.CENTER
            contentDescription = "Settings"
            setOnClickListener { showSettings() }
        }, LinearLayout.LayoutParams(dp(42), dp(44)))
        val refresh = label("⟳", 24, WHITE, false).apply {
            gravity = Gravity.CENTER
            contentDescription = "Refresh forecast"
            setOnClickListener { refreshPlaces(force = true) }
        }
        detailToolbar.addView(refresh, LinearLayout.LayoutParams(dp(42), dp(44)))
        detailPane.addView(detailToolbar)
        detailScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        forecastContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(40)) }
        detailScroll.addView(forecastContent, FrameLayout.LayoutParams(-1, -2))
        detailPane.addView(detailScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fab = Button(this).apply {
            text = "+"
            textSize = 30f
            isAllCaps = false
            includeFontPadding = false
            setTextColor(Color.rgb(19, 57, 22))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT) }
            elevation = dp(8).toFloat()
            contentDescription = "Add a place"
            setOnClickListener { promptForPlace() }
        }
        val fabParams = FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM or Gravity.RIGHT)
        fabParams.setMargins(0, 0, dp(22), dp(24))
        root.addView(fab, fabParams)
        settingsPane = buildSettingsPane().apply { visibility = View.GONE }
        root.addView(settingsPane, FrameLayout.LayoutParams(-1, -1))
        removeDropTarget = label("Drop here to remove", 15, WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = rounded(Color.rgb(115, 42, 42), dp(8))
            elevation = dp(10).toFloat()
            visibility = View.GONE
            setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        background = rounded(Color.rgb(180, 45, 45), dp(8)); true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> {
                        background = rounded(Color.rgb(115, 42, 42), dp(8)); true
                    }
                    DragEvent.ACTION_DROP -> {
                        val key = event.clipData?.getItemAt(0)?.text?.toString()
                        savedPlaces.firstOrNull { placeKey(it) == key }?.let(::removePlace)
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        visibility = View.GONE
                        true
                    }
                    else -> true
                }
            }
        }
        val removeParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        removeParams.bottomMargin = dp(28)
        root.addView(removeDropTarget, removeParams)
        setContentView(root)
    }

    private fun showOptions(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Settings").setOnMenuItemClickListener {
                showSettings(); true
            }
            menu.add("Refresh forecasts").setOnMenuItemClickListener {
                refreshPlaces(force = true); true
            }
            menu.add("Remove a place").setOnMenuItemClickListener {
                choosePlaceToRemove(); true
            }
            show()
        }
    }

    private fun showSettings() {
        settingsReturnToDetail = !splitLayout && showDetailOnPhone && detailPane.visibility == View.VISIBLE
        placesPane.visibility = View.GONE
        detailPane.visibility = View.GONE
        fab.visibility = View.GONE
        settingsPane.visibility = View.VISIBLE
        renderSettingsRows()
    }

    private fun closeSettings() {
        settingsPane.visibility = View.GONE
        if (splitLayout) {
            placesPane.visibility = View.VISIBLE
            detailPane.visibility = View.VISIBLE
            fab.visibility = View.VISIBLE
        } else if (settingsReturnToDetail) {
            placesPane.visibility = View.GONE
            detailPane.visibility = View.VISIBLE
            fab.visibility = View.GONE
        } else {
            placesPane.visibility = View.VISIBLE
            detailPane.visibility = View.GONE
            fab.visibility = View.VISIBLE
        }
    }

    private fun manageWidgetPlaces() {
        val manager = android.appwidget.AppWidgetManager.getInstance(this)
        val providers = listOf(
            "Standard" to WeatherWidgetProvider::class.java,
            "Compact" to WeatherWidgetCompactProvider::class.java,
            "Forecast" to WeatherWidgetForecastProvider::class.java
        )
        val widgets = providers.flatMap { (label, providerClass) ->
            manager.getAppWidgetIds(android.content.ComponentName(this, providerClass)).map { id ->
                Triple(id, label, WidgetPlaceStore.forWidget(this, id))
            }
        }
        if (widgets.isEmpty()) {
            Toast.makeText(this, "Add a Weatherboard widget to your home screen first", Toast.LENGTH_LONG).show()
            return
        }
        val choices = widgets.map { (id, label, place) -> "$label · ${place.name} · #$id" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Choose widget to edit")
            .setItems(choices) { _, index ->
                val widgetId = widgets[index].first
                startActivity(
                    Intent(this, WeatherWidgetConfigureActivity::class.java)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildSettingsPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
            setBackgroundColor(BACKGROUND)
        }
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(label("‹", 34, WHITE, false).apply {
            gravity = Gravity.CENTER
            contentDescription = "Back"
            setOnClickListener { closeSettings() }
        }, LinearLayout.LayoutParams(dp(44), dp(54)))
        toolbar.addView(label("Settings", 23, WHITE, true), LinearLayout.LayoutParams(0, dp(54), 1f))
        pane.addView(toolbar)
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        settingsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(24))
        }
        scroll.addView(settingsContent, FrameLayout.LayoutParams(-1, -2))
        pane.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        renderSettingsRows()
        return pane
    }

    private fun renderSettingsRows() {
        if (!::settingsContent.isInitialized) return
        settingsContent.removeAllViews()
        settingsContent.addView(label("Forecast", 13, ACCENT, true).apply {
            setPadding(dp(2), dp(3), 0, dp(9))
        })
        addSettingsRow("Forecast source", "${activeProvider.source.name} · Choose provider") { chooseProvider() }
        addSettingsRow(
            "Severe alert provider",
            severeAlertProviderLabel(),
            ::chooseSevereAlertProvider
        )
        addSettingsRow("Temperature units", if (useFahrenheit) "Fahrenheit (°F)" else "Celsius (°C)") { toggleUnits() }
        settingsContent.addView(label("Layout", 13, ACCENT, true).apply {
            setPadding(dp(2), dp(12), 0, dp(9))
        })
        addSettingsToggle(
            "Side-by-side forecast",
            "Show Places and forecast together on wide screens in landscape",
            preferences.getBoolean("side_by_side", false),
            ::setSideBySideEnabled
        )
        settingsContent.addView(label("Widgets", 13, ACCENT, true).apply {
            setPadding(dp(2), dp(12), 0, dp(9))
        })
        addSettingsRow(
            "Widget options",
            "Edit each widget’s place, transparency, and date display",
            ::manageWidgetPlaces
        )
        settingsContent.addView(label("Notifications", 13, ACCENT, true).apply {
            setPadding(dp(2), dp(12), 0, dp(9))
        })
        addSettingsRow(
            "Notification place",
            "${notificationPlace().displayName} · Used for persistent weather and severe alerts",
            ::chooseNotificationPlace
        )
        addSettingsToggle(
            "Severe weather alerts",
            "Official alerts from the selected source; checked when forecasts refresh",
            preferences.getBoolean("severe_alerts", false),
            ::setSevereAlertsEnabled
        )
        addSettingsToggle(
            "Persistent weather notification",
            "Keep the chosen notification place’s latest forecast in the notification shade",
            preferences.getBoolean("persistent_notification", false),
            ::setPersistentNotificationEnabled
        )
        settingsContent.addView(label("Alert coverage: MeteoAlarm countries in Europe and the U.K.; U.S. alerts from NWS. Checks happen when forecasts refresh. Android notification permission is required on API 33 and newer.", 12, MUTED, false).apply {
            setPadding(dp(3), dp(8), dp(3), dp(4))
        })
    }

    private fun addSettingsRow(title: String, subtitle: String, onClick: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(PANEL, dp(3))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(label(title, 16, WHITE, true))
        card.addView(label(subtitle, 13, SUBTLE, false).apply { setPadding(0, dp(4), 0, 0) })
        settingsContent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun addSettingsToggle(title: String, subtitle: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(PANEL, dp(3))
            setPadding(dp(16), dp(11), dp(12), dp(11))
            isClickable = true
            isFocusable = true
        }
        val descriptions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        descriptions.addView(label(title, 16, WHITE, true))
        descriptions.addView(label(subtitle, 12, SUBTLE, false).apply { setPadding(0, dp(4), 0, 0) })
        card.addView(descriptions, LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply { isChecked = checked }
        toggle.setOnCheckedChangeListener { _, enabled -> onChanged(enabled) }
        card.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        card.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        settingsContent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun choosePlaceToRemove() {
        if (savedPlaces.size <= 1) {
            Toast.makeText(this, "Keep at least one place", Toast.LENGTH_SHORT).show()
            return
        }
        val places = savedPlaces.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Remove a place")
            .setItems(places.map { it.displayName }.toTypedArray()) { _, index -> removePlace(places[index]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun notificationPlace(): WeatherPlace {
        val savedKey = preferences.getString("notification_place", null)
        return savedPlaces.firstOrNull { placeKey(it) == savedKey } ?: selectedPlace
    }

    private fun chooseNotificationPlace() {
        val choices = savedPlaces.toTypedArray()
        val currentKey = placeKey(notificationPlace())
        AlertDialog.Builder(this)
            .setTitle("Notification place")
            .setSingleChoiceItems(choices.map { it.displayName }.toTypedArray(), choices.indexOfFirst { placeKey(it) == currentKey }) { dialog, which ->
                val place = choices[which]
                preferences.edit().putString("notification_place", placeKey(place)).apply()
                renderSettingsRows()
                dialog.dismiss()
                if (preferences.getBoolean("persistent_notification", false) ||
                    preferences.getBoolean("severe_alerts", false)) {
                    refreshPlaces(force = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun severeAlertProviderLabel(): String = when (preferences.getString("severe_alert_provider", "auto")) {
        "meteoalarm" -> "MeteoAlarm · Supported European countries only"
        "weather-gov" -> "National Weather Service · U.S. only"
        else -> "Automatic · MeteoAlarm in Europe, NWS in the U.S."
    }

    private fun chooseSevereAlertProvider() {
        val values = arrayOf("auto", "meteoalarm", "weather-gov")
        val labels = arrayOf(
            "Automatic for location",
            "MeteoAlarm (supported European countries)",
            "National Weather Service / NWS (United States)"
        )
        val current = values.indexOf(preferences.getString("severe_alert_provider", "auto")).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Severe alert provider")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                preferences.edit().putString("severe_alert_provider", values[which]).apply()
                renderSettingsRows()
                dialog.dismiss()
                if (preferences.getBoolean("severe_alerts", false)) refreshPlaces(force = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setSideBySideEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("side_by_side", enabled).apply()
        showDetailOnPhone = false
        buildScreen()
        refreshPlaceCards()
        forecasts[selectedKey()]?.let(::renderForecast)
        refreshPlaces()
        Toast.makeText(
            this,
            if (enabled) "Side-by-side enabled on wide landscape screens" else "Full-screen Places layout enabled",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun setSevereAlertsEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("severe_alerts", enabled).apply()
        if (!enabled) {
            WeatherNotifications.cancelSevereAlerts(this)
            Toast.makeText(this, "Severe alert notifications off", Toast.LENGTH_SHORT).show()
            return
        }
        requestNotificationPermissionIfNeeded()
        Toast.makeText(this, "Checks the selected official alert provider when forecasts refresh.", Toast.LENGTH_LONG).show()
        refreshPlaces(force = true)
    }

    private fun setPersistentNotificationEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("persistent_notification", enabled).apply()
        if (enabled) {
            requestNotificationPermissionIfNeeded()
            val forecast = forecasts[placeKey(notificationPlace())]
            if (forecast != null) {
                WeatherNotifications.updatePersistent(this, forecast, useFahrenheit)
            } else {
                refreshPlaces(force = true)
            }
            Toast.makeText(this, "Persistent weather notification on", Toast.LENGTH_SHORT).show()
        } else {
            WeatherNotifications.cancelPersistent(this)
            Toast.makeText(this, "Persistent weather notification off", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 501)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 501) {
            if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                preferences.edit().putBoolean("severe_alerts", false).putBoolean("persistent_notification", false).apply()
                WeatherNotifications.cancelPersistent(this)
                renderSettingsRows()
                Toast.makeText(this, "Allow notifications in Android settings to use weather notifications", Toast.LENGTH_LONG).show()
            } else {
                renderSettingsRows()
                refreshPlaces(force = true)
            }
        }
    }

    private fun chooseProvider() {
        val items = ProviderRegistry.all.map { "${it.source.name}\n${it.source.coverageNote}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Forecast source")
            .setSingleChoiceItems(items, ProviderRegistry.all.indexOfFirst { it.source.id == activeProvider.source.id }) { dialog, which ->
                activeProvider = ProviderRegistry.all[which]
                preferences.edit().putString("provider", activeProvider.source.id).apply()
                renderSettingsRows()
                forecasts.clear()
                dialog.dismiss()
                refreshPlaces(force = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleUnits() {
        useFahrenheit = !useFahrenheit
        preferences.edit().putBoolean("fahrenheit", useFahrenheit).apply()
        if (::detailUnitLabel.isInitialized) detailUnitLabel.text = if (useFahrenheit) "°F" else "°C"
        refreshPlaceCards()
        forecasts[selectedKey()]?.let(::renderForecast)
        renderSettingsRows()
        Toast.makeText(this, if (useFahrenheit) "Fahrenheit" else "Celsius", Toast.LENGTH_SHORT).show()
    }

    private fun promptForPlace() {
        val input = EditText(this).apply {
            hint = "City or postal code"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setTextColor(WHITE)
            setHintTextColor(SUBTLE)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Add a place")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val query = input.text.toString().trim()
                if (query.isBlank()) input.error = "Enter a city or postal code" else {
                    dialog.dismiss()
                    searchLocation(query)
                }
            }
        }
        dialog.show()
        input.requestFocus()
    }

    private fun searchLocation(query: String) {
        showBusy("Searching for places…")
        worker.execute {
            try {
                val results = repository.searchLocations(query)
                main.post {
                    showBusy(null)
                    if (results.isEmpty()) {
                        Toast.makeText(this, "No matching places found", Toast.LENGTH_SHORT).show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Choose a place")
                            .setItems(results.map { it.displayName }.toTypedArray()) { _, index ->
                                val place = results[index]
                                if (savedPlaces.none { placeKey(it) == placeKey(place) }) savedPlaces += place
                                selectedPlace = savedPlaces.first { placeKey(it) == placeKey(place) }
                                savePlaces()
                                showSelectedPlace()
                                refreshPlaces()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            } catch (error: Exception) {
                main.post {
                    showBusy(null)
                    Toast.makeText(this, "Place search failed: ${error.localizedMessage ?: "network error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun removePlace(place: WeatherPlace) {
        if (savedPlaces.size <= 1) {
            Toast.makeText(this, "Keep at least one place", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("Remove ${place.name} from Places?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                val removedSelected = placeKey(selectedPlace) == placeKey(place)
                val removedNotificationPlace = preferences.getString("notification_place", null) == placeKey(place)
                savedPlaces.removeAll { placeKey(it) == placeKey(place) }
                forecasts.remove(placeKey(place))
                if (removedSelected) selectedPlace = savedPlaces.first()
                if (removedNotificationPlace) {
                    preferences.edit().putString("notification_place", placeKey(selectedPlace)).apply()
                }
                savePlaces()
                refreshPlaceCards()
                showPlaces()
                Toast.makeText(this, "Removed ${place.name}", Toast.LENGTH_SHORT).show()
                if (removedSelected || removedNotificationPlace) refreshPlaces(force = true)
            }
            .show()
    }

    private fun refreshPlaces(force: Boolean = false) {
        val provider = activeProvider
        val places = savedPlaces.toList()
        val notificationKey = placeKey(notificationPlace())
        val token = ++requestToken
        showBusy("Loading ${provider.source.name}…")
        worker.execute {
            var lastError: Exception? = null
            for (place in places) {
                try {
                    val forecast = repository.load(provider, place)
                    if (placeKey(place) == notificationKey && preferences.getBoolean("severe_alerts", false)) {
                        runCatching {
                            alertRepository.activeFor(
                                place,
                                preferences.getString("severe_alert_provider", "auto") ?: "auto"
                            )
                        }
                            .onSuccess { alerts -> WeatherNotifications.notifyNewSevereAlerts(applicationContext, alerts) }
                    }
                    main.post {
                        if (token != requestToken || isFinishing) return@post
                        forecasts[placeKey(place)] = forecast
                        refreshPlaceCards()
                        if (placeKey(place) == notificationKey) {
                            WeatherNotifications.updatePersistent(this@MainActivity, forecast, useFahrenheit)
                        }
                        if (placeKey(place) == selectedKey()) {
                            renderForecast(forecast)
                            val widgetTemperature = "${formatTemperature(forecast.current.temperatureC)}°${if (useFahrenheit) "F" else "C"}"
                            val widgetCondition = WeatherCodes.description(forecast.current.weatherCode)
                            val widgetPalette = palette(forecast.current.weatherCode)
                            getSharedPreferences("notification_state", MODE_PRIVATE).edit()
                                .putString("widget_place", place.name)
                                .putString("widget_temperature", widgetTemperature)
                                .putString("widget_condition", widgetCondition)
                                .putString("widget_summary", "$widgetTemperature · $widgetCondition")
                                .putString("widget_glyph", WeatherCodes.glyph(forecast.current.weatherCode))
                                .putString("widget_rain", "☂ ${precipitationChance(forecast)}")
                                .putString("widget_local_time", localTime(forecast.current.timeMillis, place.timezone))
                                .putInt("widget_background", widgetPalette.background)
                                .putInt("widget_foreground", widgetPalette.foreground)
                                .putInt("widget_secondary", widgetPalette.secondary)
                                .apply()
                            WeatherWidgetProvider.refreshAll(this@MainActivity)
                        }
                    }
                } catch (error: Exception) {
                    lastError = error
                }
            }
            main.post {
                if (token != requestToken || isFinishing) return@post
                showBusy(null)
                if (forecasts[selectedKey()] == null) {
                    status.text = lastError?.localizedMessage ?: "Forecast unavailable · tap refresh to retry"
                    status.setTextColor(ERROR)
                } else {
                    status.text = "${places.size} ${if (places.size == 1) "place" else "places"} · ${activeProvider.source.name}"
                    status.setTextColor(SUBTLE)
                }
            }
        }
    }

    private fun showBusy(message: String?) {
        if (!::status.isInitialized) return
        progress.visibility = if (message == null) View.GONE else View.VISIBLE
        if (message != null) {
            status.text = message
            status.setTextColor(SUBTLE)
        }
    }

    private fun refreshPlaceCards() {
        if (!::placeList.isInitialized) return
        placeList.removeAllViews()
        val columns = if (splitLayout) 1 else when {
            resources.configuration.screenWidthDp >= 600 -> 3
            resources.configuration.screenWidthDp >= 420 -> 2
            else -> 1
        }
        fun makeTile(place: WeatherPlace): View {
            val tile = placeTile(place, forecasts[placeKey(place)])
            tile.setOnClickListener {
                selectedPlace = place
                preferences.edit().putString("selected_place", placeKey(place)).apply()
                showSelectedPlace()
                val current = forecasts[placeKey(place)]
                if (current == null) refreshPlaces() else renderForecast(current)
            }
            tile.setOnLongClickListener {
                val payload = ClipData.newPlainText("weather-place", placeKey(place))
                removeDropTarget.visibility = View.VISIBLE
                if (!it.startDragAndDrop(payload, View.DragShadowBuilder(it), null, 0)) {
                    removeDropTarget.visibility = View.GONE
                }
                true
            }
            tile.setOnDragListener { target, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DROP -> {
                        val fromKey = event.clipData?.getItemAt(0)?.text?.toString()
                        val from = savedPlaces.indexOfFirst { placeKey(it) == fromKey }
                        val to = savedPlaces.indexOfFirst { placeKey(it) == placeKey(place) }
                        if (from >= 0 && to >= 0 && from != to) {
                            val moved = savedPlaces.removeAt(from)
                            savedPlaces.add(to, moved)
                            savePlaces()
                            refreshPlaceCards()
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        removeDropTarget.visibility = View.GONE
                        true
                    }
                    else -> true
                }
            }
            return tile
        }
        savedPlaces.chunked(columns).forEach { placesInRow ->
            if (columns == 1) {
                placeList.addView(makeTile(placesInRow.first()))
            } else {
                val cardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                placesInRow.forEach { place ->
                    cardRow.addView(makeTile(place), LinearLayout.LayoutParams(0, dp(142), 1f).apply {
                        marginEnd = dp(7)
                        bottomMargin = dp(7)
                    })
                }
                repeat(columns - placesInRow.size) {
                    cardRow.addView(View(this), LinearLayout.LayoutParams(0, dp(142), 1f).apply { marginEnd = dp(7) })
                }
                placeList.addView(cardRow)
            }
        }
        if (savedPlaces.isEmpty()) {
            placeList.addView(label("Tap + to add a place", 16, SUBTLE, false).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(45), dp(20), dp(45))
            })
        }
    }

    private fun placeTile(place: WeatherPlace, forecast: ForecastSnapshot?): View {
        val code = forecast?.current?.weatherCode ?: 3
        val palette = palette(code)
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(palette.background, dp(3))
            setPadding(dp(21), dp(15), dp(19), dp(14))
            elevation = dp(1).toFloat()
        }
        val tileWidth = if (splitLayout) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.MATCH_PARENT
        val params = LinearLayout.LayoutParams(tileWidth, dp(142)).apply { bottomMargin = dp(13) }
        tile.layoutParams = params
        val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(place.name, 17, palette.foreground, true).apply { maxLines = 1 })
        val subtitle = forecast?.let { WeatherCodes.description(it.current.weatherCode) }
            ?: place.region.ifBlank { place.country }
        names.addView(label(subtitle, 13, palette.secondary, false).apply { setPadding(0, dp(2), 0, 0); maxLines = 1 })
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(label(WeatherCodes.glyph(code), 40, palette.foreground, false).apply {
            gravity = Gravity.CENTER
            setShadowLayer(dp(1).toFloat(), 0f, 0f, palette.secondary)
        }, LinearLayout.LayoutParams(dp(58), dp(50)))
        tile.addView(top)

        val bottom = row().apply { gravity = Gravity.BOTTOM; setPadding(0, dp(8), 0, 0) }
        val temperature = forecast?.let { "${formatTemperature(it.current.temperatureC)}°" } ?: "—°"
        bottom.addView(label(temperature, 37, palette.foreground, false).apply { includeFontPadding = false })
        bottom.addView(label("↘", 13, palette.secondary, true).apply { setPadding(dp(2), 0, dp(9), dp(4)) })
        val chance = forecast?.let { precipitationChance(it) } ?: "—%"
        bottom.addView(label("☂ $chance", 14, palette.secondary, true).apply { setPadding(0, 0, 0, dp(5)) })
        val localTime = forecast?.let { localTime(it.current.timeMillis, place.timezone) } ?: "--:--"
        bottom.addView(label(localTime, 14, palette.secondary, false).apply {
            gravity = Gravity.RIGHT or Gravity.BOTTOM
            setPadding(0, 0, dp(1), dp(5))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        tile.addView(bottom)
        return tile
    }

    private fun showSelectedPlace() {
        placeTitle.text = selectedPlace.name
        preferences.edit().putString("selected_place", placeKey(selectedPlace)).apply()
        refreshPlaceCards()
        if (!splitLayout) {
            showDetailOnPhone = true
            placesPane.visibility = View.GONE
            detailPane.visibility = View.VISIBLE
            fab.visibility = View.GONE
        }
        forecasts[selectedKey()]?.let(::renderForecast)
            ?: run { forecastContent.removeAllViews(); forecastContent.addView(label("Loading forecast…", 15, SUBTLE, false)) }
    }

    private fun showPlaces() {
        showDetailOnPhone = false
        placesPane.visibility = View.VISIBLE
        if (!splitLayout) detailPane.visibility = View.GONE
        fab.visibility = View.VISIBLE
    }

    private fun renderForecast(forecast: ForecastSnapshot) {
        placeTitle.text = forecast.place.name
        forecastContent.removeAllViews()
        val zone = runCatching { ZoneId.of(forecast.place.timezone) }.getOrDefault(ZoneId.systemDefault())
        val current = forecast.current
        val palette = palette(current.weatherCode)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(palette.background, dp(3))
            setPadding(dp(20), dp(16), dp(20), dp(17))
        }
        val heroTop = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(label(forecast.place.name, 18, palette.foreground, true))
        titleBlock.addView(label(forecast.place.region.ifBlank { forecast.place.country }, 13, palette.secondary, false).apply { setPadding(0, dp(2), 0, 0) })
        heroTop.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        heroTop.addView(label(WeatherCodes.glyph(current.weatherCode), 43, palette.foreground, false).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(58), dp(48)))
        hero.addView(heroTop)
        hero.addView(label(WeatherCodes.description(current.weatherCode), 14, palette.secondary, false).apply { setPadding(0, dp(8), 0, dp(2)) })
        val values = row().apply { gravity = Gravity.BOTTOM or Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        values.addView(label("${formatTemperature(current.temperatureC)}°", 46, palette.foreground, false).apply { includeFontPadding = false })
        values.addView(label("↘", 14, palette.secondary, true).apply { setPadding(dp(3), 0, dp(14), dp(6)) })
        values.addView(label("☂ ${precipitationChance(forecast)}", 14, palette.secondary, true).apply { setPadding(0, 0, dp(8), dp(7)) })
        values.addView(label(localTime(current.timeMillis, forecast.place.timezone), 14, palette.secondary, false).apply {
            gravity = Gravity.RIGHT or Gravity.BOTTOM
            setPadding(0, 0, 0, dp(7))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(values)
        forecastContent.addView(hero)

        val stats = row().apply {
            background = rounded(PANEL, dp(3))
            setPadding(dp(13), dp(12), dp(10), dp(12))
        }
        stats.addView(detailCell("FEELS LIKE", current.feelsLikeC?.let { "${formatTemperature(it)}°" } ?: "—"), LinearLayout.LayoutParams(0, -2, 1f))
        stats.addView(detailCell("WIND", current.windKmh?.let { "${it.roundToInt()} km/h" } ?: "—"), LinearLayout.LayoutParams(0, -2, 1f))
        stats.addView(detailCell("HUMIDITY", current.humidityPercent?.let { "$it%" } ?: "—"), LinearLayout.LayoutParams(0, -2, 1f))
        val statsParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) }
        forecastContent.addView(stats, statsParams)

        val next = forecast.hourly.firstOrNull()
        val rainText = next?.precipitationProbability?.let { if (it == 0) "No precipitation" else "$it% chance of precipitation" }
            ?: "${WeatherCodes.description(current.weatherCode)} expected"
        addTimelineBlock("Next Hour", rainText, WeatherCodes.glyph(next?.weatherCode ?: current.weatherCode))
        addTimelineBlock("Next 48 Hours", "${forecast.hourly.size} hourly forecast points", "☁")
        val week = forecast.daily.firstOrNull()
        addTimelineBlock("Next 7 Days", week?.let { "High ${formatTemperature(it.highC)}° · low ${formatTemperature(it.lowC)}°" } ?: "Daily forecast", "☀")

        addSectionHeader("Hourly forecast", "Next 24 hours")
        val hourScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val hourRow = row()
        forecast.hourly.take(24).forEachIndexed { index, point ->
            hourRow.addView(hourCard(point, index, zone), LinearLayout.LayoutParams(dp(75), dp(112)).apply { marginEnd = dp(7) })
        }
        hourScroll.addView(hourRow)
        forecastContent.addView(hourScroll)

        addSectionHeader("7 day forecast", "Daily outlook")
        forecast.daily.take(7).forEach { forecastContent.addView(dayCard(it)) }
        val stamp = Instant.ofEpochMilli(forecast.fetchedAtMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a", Locale.getDefault()))
        val cacheNote = when {
            forecast.staleCache -> " · saved data (refresh failed)"
            forecast.fromCache -> " · saved forecast"
            else -> ""
        }
        val source = ProviderRegistry.all.firstOrNull { it.source.id == forecast.providerId }?.source
        val attribution = label("${forecast.providerName} · Updated $stamp$cacheNote\n${source?.attribution.orEmpty()}", 11, MUTED, false).apply {
            setPadding(dp(3), dp(15), dp(3), dp(10))
            setOnClickListener { source?.let { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.attributionUrl))) } } }
        }
        forecastContent.addView(attribution)
    }

    private fun addTimelineBlock(title: String, subtitle: String, glyph: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val marker = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(3), dp(12), dp(3)) }
        marker.addView(label("●", 16, WHITE, true).apply { gravity = Gravity.CENTER })
        val line = View(this).apply { setBackgroundColor(Color.rgb(155, 155, 155)); visibility = View.VISIBLE }
        marker.addView(line, LinearLayout.LayoutParams(dp(2), dp(42)).apply { gravity = Gravity.CENTER })
        row.addView(marker, LinearLayout.LayoutParams(dp(30), dp(70)))
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(PANEL, dp(2))
            setPadding(dp(13), dp(10), dp(12), dp(10))
        }
        details.addView(label(glyph, 28, WHITE, false).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(40), dp(42)))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), 0, 0, 0) }
        text.addView(label(title, 14, WHITE, true))
        text.addView(label(subtitle, 11, SUBTLE, false).apply { setPadding(0, dp(2), 0, 0) })
        details.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(details, LinearLayout.LayoutParams(0, dp(62), 1f))
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
        forecastContent.addView(row, params)
    }

    private fun hourCard(point: WeatherPoint, index: Int, zone: ZoneId): View {
        val time = if (index == 0) "Now" else Instant.ofEpochMilli(point.timeMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("ha", Locale.getDefault())).lowercase(Locale.getDefault())
        val colors = palette(point.weatherCode)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(colors.background, dp(3))
            setPadding(dp(4), dp(7), dp(4), dp(7))
        }
        card.addView(label(time, 10, colors.secondary, true).apply { gravity = Gravity.CENTER })
        card.addView(label(WeatherCodes.glyph(point.weatherCode), 25, colors.foreground, false).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(3)) })
        card.addView(label("${formatTemperature(point.temperatureC)}°", 15, colors.foreground, true).apply { gravity = Gravity.CENTER })
        card.addView(label(point.precipitationProbability?.let { "$it%" }.orEmpty(), 10, colors.secondary, false).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) })
        return card
    }

    private fun dayCard(day: DailyForecast): View {
        val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
        val dayName = date?.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())) ?: day.date
        val dateLabel = date?.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())) ?: ""
        val colors = palette(day.weatherCode)
        val card = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(colors.background, dp(3))
            setPadding(dp(13), dp(9), dp(13), dp(9))
        }
        val dateColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dateColumn.addView(label(dayName, 14, colors.foreground, true))
        dateColumn.addView(label(dateLabel, 10, colors.secondary, false).apply { setPadding(0, dp(2), 0, 0) })
        card.addView(dateColumn, LinearLayout.LayoutParams(dp(55), -2))
        card.addView(label(WeatherCodes.glyph(day.weatherCode), 22, colors.foreground, false).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(42), dp(36)))
        card.addView(label(day.precipitationProbability?.let { "$it%" }.orEmpty(), 11, colors.secondary, false).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(40), -2))
        card.addView(label("${formatTemperature(day.lowC)}°", 14, colors.secondary, false).apply { gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(label("${formatTemperature(day.highC)}°", 16, colors.foreground, true).apply { gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(dp(48), -2))
        return card.apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) } }
    }

    private fun addSectionHeader(title: String, subtitle: String) {
        val header = row().apply { gravity = Gravity.BOTTOM; setPadding(dp(1), dp(16), dp(1), dp(8)) }
        header.addView(label(title, 14, WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(label(subtitle, 10, MUTED, false))
        forecastContent.addView(header)
    }

    private fun detailCell(title: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title, 9, MUTED, true).apply { letterSpacing = 0.04f })
        addView(label(value, 13, WHITE, true).apply { setPadding(0, dp(4), 0, 0) })
    }

    private fun savePlaces() {
        val array = JSONArray()
        savedPlaces.forEach { place ->
            array.put(JSONObject().apply {
                put("name", place.name); put("region", place.region); put("country", place.country)
                put("latitude", place.latitude); put("longitude", place.longitude); put("timezone", place.timezone)
            })
        }
        preferences.edit()
            .putString("saved_places", array.toString())
            .putString("selected_place", placeKey(selectedPlace))
            .putString("place_name", selectedPlace.name)
            .putString("place_region", selectedPlace.region)
            .putString("place_country", selectedPlace.country)
            .putString("place_lat", selectedPlace.latitude.toString())
            .putString("place_lon", selectedPlace.longitude.toString())
            .putString("place_timezone", selectedPlace.timezone)
            .apply()
    }

    private fun JSONObject.toPlace() = WeatherPlace(
        name = optString("name"), region = optString("region"), country = optString("country"),
        latitude = optDouble("latitude"), longitude = optDouble("longitude"), timezone = optString("timezone", "UTC")
    )

    private fun placeKey(place: WeatherPlace): String = String.format(Locale.US, "%.3f,%.3f", place.latitude, place.longitude)
    private fun selectedKey(): String = placeKey(selectedPlace)

    private fun precipitationChance(forecast: ForecastSnapshot): String =
        forecast.hourly.firstOrNull()?.precipitationProbability?.let { "$it%" } ?: "0%"

    private fun localTime(millis: Long, timezone: String): String {
        val zone = runCatching { ZoneId.of(timezone) }.getOrDefault(ZoneId.systemDefault())
        return Instant.ofEpochMilli(millis).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm", Locale.getDefault()))
    }

    private fun palette(code: Int): WeatherPalette = when (code) {
        0, 1 -> WeatherPalette(SUNNY, DARK_TEXT, DARK_SUBTEXT)
        2, 3, 45, 48 -> WeatherPalette(CLOUDY, WHITE, Color.rgb(236, 239, 243))
        in 51..67, in 80..82, in 95..99 -> WeatherPalette(RAINY, WHITE, Color.rgb(231, 238, 244))
        in 71..77, 85, 86 -> WeatherPalette(SNOWY, Color.rgb(35, 35, 35), Color.rgb(90, 90, 90))
        else -> WeatherPalette(CLOUDY, WHITE, Color.rgb(236, 239, 243))
    }

    private data class WeatherPalette(val background: Int, val foreground: Int, val secondary: Int)

    private fun formatTemperature(celsius: Double): Int =
        (if (useFahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius).roundToInt()

    private fun row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun label(text: String, size: Int, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = true
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private val BACKGROUND = Color.rgb(27, 27, 27)
        private val PANEL = Color.rgb(48, 48, 48)
        private val SUNNY = Color.rgb(237, 181, 87)
        private val CLOUDY = Color.rgb(128, 142, 158)
        private val RAINY = Color.rgb(68, 111, 154)
        private val SNOWY = Color.rgb(240, 240, 240)
        private val WHITE = Color.rgb(250, 250, 250)
        private val SUBTLE = Color.rgb(205, 205, 205)
        private val MUTED = Color.rgb(160, 160, 160)
        private val DARK_TEXT = Color.rgb(255, 255, 255)
        private val DARK_SUBTEXT = Color.rgb(255, 244, 221)
        private val ERROR = Color.rgb(255, 145, 135)
        private val ACCENT = Color.rgb(76, 175, 80)
        private fun london() = WeatherPlace("London", "England", "United Kingdom", 51.5072, -0.1276, "Europe/London")
    }
}
