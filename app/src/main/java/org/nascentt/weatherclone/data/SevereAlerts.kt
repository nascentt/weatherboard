package org.nascentt.weatherclone.data

import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Official weather warnings surfaced for the selected notification place. */
data class SevereWeatherAlert(
    val id: String,
    val placeName: String,
    val headline: String,
    val severity: String,
    val description: String,
    val instruction: String,
    val source: String,
    val expires: String?
)

class SevereAlertRepository {
    fun activeFor(place: WeatherPlace, providerId: String = "auto"): List<SevereWeatherAlert> =
        when (SevereAlertProviderSelection.resolve(place.country, providerId)) {
            "meteoalarm" -> meteoAlarm(place)
            "weather-gov" -> weatherGov(place)
            else -> emptyList()
        }

    private fun meteoAlarm(place: WeatherPlace): List<SevereWeatherAlert> {
        val slug = MeteoAlarmFeed.slugFor(place.country) ?: return emptyList()
        val connection = URL("https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-$slug")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 25_000
        connection.setRequestProperty("Accept", "application/atom+xml, application/xml;q=0.9")
        connection.setRequestProperty("User-Agent", "Weatherboard/1.0.0 (Android; package=org.nascentt.weatherclone)")
        val xml = try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("MeteoAlarm returned HTTP $status")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
        return MeteoAlarmFeed.parse(xml, place)
    }

    private fun weatherGov(place: WeatherPlace): List<SevereWeatherAlert> {
        val url = "https://api.weather.gov/alerts/active?point=${place.latitude},${place.longitude}"
        val features = JSONObject(HttpJson.get(url, "Weatherboard/1.0.0 (Android; package=org.nascentt.weatherclone)"))
            .optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { index ->
            val feature = features.optJSONObject(index) ?: return@mapNotNull null
            val properties = feature.optJSONObject("properties") ?: return@mapNotNull null
            val severity = properties.optString("severity").lowercase(Locale.ROOT)
            if (severity !in setOf("severe", "extreme") || properties.optString("status") != "Actual") return@mapNotNull null
            SevereWeatherAlert(
                id = properties.optString("id").ifBlank { feature.optString("id").ifBlank { properties.optString("@id") } },
                placeName = place.name,
                headline = properties.optString("headline").ifBlank { properties.optString("event", "Severe weather alert") },
                severity = severity,
                description = properties.optString("description"),
                instruction = properties.optString("instruction"),
                source = "U.S. National Weather Service",
                expires = properties.optString("expires").takeIf(String::isNotBlank)
            )
        }
    }
}

/** Resolves explicit alert-provider choices while preventing cross-coverage requests. */
internal object SevereAlertProviderSelection {
    fun resolve(country: String, requested: String): String {
        val normalized = country.trim().lowercase(Locale.ROOT)
        val isUnitedStates = normalized.contains("united states") || normalized == "usa" || normalized == "us"
        return when (requested.lowercase(Locale.ROOT)) {
            "meteoalarm" -> if (MeteoAlarmFeed.slugFor(country) != null) "meteoalarm" else "none"
            "weather-gov" -> if (isUnitedStates) "weather-gov" else "none"
            else -> when {
                isUnitedStates -> "weather-gov"
                MeteoAlarmFeed.slugFor(country) != null -> "meteoalarm"
                else -> "none"
            }
        }
    }
}

/** Public country Atom feeds from MeteoAlarm; the EDR locations API is token-protected. */
internal object MeteoAlarmFeed {
    private val countrySlugs = mapOf(
        "austria" to "austria", "belgium" to "belgium", "croatia" to "croatia", "cyprus" to "cyprus",
        "czech republic" to "czech-republic", "czechia" to "czech-republic", "denmark" to "denmark",
        "estonia" to "estonia", "finland" to "finland", "france" to "france", "germany" to "germany",
        "deutschland" to "germany", "greece" to "greece", "hungary" to "hungary", "iceland" to "iceland",
        "ireland" to "ireland", "italy" to "italy", "latvia" to "latvia", "lithuania" to "lithuania",
        "luxembourg" to "luxembourg", "malta" to "malta", "montenegro" to "montenegro",
        "netherlands" to "netherlands", "the netherlands" to "netherlands", "norway" to "norway",
        "poland" to "poland", "portugal" to "portugal", "serbia" to "serbia",
        "north macedonia" to "north-macedonia", "romania" to "romania", "slovakia" to "slovakia",
        "slovenia" to "slovenia", "spain" to "spain", "sweden" to "sweden", "switzerland" to "switzerland",
        "united kingdom" to "united-kingdom", "uk" to "united-kingdom", "great britain" to "united-kingdom"
    )

