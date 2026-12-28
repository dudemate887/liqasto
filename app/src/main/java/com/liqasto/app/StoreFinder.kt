package com.liqasto.app

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class Store(
    val name: String?,
    val address: String?,
    val openingHours: String?,
    val lat: Double,
    val lon: Double,
) {
    /** Null when the hours are missing or written in a way we can't read. */
    val schedule: OpeningHours? = openingHours?.let { OpeningHours.parse(it) }
}

/** Every known store within [radius] metres of [lat], [lon]. */
class SearchResult(val lat: Double, val lon: Double, val radius: Float, val stores: List<Store>)

/** Finds liquor stores in OpenStreetMap through the free Overpass API. */
object StoreFinder {
    // To also include e.g. wine shops, change this to: ["shop"~"^(alcohol|wine)$"]
    private const val FILTER = """["shop"="alcohol"]"""

    private val RADII = listOf(2_000, 10_000, 50_000)
    val MAX_RADIUS = RADII.last().toFloat()

    // Keep widening until there are a few stores to choose from.
    private const val ENOUGH = 5

    // The second server is only used when the first one fails.
    private val SERVERS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    /**
     * Widens the search until there are enough stores that are [suitable].
     * Blocks, so call it off the main thread.
     */
    fun search(
        lat: Double,
        lon: Double,
        suitable: (Store) -> Boolean,
        query: (Double, Double, Int) -> List<Store> = ::query,
    ): SearchResult {
        var best: SearchResult? = null
        for (radius in RADII) {
            try {
                best = SearchResult(lat, lon, radius.toFloat(), query(lat, lon, radius))
            } catch (e: IOException) {
                // A smaller search that found something is still a good answer.
                if (best != null && best.stores.any(suitable)) return best
                throw e
            }
            if (best.stores.count(suitable) >= ENOUGH) break
        }
        return best!!
    }

    private fun query(lat: Double, lon: Double, radius: Int): List<Store> {
        // Locale.ROOT: many languages would otherwise write 54,68 instead of 54.68
        val around = String.format(Locale.ROOT, "(around:%d,%.5f,%.5f)", radius, lat, lon)
        val query = "[out:json][timeout:20];nwr$FILTER$around;out center;"
        var failure: Exception? = null
        for (server in SERVERS) {
            try {
                return parse(post(server, query))
            } catch (e: Exception) {
                failure = e
            }
        }
        throw IOException("All servers failed", failure)
    }

    private fun post(server: String, query: String): String {
        val connection = URL(server).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 25_000
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", "Liqasto/1.0 (Android)")
            connection.outputStream.use {
                it.write("data=${URLEncoder.encode(query, "UTF-8")}".toByteArray())
            }
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(json: String): List<Store> {
        val root = JSONObject(json)
        // Overpass reports timeouts as a "remark" in an otherwise successful, empty answer.
        if (root.optString("remark").contains("error")) throw IOException(root.getString("remark"))

        val elements = root.getJSONArray("elements")
        return (0 until elements.length()).mapNotNull { i ->
            val element = elements.getJSONObject(i)
            // Points have their own position; buildings have a "center" instead.
            val position = if (element.has("lat")) element else element.optJSONObject("center")
            val tags = element.optJSONObject("tags") ?: JSONObject()
            fun tag(key: String) = tags.optString(key).ifBlank { null }
            position?.let {
                Store(
                    name = tag("name") ?: tag("brand"),
                    address = tag("addr:street")?.let { street ->
                        listOfNotNull(street, tag("addr:housenumber")).joinToString(" ")
                    },
                    openingHours = tag("opening_hours"),
                    lat = it.getDouble("lat"),
                    lon = it.getDouble("lon"),
                )
            }
        }
    }
}
