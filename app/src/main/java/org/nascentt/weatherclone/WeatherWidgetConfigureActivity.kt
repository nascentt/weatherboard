package org.nascentt.weatherclone

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.SeekBar
import android.widget.TextView
import org.nascentt.weatherclone.data.WeatherPlace

class WeatherWidgetConfigureActivity : Activity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var places: List<WeatherPlace>
    private lateinit var picker: Spinner
    private lateinit var transparencySlider: SeekBar
    private lateinit var transparencyValue: TextView
    private lateinit var showDateCheckbox: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val result = intentForResult()
        setResult(RESULT_CANCELED, result)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        places = WidgetPlaceStore.availablePlaces(this)
        val selected = WidgetPlaceStore.forWidget(this, appWidgetId)
        val descriptions = places.map { it.displayName }
        picker = Spinner(this).apply {
            adapter = ArrayAdapter(this@WeatherWidgetConfigureActivity, android.R.layout.simple_spinner_item, descriptions).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(places.indexOfFirst { samePlace(it, selected) }.coerceAtLeast(0))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(Color.rgb(27, 27, 27))
        }
        root.addView(TextView(this).apply {
            text = "Weatherboard widget"
            textSize = 23f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Choose a saved place, background transparency, and whether to show the date."
            textSize = 14f
            setTextColor(Color.rgb(205, 205, 205))
            setPadding(0, dp(8), 0, dp(18))
        })
        root.addView(picker, LinearLayout.LayoutParams(-1, dp(52)))
        transparencyValue = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(18), 0, dp(2))
        }
        root.addView(transparencyValue)
        transparencySlider = SeekBar(this).apply {
            max = 100
            progress = WidgetPlaceStore.transparency(this@WeatherWidgetConfigureActivity, appWidgetId)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    transparencyValue.text = "Background transparency: $progress%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        transparencyValue.text = "Background transparency: ${transparencySlider.progress}%"
        root.addView(transparencySlider, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(TextView(this).apply {
            text = "0% = solid · 100% = fully transparent"
            textSize = 12f
            setTextColor(Color.rgb(180, 180, 180))
        })
        showDateCheckbox = CheckBox(this).apply {
            text = "Show date on this widget"
            textSize = 15f
            setTextColor(Color.WHITE)
            isChecked = WidgetPlaceStore.showDate(this@WeatherWidgetConfigureActivity, appWidgetId)
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(showDateCheckbox, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.RIGHT
            setPadding(0, dp(22), 0, 0)
        }
        actions.addView(Button(this).apply {
            text = "Cancel"
            setOnClickListener { finish() }
        })
        actions.addView(Button(this).apply {
            text = "Save widget"
            isAllCaps = false
            setOnClickListener { saveWidget() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun saveWidget() {
        val selected = places.getOrNull(picker.selectedItemPosition) ?: return
        WidgetPlaceStore.saveForWidget(
            this, appWidgetId, selected, transparencySlider.progress, showDateCheckbox.isChecked
        )
        WeatherWidgetProvider.updateWidget(this, appWidgetId)
        setResult(RESULT_OK, intentForResult())
        finish()
    }

    private fun intentForResult() = android.content.Intent().putExtra(
        AppWidgetManager.EXTRA_APPWIDGET_ID,
        appWidgetId
    )

    private fun samePlace(first: WeatherPlace, second: WeatherPlace): Boolean =
        kotlin.math.abs(first.latitude - second.latitude) < 0.0005 &&
            kotlin.math.abs(first.longitude - second.longitude) < 0.0005

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
