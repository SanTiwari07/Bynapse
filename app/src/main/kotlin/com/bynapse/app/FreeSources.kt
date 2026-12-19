package com.bynapse.app

import com.bynapse.core.CloudReply
import com.bynapse.core.CloudRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** Live answers with no key and no price: Open-Meteo for weather, Google News headlines for everything else. */
class FreeSources(private val get: (HttpUrl) -> String) {
    fun isWeather(request: CloudRequest) = WEATHER.containsMatchIn(request.text.value)
    fun weather(request: CloudRequest) = CloudReply(weather(request.text.value), 0.0, "Open-Meteo")
    fun news(request: CloudRequest) = CloudReply(news(request.text.value), 0.0, "Google News")

    private fun weather(question: String): String {
        val place = PLACE.findAll(question).map { match -> match.groupValues.drop(1).first { it.isNotEmpty() } }
            .filterNot { it.lowercase() in NOT_PLACES }.firstNotNullOfOrNull(::find) ?: HOME
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", "${place.latitude}").addQueryParameter("longitude", "${place.longitude}")
            .addQueryParameter("current", "temperature_2m,apparent_temperature,precipitation,weather_code")
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            .addQueryParameter("timezone", "auto").addQueryParameter("forecast_days", "2").build()
        val root = JSONObject(get(url))
        val now = root.getJSONObject("current")
        val days = root.getJSONObject("daily")
        fun day(name: String, i: Int) = days.getJSONArray(name).getDouble(i).toInt()
        fun summary(i: Int) = "${day("temperature_2m_min", i)} to ${day("temperature_2m_max", i)} degrees, ${day("precipitation_probability_max", i)} percent chance of rain"
        return "Weather in ${place.name} now: ${now.getDouble("temperature_2m").toInt()} degrees, ${sky(now.getInt("weather_code"))}. " +
            "Today ${summary(0)}. Tomorrow ${summary(1)}."
    }

    private fun find(name: String): Place? {
        val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", name).addQueryParameter("count", "1").addQueryParameter("countryCode", "IN").build()
        val found = JSONObject(get(url)).optJSONArray("results")?.optJSONObject(0) ?: return null
        return Place(found.getString("name"), found.getDouble("latitude"), found.getDouble("longitude"))
    }

    private fun news(question: String): String {
        val url = "https://news.google.com/rss/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", "$question when:7d").addQueryParameter("hl", "en-IN").addQueryParameter("gl", "IN").addQueryParameter("ceid", "IN:en").build()
        return ITEM.findAll(get(url)).take(5).joinToString("\n") { "${it.groupValues[1]} (${it.groupValues[2].take(16)})" }
            .replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").ifEmpty { "No results found." }
    }

    private fun sky(code: Int) = when (code) {
        0, 1 -> "clear sky"
        2 -> "partly cloudy"
        3 -> "cloudy"
        45, 48 -> "fog"
        in 51..67, in 80..82 -> "rain"
        in 71..77, 85, 86 -> "snow"
        else -> "thunderstorm"
    }

    private data class Place(val name: String, val latitude: Double, val longitude: Double)

    private companion object {
        val HOME = Place("Bengaluru", 12.97, 77.59)
        val WEATHER = Regex("""weather|mausam|temperature|\brain|baarish|barish|forecast|मौसम|तापमान|बारिश""", RegexOption.IGNORE_CASE)
        val PLACE = Regex("""\b(?:in|at)\s+(\p{L}+)|([\p{L}\p{M}]+)\s+(?:mein|me|ka|में|का)(?=\s|$)""", RegexOption.IGNORE_CASE)
        val NOT_PLACES = setOf("the", "my", "aaj", "kal", "abhi", "आज", "कल", "अभी")
        val ITEM = Regex("""<item>\s*<title>(.*?)</title>.*?<pubDate>(.*?)</pubDate>""", RegexOption.DOT_MATCHES_ALL)
    }
}