    fun slugFor(country: String): String? = countrySlugs[country.trim().lowercase(Locale.ROOT)]

    fun parse(xml: String, place: WeatherPlace): List<SevereWeatherAlert> {
        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())
        val entries = mutableListOf<FeedEntry>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "entry") {
                readEntry(parser)?.let(entries::add)
            }
        }
        val now = System.currentTimeMillis()
        return entries.mapNotNull { entry ->
            val expiryMillis = entry.expires?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            if (!entry.actual || expiryMillis?.let { it <= now } == true || !entry.matches(place)) return@mapNotNull null
            val severity = entry.severity.lowercase(Locale.ROOT)
            if (severity !in setOf("minor", "moderate", "severe", "extreme")) return@mapNotNull null
            SevereWeatherAlert(
                id = entry.id.ifBlank { "meteoalarm-${entry.area}-${entry.headline}" },
                placeName = entry.area.ifBlank { place.name },
                headline = entry.headline.ifBlank { entry.event.ifBlank { "Weather warning" } },
                severity = severity,
                description = entry.event,
                instruction = "",
                source = "MeteoAlarm / European national weather services",
                expires = entry.expires
            )
        }
    }

    private fun readEntry(parser: XmlPullParser): FeedEntry? {
        val entry = FeedEntry()
        val entryDepth = parser.depth
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.END_TAG && parser.depth == entryDepth && parser.name.substringAfter(':') == "entry") break
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name.substringAfter(':')) {
                "areaDesc" -> entry.area = parser.nextText()
                "event" -> entry.event = parser.nextText()
                "severity" -> entry.severity = parser.nextText()
                "expires" -> entry.expires = parser.nextText()
                "identifier" -> entry.id = parser.nextText()
                "status" -> entry.actual = parser.nextText().equals("Actual", true)
                "polygon" -> entry.polygon = parser.nextText()
                "title" -> entry.headline = parser.nextText()
            }
        }
        return entry.takeIf { it.area.isNotBlank() || it.headline.isNotBlank() }
    }

    private class FeedEntry {
        var id = ""
        var area = ""
        var event = ""
        var severity = ""
        var expires: String? = null
        var headline = ""
        var polygon: String? = null
        var actual = true

        fun matches(place: WeatherPlace): Boolean {
            val coords = polygon?.trim()?.split(Regex("\\s+"))?.mapNotNull { pair ->
                val values = pair.split(',')
                if (values.size < 2) null else runCatching { values[0].toDouble() to values[1].toDouble() }.getOrNull()
            }.orEmpty()
            if (coords.size >= 3 && containsPoint(coords, place.latitude, place.longitude)) return true
            val area = area.lowercase(Locale.ROOT)
            val terms = listOf(place.name, place.region).filter { it.isNotBlank() }.map { it.lowercase(Locale.ROOT) }
            return terms.any { term -> term.length >= 3 && area.contains(term) }
        }
    }

    private fun containsPoint(points: List<Pair<Double, Double>>, latitude: Double, longitude: Double): Boolean {
        var inside = false
        var j = points.lastIndex
        for (i in points.indices) {
            val (latI, lonI) = points[i]
            val (latJ, lonJ) = points[j]
            if ((lonI > longitude) != (lonJ > longitude) &&
                latitude < (latJ - latI) * (longitude - lonI) / (lonJ - lonI) + latI) inside = !inside
            j = i
        }
        return inside
    }
}
