package com.drivesync.car

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

/** OpenStreetMap with the route, the trail and the car, styled dark to match the app. Follows the car. */
@Composable
fun MapPane(location: Loc?, route: List<GeoPoint>, track: List<GeoPoint>, destination: Dest?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val holder = remember { MapHolder(context) }
    DisposableEffect(Unit) {
        holder.map.onResume()
        onDispose {
            holder.map.onPause()
            holder.map.onDetach()
        }
    }
    AndroidView(factory = { holder.map }, modifier = modifier, update = { holder.update(location, route, track, destination) })
}

private class MapHolder(context: Context) {
    private val density = context.resources.displayMetrics.density
    private var lastTouch = 0L
    private var arrowBearing = Float.NaN

    init {
        Configuration.getInstance().apply {
            userAgentValue = "${context.packageName}/0.1"
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024 // keep up to ~300 MB of tiles for poor signal
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    val map = MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        isTilesScaledToDpi = true
        minZoomLevel = 4.0
        maxZoomLevel = 19.0
        controller.setZoom(16.0)
        overlayManager.tilesOverlay.setColorFilter(darkTiles())
        overlayManager.tilesOverlay.loadingBackgroundColor = 0xFF14120F.toInt()
        overlayManager.tilesOverlay.loadingLineColor = 0xFF1E1B17.toInt()
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) lastTouch = SystemClock.elapsedRealtime()
            false
        }
    }

    private val trackLine = Polyline(map).apply {
        outlinePaint.color = 0x66F3EDE2
        outlinePaint.strokeWidth = 5 * density
        outlinePaint.strokeCap = Paint.Cap.ROUND
        setInfoWindow(null)
    }
    private val routeLine = Polyline(map).apply {
        outlinePaint.color = 0xFFC9A96E.toInt()
        outlinePaint.strokeWidth = 7 * density
        outlinePaint.strokeCap = Paint.Cap.ROUND
        outlinePaint.strokeJoin = Paint.Join.ROUND
        setInfoWindow(null)
    }
    private val destMarker = Marker(map).apply {
        icon = BitmapDrawable(context.resources, dot(0xFFE2C894.toInt(), 0xFF0C0B0A.toInt()))
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setInfoWindow(null)
        isEnabled = false
    }
    private val car = Marker(map).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setInfoWindow(null)
        isEnabled = false
    }

    init {
        map.overlays.addAll(listOf(trackLine, routeLine, destMarker, car))
    }

    fun update(location: Loc?, route: List<GeoPoint>, track: List<GeoPoint>, destination: Dest?) {
        trackLine.setPoints(track)
        routeLine.setPoints(route)
        val dLat = destination?.lat
        val dLng = destination?.lng
        destMarker.isEnabled = dLat != null && dLng != null
        if (dLat != null && dLng != null) destMarker.position = GeoPoint(dLat, dLng)

        if (location != null) {
            val p = GeoPoint(location.lat, location.lng)
            car.isEnabled = true
            car.position = p
            val bearing = location.bearing?.takeIf { (location.speedKmh ?: 0.0) > 3 } ?: arrowBearing.takeIf { !it.isNaN() } ?: 0f
            if (arrowBearing.isNaN() || angleDiff(bearing, arrowBearing) > 3) {
                arrowBearing = bearing
                car.icon = BitmapDrawable(map.resources, arrow(bearing))
            }
            // follow the car unless the driver moved the map in the last 15 s
            if (SystemClock.elapsedRealtime() - lastTouch > 15_000) {
                val speed = location.speedKmh ?: 0.0
                val zoom = when { speed > 80 -> 15.0; speed > 40 -> 16.0; else -> 17.0 }
                if (kotlin.math.abs(map.zoomLevelDouble - zoom) > 0.4) map.controller.animateTo(p, zoom, 800L)
                else map.controller.animateTo(p)
            }
        } else {
            car.isEnabled = false
        }
        map.invalidate()
    }

    private fun angleDiff(a: Float, b: Float): Float {
        val d = kotlin.math.abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** Ivory arrow on a brass disc, rotated to the direction of travel. */
    private fun arrow(bearing: Float): Bitmap {
        val size = (46 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val half = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x33C9A96E
        c.drawCircle(half, half, half, paint)
        paint.color = 0xFFC9A96E.toInt()
        c.drawCircle(half, half, half * 0.62f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        paint.color = 0xFF0C0B0A.toInt()
        c.drawCircle(half, half, half * 0.62f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFF3EDE2.toInt()
        c.save()
        c.rotate(bearing, half, half)
        val r = half * 0.42f
        c.drawPath(Path().apply {
            moveTo(half, half - r)
            lineTo(half + r * 0.72f, half + r * 0.8f)
            lineTo(half, half + r * 0.4f)
            lineTo(half - r * 0.72f, half + r * 0.8f)
            close()
        }, paint)
        c.restore()
        return bmp
    }

    private fun dot(fill: Int, ring: Int): Bitmap {
        val size = (22 * density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = ring
        c.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.color = fill
        c.drawCircle(size / 2f, size / 2f, size / 2f - 3 * density, paint)
        return bmp
    }

    /** Turns the standard light OSM tiles into a warm, dark map: invert, desaturate, tone down. */
    private fun darkTiles(): ColorMatrixColorFilter {
        val m = ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ))
        m.postConcat(ColorMatrix().apply { setSaturation(0.2f) })
        m.postConcat(ColorMatrix(floatArrayOf(
            0.80f, 0f, 0f, 0f, 6f,
            0f, 0.76f, 0f, 0f, 4f,
            0f, 0f, 0.70f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )))
        return ColorMatrixColorFilter(m)
    }
}
