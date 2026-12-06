package com.drivesync.car

import org.json.JSONArray
import org.json.JSONObject

/** What the phone shares (GET /state on the phone). */
data class Snapshot(
    val phone: String?,
    val location: Loc?,
    val media: Media?,
    val nav: Nav?,
    val destination: Dest?,
)

data class Loc(val lat: Double, val lng: Double, val speedKmh: Double?, val bearing: Float?, val ageMs: Long)

data class Media(
    val title: String,
    val artist: String,
    val album: String?,
    val playing: Boolean,
    val app: String?,
    val artUrl: String?,
    val artKey: String?,
) {
    /** Identifies the cover: changes when the song (and so the art) changes. */
    val artId: String? get() = artUrl ?: artKey
}

data class Nav(
    val nextTurn: String?,
    val distanceToTurn: String?,
    val eta: String?,
    val remainingDistance: String?,
    val remainingTime: String?,
)

data class Dest(val name: String, val lat: Double?, val lng: Double?)

object Snapshots {
    fun parse(json: String): Snapshot {
        val o = JSONObject(json)
        return Snapshot(
            phone = o.str("phone"),
            location = o.optJSONObject("location")?.let { l ->
                Loc(
                    lat = l.getDouble("lat"),
                    lng = l.getDouble("lng"),
                    speedKmh = l.num("speedKmh"),
                    bearing = l.num("bearing")?.toFloat(),
                    ageMs = l.optLong("ageMs", 0),
                )
            },
            media = o.optJSONObject("media")?.let { m ->
                Media(
                    title = m.str("title") ?: return@let null,
                    artist = m.str("artist") ?: "",
                    album = m.str("album"),
                    playing = m.optString("state") == "playing",
                    app = m.str("app"),
                    artUrl = m.str("artUrl")?.takeIf { it.startsWith("https://") },
                    artKey = m.str("artKey"),
                )
            },
            nav = o.optJSONObject("nav")?.takeIf { it.optBoolean("active") }?.let { n ->
                Nav(n.str("nextTurn"), n.str("distanceToTurn"), n.str("eta"), n.str("remainingDistance"), n.str("remainingTime"))
            },
            destination = o.optJSONObject("destination")?.let { d ->
                Dest(d.str("name") ?: return@let null, d.num("lat"), d.num("lng"))
            },
        )
    }

    /** Route line from an OSRM response (geometries=geojson) as lat/lng pairs. */
    fun parseOsrm(json: String): List<Pair<Double, Double>> {
        val routes = JSONObject(json).optJSONArray("routes") ?: return emptyList()
        if (routes.length() == 0) return emptyList()
        val coords: JSONArray = routes.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        return (0 until coords.length()).map { i ->
            val c = coords.getJSONArray(i)
            c.getDouble(1) to c.getDouble(0) // GeoJSON is [lng, lat]
        }
    }

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }
    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
}

/** Display helpers. */
object Format {
    fun speed(kmh: Double?): String = kmh?.let { if (it < 1.5) "0" else Math.round(it).toString() } ?: "–"

    /** "Turn right onto Main Blvd" -> keeps short; long Maps texts are cut at a word boundary. */
    fun shorten(text: String, max: Int): String {
        if (text.length <= max) return text
        val cut = text.take(max).substringBeforeLast(' ')
        return (if (cut.length > max / 2) cut else text.take(max)).trimEnd(',', ' ') + "…"
    }
}
