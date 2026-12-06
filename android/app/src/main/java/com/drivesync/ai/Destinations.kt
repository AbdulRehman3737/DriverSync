package com.drivesync.ai

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.LocationManager

/** Turns a typed place name into coordinates with Android's built-in geocoder (free, no API key). */
object Destinations {
    /** Blocking; call off the main thread. Returns (lat, lng) or null. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // the blocking overload is fine on a background thread and works on every API level
    fun find(context: Context, name: String): Pair<Double, Double>? = runCatching {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context)
        // prefer results near the car (about ±100 km), then fall back to anywhere
        val here = if (TelemetryService.hasLocationPermission(context)) {
            val lm = context.getSystemService(LocationManager::class.java)
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        } else null
        val nearby = here?.let {
            geocoder.getFromLocationName(name, 1, it.latitude - 1, it.longitude - 1, it.latitude + 1, it.longitude + 1)
        }
        val hit = nearby?.firstOrNull() ?: geocoder.getFromLocationName(name, 1)?.firstOrNull()
        hit?.let { it.latitude to it.longitude }
    }.getOrNull()
}
