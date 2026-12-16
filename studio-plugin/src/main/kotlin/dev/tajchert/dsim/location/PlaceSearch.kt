package dev.tajchert.dsim.location

import com.google.gson.JsonParser
import com.intellij.util.io.HttpRequests
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class SearchResult(val name: String, val pos: LatLon)

/**
 * Place search via OpenStreetMap Nominatim: one request per user search (their usage policy allows
 * occasional interactive lookups with an identifying User-Agent). Blocking: call off the EDT.
 */
object PlaceSearch {
    fun search(query: String): SearchResult? {
        val q = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val body = HttpRequests.request("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=$q")
            .userAgent(TileCache.USER_AGENT)
            .connectTimeout(10_000)
            .readTimeout(10_000)
            .readString()
        return parse(body)
    }

    /** First result of a Nominatim jsonv2 response, or null. */
    fun parse(json: String): SearchResult? {
        val arr = JsonParser.parseString(json).takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val o = arr.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val lat = o.get("lat")?.asString?.toDoubleOrNull() ?: return null
        val lon = o.get("lon")?.asString?.toDoubleOrNull() ?: return null
        val name = o.get("display_name")?.asString ?: o.get("name")?.asString ?: LatLon(lat, lon).format()
        return SearchResult(name, LatLon(lat, lon)).takeIf { it.pos.isValid }
    }
}
