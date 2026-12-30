package com.mikevols.star

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Weather, news and facts for the live voice, from places that need no key and no money. Google's own search can't be
 * used on a free key: just asking for it makes Google refuse the whole call ("You exceeded your current quota").
 */
class FreeWeb(private val town: () -> String, private val get: (String) -> String = ::fetch) {
    companion object {
        val NAMES = setOf("weather", "news", "look_up")
        fun definitions(): JSONArray = JSONArray()
            .put(def("weather", "The weather now and for the next 7 days.", "place", "Town and state, e.g. 'Mobile, Alabama'. Leave out for where Bone is.", false))
            .put(def("news", "Latest news headlines, newest events and sports results. Good for anything that happened recently.", "topic", "What about, in a few words, e.g. 'Saints score'. Leave out for the top stories.", false))
            .put(def("look_up", "Look up a fact in the encyclopedia: people, places, things, history, how something works. Not for prices, store hours or brand-new events.", "subject", "What to look up, in a few words.", true))
        private fun def(name: String, what: String, arg: String, about: String, need: Boolean) = JSONObject().put("name", name).put("description", what)
            .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put(arg, JSONObject().put("type", "STRING").put("description", about)))
                .apply { if (need) put("required", JSONArray().put(arg)) })

        private fun fetch(url: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 6000
            c.setRequestProperty("User-Agent", "StarAssistant/1.0 (personal Android app; github.com/mikevols4200/star)")
            if (c.responseCode !in 200..299) throw Exception("error ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        }
        private fun q(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun sky(code: Int) = when (code) {
            0 -> "clear"; 1 -> "mostly clear"; 2 -> "partly cloudy"; 3 -> "cloudy"; 45, 48 -> "fog"
            in 51..57 -> "drizzle"; in 61..67 -> "rain"; in 71..77 -> "snow"; in 80..82 -> "showers"; 85, 86 -> "snow showers"; in 95..99 -> "thunderstorms"; else -> "unknown sky"
        }
        private fun plain(s: String) = s.replace(Regex("<!\\[CDATA\\[|]]>|<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").trim()
    }

    fun run(name: String, a: JSONObject): String = try {
        when (name) { "weather" -> weather(a.optString("place")); "news" -> news(a.optString("topic")); else -> lookUp(a.optString("subject")) }
    } catch (e: Exception) { "That lookup didn't go through (${e.message ?: e.javaClass.simpleName}). Tell him so; don't guess." }

    private fun weather(place: String): String {
        val where = place.ifBlank { town() }.ifBlank { return "I don't know what town he's in. Ask him." }
        val parts = where.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val found = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=${q(parts[0])}&count=20&language=en&format=json")).optJSONArray("results") ?: return "No place called '$where' found."
        val all = (0 until found.length()).map { found.getJSONObject(it) }
        val hit = parts.getOrNull(1)?.let { st -> all.firstOrNull { it.optString("admin1").equals(st, true) || it.optString("country").equals(st, true) || abbreviated(it.optString("admin1"), st) } } ?: all.first()
        val w = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=${hit.getDouble("latitude")}&longitude=${hit.getDouble("longitude")}" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=auto&forecast_days=7"))
        val n = w.getJSONObject("current"); val d = w.getJSONObject("daily"); val days = d.getJSONArray("time")
        val sb = StringBuilder("${hit.optString("name")}, ${hit.optString("admin1")}. Now: ${n.optDouble("temperature_2m").toInt()} degrees, feels like ${n.optDouble("apparent_temperature").toInt()}, ${sky(n.optInt("weather_code", -1))}, wind ${n.optDouble("wind_speed_10m").toInt()} mph.\n")
        for (i in 0 until days.length()) sb.append("${days.getString(i)}: high ${d.getJSONArray("temperature_2m_max").optDouble(i).toInt()}, low ${d.getJSONArray("temperature_2m_min").optDouble(i).toInt()}, ${sky(d.getJSONArray("weather_code").optInt(i, -1))}, rain chance ${d.getJSONArray("precipitation_probability_max").optInt(i)}%\n")
        return sb.toString().trim()
    }
    /** "FL" for Florida, "NC" for North Carolina. */
    private fun abbreviated(state: String, s: String): Boolean {
        if (s.length != 2 || state.isBlank()) return false
        val codes = "Alabama AL Alaska AK Arizona AZ Arkansas AR California CA Colorado CO Connecticut CT Delaware DE Florida FL Georgia GA Hawaii HI Idaho ID Illinois IL Indiana IN Iowa IA Kansas KS Kentucky KY Louisiana LA Maine ME Maryland MD Massachusetts MA Michigan MI Minnesota MN Mississippi MS Missouri MO Montana MT Nebraska NE Nevada NV New_Hampshire NH New_Jersey NJ New_Mexico NM New_York NY North_Carolina NC North_Dakota ND Ohio OH Oklahoma OK Oregon OR Pennsylvania PA Rhode_Island RI South_Carolina SC South_Dakota SD Tennessee TN Texas TX Utah UT Vermont VT Virginia VA Washington WA West_Virginia WV Wisconsin WI Wyoming WY".split(" ").chunked(2)
        return codes.any { it[0].replace('_', ' ').equals(state, true) && it[1].equals(s, true) }
    }

    private fun news(topic: String): String {
        val tail = "hl=en-US&gl=US&ceid=US:en"
        val x = get(if (topic.isBlank()) "https://news.google.com/rss?$tail" else "https://news.google.com/rss/search?q=${q(topic)}&$tail")
        val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(x).take(10).map { m ->
            fun tag(t: String) = Regex("<$t[^>]*>(.*?)</$t>", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[1])?.groupValues?.get(1)?.let(::plain).orEmpty()
            "- ${tag("title")} (${tag("pubDate")})" }.toList()
        return if (items.isEmpty()) "No news found on that." else "Headlines with dates. Only headlines, so don't make up details:\n" + items.joinToString("\n")
    }

    private fun lookUp(subject: String): String {
        if (subject.isBlank()) return "Nothing to look up."
        val pages = JSONObject(get("https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=3&gsrsearch=${q(subject)}&prop=extracts&exintro=1&explaintext=1&exchars=1200&exlimit=max"))
            .optJSONObject("query")?.optJSONObject("pages") ?: return "Nothing found on that."
        return pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index", 99) }.joinToString("\n\n") { it.optString("title") + ": " + it.optString("extract").trim() }
    }
}
