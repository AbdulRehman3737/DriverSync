package com.drivesync.ai.carlink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.drivesync.ai.CarState
import com.drivesync.ai.DriveSyncNotificationListener
import com.drivesync.ai.Prefs
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Local link to the DriveSync Car app on the head unit. While the drive service runs, the phone
 * serves its live state on port [PORT] to paired displays on the same local network (normally
 * the phone's own hotspot). Nothing here goes through the internet.
 *
 *   GET  /hello            who am I (no token needed)
 *   POST /pair             {"code":"123456"} -> {"token": "..."}
 *   GET  /state            live music, navigation, position, destination
 *   GET  /art              current album art (JPEG)
 *   POST /media/{command}  play | pause | toggle | next | previous
 */
object CarLink {
    const val PORT = 47800
    const val SERVICE_TYPE = "_drivesync._tcp."
    private const val TAG = "DriveSyncCar"

    @Volatile var lastDisplaySeen = 0L
        private set

    private var pairing: CarPairing? = null
    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    @Synchronized
    fun pairing(context: Context): CarPairing = pairing ?: run {
        val prefs = Prefs(context.applicationContext)
        CarPairing(object : CarPairing.TokenStore {
            override var tokenHashes: Set<String>
                get() = prefs.carTokenHashes
                set(v) { prefs.carTokenHashes = v }
        }).also { pairing = it }
    }

    val running: Boolean get() = server?.isClosed == false

    @Synchronized
    fun start(context: Context) {
        if (running) return
        val app = context.applicationContext
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT))
            }
        }.getOrElse {
            Log.w(TAG, "could not open port $PORT", it)
            return
        }
        val workers = Executors.newFixedThreadPool(4)
        server = socket
        pool = workers
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                runCatching { workers.execute { serve(app, client) } }.onFailure { client.close() }
            }
        }, "carlink-accept").apply { isDaemon = true }.start()
        advertise(app)
    }

    @Synchronized
    fun stop(context: Context) {
        nsdListener?.let { l -> runCatching { context.getSystemService(NsdManager::class.java).unregisterService(l) } }
        nsdListener = null
        runCatching { server?.close() }
        server = null
        pool?.shutdownNow()
        pool = null
    }

    /** IPv4 addresses the head unit can use to reach the phone, e.g. "192.168.43.1 (hotspot)". */
    fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !isCellular(it.name) }
            .flatMap { nif ->
                nif.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { a ->
                    val kind = when {
                        nif.name.startsWith("swlan") || nif.name.startsWith("ap") || nif.name.startsWith("softap") -> "hotspot"
                        nif.name.startsWith("wlan") -> "Wi-Fi"
                        else -> nif.name
                    }
                    "${a.hostAddress} ($kind)"
                }
            }
    }.getOrDefault(emptyList())

    private fun advertise(context: Context) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "DriveSync"
            serviceType = SERVICE_TYPE
            port = PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(s: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(s: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(s: NsdServiceInfo, error: Int) { Log.w(TAG, "NSD register failed $error") }
            override fun onUnregistrationFailed(s: NsdServiceInfo, error: Int) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onSuccess { nsdListener = listener }
    }

    private fun serve(context: Context, client: Socket) = client.use { s ->
        s.soTimeout = 5000
        // never answer anything outside the local network, nor anything arriving over mobile data
        if (!isLocal(s.inetAddress)) return@use
        val via = runCatching { NetworkInterface.getByInetAddress(s.localAddress)?.name }.getOrNull()
        if (via != null && isCellular(via)) return@use
        val response = try {
            route(context, MiniHttp.read(s.getInputStream()))
        } catch (e: MiniHttp.BadRequest) {
            MiniHttp.Response.error(400, e.message ?: "bad request")
        } catch (e: Exception) {
            Log.w(TAG, "request failed", e)
            MiniHttp.Response.error(500, "internal error")
        }
        runCatching { MiniHttp.write(s.getOutputStream(), response) }
    }

    private fun route(context: Context, req: MiniHttp.Request): MiniHttp.Response {
        val pairing = pairing(context)
        when {
            req.method == "GET" && req.path == "/hello" ->
                return MiniHttp.Response.json(200, JSONObject().put("app", "drivesync").put("version", 1).put("phone", phoneName()).toString())
            req.method == "POST" && req.path == "/pair" -> {
                val code = runCatching { JSONObject(String(req.body)).optString("code") }.getOrDefault("")
                val token = pairing.pair(code) ?: return MiniHttp.Response.error(403, "Wrong or expired code")
                return MiniHttp.Response.json(200, JSONObject().put("token", token).put("phone", phoneName()).toString())
            }
        }
        if (!pairing.isValid(req.bearer)) return MiniHttp.Response.error(401, "Not paired")
        lastDisplaySeen = System.currentTimeMillis()
        return when {
            req.method == "GET" && req.path == "/state" -> MiniHttp.Response.json(200, state(context).toString())
            req.method == "GET" && req.path == "/art" -> CarState.artJpeg?.let { MiniHttp.Response(200, "image/jpeg", it) }
                ?: MiniHttp.Response.error(404, "No album art")
            req.method == "POST" && req.path.startsWith("/media/") -> {
                val ok = DriveSyncNotificationListener.control(context, req.path.removePrefix("/media/"))
                if (ok) MiniHttp.Response.json(200, "{\"ok\":true}") else MiniHttp.Response.error(404, "No player")
            }
            else -> MiniHttp.Response.error(404, "Not found")
        }
    }

    private fun state(context: Context): JSONObject {
        DriveSyncNotificationListener.refreshMediaIfStale(context, 800)
        val s = JSONObject().put("ts", System.currentTimeMillis()).put("phone", phoneName())
        CarState.location?.let { l ->
            s.put("location", JSONObject().apply {
                put("lat", l.latitude)
                put("lng", l.longitude)
                if (l.hasSpeed()) put("speedKmh", l.speed * 3.6)
                if (l.hasBearing()) put("bearing", l.bearing.toDouble())
                put("ageMs", (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000)
            })
        }
        CarState.media?.let { m ->
            s.put("media", JSONObject().apply {
                put("title", m.title)
                put("artist", m.artist)
                m.album?.let { put("album", it) }
                put("state", m.state)
                put("app", m.app)
                CarState.artUrl?.let { put("artUrl", it) }
                if (CarState.artJpeg != null) CarState.artKey?.let { put("artKey", it) }
            })
        }
        CarState.nav?.takeIf { it.active }?.let { n ->
            s.put("nav", JSONObject().apply {
                put("active", true)
                n.nextTurn?.let { put("nextTurn", it) }
                n.distanceToTurn?.let { put("distanceToTurn", it) }
                n.eta?.let { put("eta", it) }
                n.remainingDistance?.let { put("remainingDistance", it) }
                n.remainingTime?.let { put("remainingTime", it) }
            })
            val prefs = Prefs(context)
            prefs.destination?.let { name ->
                s.put("destination", JSONObject().put("name", name).apply {
                    prefs.destinationLat?.let { put("lat", it) }
                    prefs.destinationLng?.let { put("lng", it) }
                })
            }
        }
        return s
    }

    private fun phoneName() = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    /** Mobile-data interfaces (Qualcomm rmnet, MediaTek ccmni, older pdp / v4- clat). */
    fun isCellular(name: String): Boolean =
        listOf("rmnet", "ccmni", "pdp", "v4-rmnet", "v4-ccmni", "clat", "seth", "radio").any { name.startsWith(it) }

    /** Private, link-local or loopback addresses only (hotspot / home Wi-Fi / adb). */
    fun isLocal(a: InetAddress): Boolean = when {
        a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress -> true
        a is Inet6Address -> (a.address[0].toInt() and 0xfe) == 0xfc // unique local fc00::/7
        else -> false
    }
}
