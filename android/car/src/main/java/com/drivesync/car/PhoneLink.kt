package com.drivesync.car

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.TimeUnit

/** Talks to the DriveSync phone app over the local network. */
class PhoneLink(private val context: Context) {
    class Unauthorized : IOException("not paired")
    class WrongCode : IOException("wrong code")

    private val local = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(3000, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** For the internet (album art from Spotify's image server, routes, through the phone's hotspot). */
    val web: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", "DriveSyncCar/0.1 (Android head unit)").build())
        }
        .build()

    private fun base(host: String) = if (host.contains(':')) "http://[$host]:$PORT" else "http://$host:$PORT"

    /** Returns the phone's name if a DriveSync phone answers at [host]. */
    suspend fun hello(host: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            local.newCall(Request.Builder().url("${base(host)}/hello").build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val o = JSONObject(r.body!!.string())
                if (o.optString("app") == "drivesync") o.optString("phone", "your phone") else null
            }
        }.getOrNull()
    }

    suspend fun pair(host: String, code: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("code", code).toString().toRequestBody(JSON)
        local.newCall(Request.Builder().url("${base(host)}/pair").post(body).build()).execute().use { r ->
            if (r.code == 403) throw WrongCode()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            JSONObject(r.body!!.string()).getString("token")
        }
    }

    suspend fun state(host: String, token: String): Snapshot = withContext(Dispatchers.IO) {
        local.newCall(authed(host, token, "/state").build()).execute().use { r ->
            if (r.code == 401) throw Unauthorized()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            Snapshots.parse(r.body!!.string())
        }
    }

    suspend fun art(host: String, token: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            local.newCall(authed(host, token, "/art").build()).execute().use { r ->
                if (r.isSuccessful) BitmapFactory.decodeStream(r.body!!.byteStream()) else null
            }
        }.getOrNull()
    }

    suspend fun webImage(url: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            web.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) BitmapFactory.decodeStream(r.body!!.byteStream()) else null
            }
        }.getOrNull()
    }

    suspend fun command(host: String, token: String, command: String) = withContext(Dispatchers.IO) {
        runCatching {
            local.newCall(authed(host, token, "/media/$command").post(ByteArray(0).toRequestBody(null)).build()).execute().close()
        }
    }

    private fun authed(host: String, token: String, path: String) =
        Request.Builder().url(base(host) + path).header("Authorization", "Bearer $token")

    /**
     * Finds the phone: first [preferred] addresses (last known / typed in), then the network's
     * gateway (when the head unit is on the phone's hotspot, the phone *is* the gateway), then a
     * DNS-SD search for "_drivesync._tcp" (when both are on the same Wi-Fi).
     */
    suspend fun discover(preferred: List<String>): Pair<String, String>? {
        for (host in (preferred + gateways()).distinct()) {
            hello(host)?.let { return host to it }
        }
        val found = nsdFind(4000) ?: return null
        return hello(found)?.let { found to it }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun gateways(): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            for (n in cm.allNetworks) {
                cm.getLinkProperties(n)?.routes.orEmpty()
                    .filter { it.isDefaultRoute }
                    .mapNotNull { it.gateway as? Inet4Address }
                    .mapNotNullTo(out) { it.hostAddress }
            }
        }
        runCatching {
            val g = context.applicationContext.getSystemService(WifiManager::class.java).dhcpInfo.gateway
            if (g != 0) out += "${g and 0xff}.${g shr 8 and 0xff}.${g shr 16 and 0xff}.${g shr 24 and 0xff}"
        }
        return out.filter { it != "0.0.0.0" }.distinct()
    }

    @Suppress("DEPRECATION")
    private suspend fun nsdFind(timeoutMs: Long): String? {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return null
        val result = CompletableDeferred<String?>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                if (!info.serviceName.startsWith("DriveSync")) return
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(s: NsdServiceInfo) { result.complete(s.host?.hostAddress) }
                        override fun onResolveFailed(s: NsdServiceInfo, error: Int) = Unit
                    })
                }
            }
            override fun onStartDiscoveryFailed(type: String, error: Int) { result.complete(null) }
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        if (runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.isFailure) return null
        return try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    companion object {
        const val PORT = 47800
        const val SERVICE_TYPE = "_drivesync._tcp"
        private val JSON = "application/json".toMediaType()
    }
}
