package com.drivesync.car

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.osmdroid.util.GeoPoint
import java.io.IOException

class CarPrefs(context: Context) {
    private val sp = context.getSharedPreferences("drivesync-car", Context.MODE_PRIVATE)
    var host: String? get() = sp.getString("host", null); set(v) = sp.edit().putString("host", v).apply()
    var manualHost: String? get() = sp.getString("manualHost", null); set(v) = sp.edit().putString("manualHost", v).apply()
    var token: String? get() = sp.getString("token", null); set(v) = sp.edit().putString("token", v).apply()
    var phone: String? get() = sp.getString("phone", null); set(v) = sp.edit().putString("phone", v).apply()
}

/**
 * Keeps the head unit in step with the phone: finds it, pairs, then reads its state about
 * once a second. Everything the screens show lives here as Compose state.
 */
class CarSession(context: Context, private val scope: CoroutineScope) {
    private val prefs = CarPrefs(context)
    private val link = PhoneLink(context)

    var paired by mutableStateOf(prefs.token != null)
        private set
    var phoneName by mutableStateOf(prefs.phone)
        private set
    /** Where a phone answered during the search (pairing screen). */
    var foundHost by mutableStateOf<String?>(null)
        private set
    var connected by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf<Snapshot?>(null)
        private set
    var art by mutableStateOf<ImageBitmap?>(null)
        private set
    var tint by mutableStateOf(Brass)
        private set
    var route by mutableStateOf<List<GeoPoint>>(emptyList())
        private set
    val track = mutableStateListOf<GeoPoint>()

    var pairBusy by mutableStateOf(false)
        private set
    var pairError by mutableStateOf<String?>(null)
        private set

    private var host: String? = prefs.host
    private var artId: String? = null
    private var routeKey: String? = null
    private var routeAt = 0L
    private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch { run() }
    }

    private suspend fun run() {
        var failures = 0
        while (scope.isActive) {
            val token = prefs.token
            val h = host
            if (token == null || h == null) {
                connected = false
                val found = link.discover(listOfNotNull(prefs.manualHost, prefs.host))
                foundHost = found?.first
                found?.let { phoneName = it.second }
                if (token != null && found != null) host = found.first
                else delay(2000)
                continue
            }
            try {
                val s = link.state(h, token)
                failures = 0
                connected = true
                snapshot = s
                if (prefs.host != h) prefs.host = h
                onSnapshot(s, h, token)
                delay(POLL_MS)
            } catch (e: PhoneLink.Unauthorized) {
                forget() // the phone forgot this display
            } catch (e: IOException) {
                if (++failures >= 3) {
                    connected = false
                    host = null // look again: the hotspot address can change
                }
                delay(1000)
            } catch (e: Exception) {
                delay(1000) // bad data from the phone: try again
            }
        }
    }

    fun pair(code: String, manualHost: String?) {
        val target = manualHost?.trim()?.takeIf { it.isNotEmpty() } ?: foundHost
        if (target == null) {
            pairError = "Phone not found yet. Is this screen connected to the phone's hotspot?"
            return
        }
        prefs.manualHost = manualHost?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch {
            pairBusy = true
            pairError = null
            try {
                val token = link.pair(target, code)
                val name = link.hello(target) ?: phoneName
                prefs.token = token
                prefs.host = target
                prefs.phone = name
                host = target
                phoneName = name
                paired = true
            } catch (e: PhoneLink.WrongCode) {
                pairError = "That code didn't match. Check the code on your phone (it changes each time)."
            } catch (e: IOException) {
                pairError = "Couldn't reach the phone at $target."
            } finally {
                pairBusy = false
            }
        }
    }

    fun forget() {
        prefs.token = null
        paired = false
        connected = false
        snapshot = null
        art = null
        artId = null
        track.clear()
        route = emptyList()
    }

    fun command(cmd: String) {
        val h = host ?: return
        val t = prefs.token ?: return
        scope.launch { link.command(h, t, cmd) }
    }

    private fun onSnapshot(s: Snapshot, h: String, token: String) {
        // album art: load once per song, Spotify's large cover first, the phone's copy otherwise
        val media = s.media
        val id = media?.artId
        if (id != artId) {
            artId = id
            if (media == null || id == null) {
                art = null
            } else scope.launch {
                val bmp = media.artUrl?.let { link.webImage(it) } ?: link.art(h, token)
                if (artId == id && bmp != null) {
                    art = bmp.asImageBitmap()
                    tint = withContext(Dispatchers.Default) { tintOf(bmp) }
                }
            }
        }

        // the trail behind the car
        s.location?.takeIf { it.ageMs < 30_000 }?.let { l ->
            val p = GeoPoint(l.lat, l.lng)
            val last = track.lastOrNull()
            if (last == null || last.distanceToAsDouble(p) > 8) {
                track.add(p)
                if (track.size > MAX_TRACK) track.removeRange(0, track.size - MAX_TRACK)
            }
        }

        // route to the destination (OSRM, free): when the destination changes, then every 2 minutes
        val d = s.destination
        val loc = s.location
        if (d?.lat == null || d.lng == null || loc == null) {
            if (d == null) { route = emptyList(); routeKey = null }
        } else {
            val key = "${d.lat},${d.lng}"
            val now = System.currentTimeMillis()
            if (key != routeKey || now - routeAt > 120_000) {
                routeKey = key
                routeAt = now
                scope.launch { fetchRoute(loc, d.lat, d.lng)?.let { route = it } }
            }
        }
    }

    private suspend fun fetchRoute(from: Loc, lat: Double, lng: Double): List<GeoPoint>? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://router.project-osrm.org/route/v1/driving/${from.lng},${from.lat};$lng,$lat?overview=full&geometries=geojson"
            link.web.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) null else Snapshots.parseOsrm(r.body!!.string()).map { GeoPoint(it.first, it.second) }
            }
        }.getOrNull()
    }

    companion object {
        private const val POLL_MS = 700L
        private const val MAX_TRACK = 900

        /** A soft, light accent colour taken from the album art (for the ambient glow). */
        fun tintOf(bmp: Bitmap): Color {
            val small = Bitmap.createScaledBitmap(bmp, 24, 24, true)
            var r = 0.0; var g = 0.0; var b = 0.0; var w = 0.0
            val hsv = FloatArray(3)
            for (x in 0 until 24) for (y in 0 until 24) {
                val c = small.getPixel(x, y)
                AColor.colorToHSV(c, hsv)
                val weight = 0.15 + hsv[1] * hsv[2] // favour colourful pixels
                r += AColor.red(c) * weight; g += AColor.green(c) * weight; b += AColor.blue(c) * weight; w += weight
            }
            AColor.colorToHSV(AColor.rgb((r / w).toInt(), (g / w).toInt(), (b / w).toInt()), hsv)
            hsv[1] = hsv[1].coerceIn(0.18f, 0.6f)
            hsv[2] = hsv[2].coerceIn(0.62f, 0.9f)
            return Color(AColor.HSVToColor(hsv))
        }
    }
}
