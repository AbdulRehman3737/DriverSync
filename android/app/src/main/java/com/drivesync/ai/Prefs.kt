package com.drivesync.ai

import android.content.Context

/** Small settings store: server address, device token, chosen destination. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("drivesync", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString("server", "") ?: ""
        set(v) = sp.edit().putString("server", v.trim().trimEnd('/')).apply()

    var deviceToken: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()

    var syncEnabled: Boolean
        get() = sp.getBoolean("sync", false)
        set(v) = sp.edit().putBoolean("sync", v).apply()

    val destination: String? get() = sp.getString("destination", null)
    val destinationLat: Double? get() = sp.getString("destLat", null)?.toDoubleOrNull()
    val destinationLng: Double? get() = sp.getString("destLng", null)?.toDoubleOrNull()

    fun setDestination(name: String, lat: Double?, lng: Double?) = sp.edit()
        .putString("destination", name)
        .putString("destLat", lat?.toString())
        .putString("destLng", lng?.toString())
        .apply()

    fun clearDestination() = sp.edit().remove("destination").remove("destLat").remove("destLng").apply()

    /** SHA-256 hashes of car display tokens (see CarPairing). */
    var carTokenHashes: Set<String>
        get() = sp.getStringSet("carTokens", emptySet()).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("carTokens", v).apply()

    val isPaired get() = !deviceToken.isNullOrEmpty() && serverUrl.isNotEmpty()
}
