package com.drivesync.ai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.drivesync.ai.carlink.CarLink
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Foreground service that, every 5 seconds, records a snapshot (GPS + now playing + navigation),
 * queues it in [OfflineBuffer] and uploads the queue in batches.
 */
class TelemetryService : Service(), LocationListener {

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var buffer: OfflineBuffer
    @Volatile private var lastLocation: Location? = null

    private val tick = object : Runnable {
        override fun run() {
            if (prefs.isPaired) { // the cloud dashboard; the car display reads live state itself
                recordSnapshot()
                io.execute(::flush)
            }
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        buffer = OfflineBuffer(File(filesDir, "queue.jsonl"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Runs for the cloud dashboard and/or the car display; uploads happen only when paired with the server.
        if (!hasLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        startLocation()
        CarLink.start(this)
        handler.removeCallbacks(tick)
        handler.post(tick)
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        CarLink.stop(this)
        handler.removeCallbacks(tick)
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        io.shutdown()
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        val prev = lastLocation
        // prefer GPS fixes; accept a network fix only when GPS is stale
        if (prev == null || location.provider == LocationManager.GPS_PROVIDER || ageMs(prev) > 15_000) {
            lastLocation = location
            CarState.location = location
        }
    }

    private fun startLocation() {
        val lm = getSystemService(LocationManager::class.java)
        try {
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 1000L, 0f, this, Looper.getMainLooper())
            }
        } catch (e: SecurityException) {
            CarState.lastError = "Location permission missing"
        }
    }

    private fun recordSnapshot() {
        DriveSyncNotificationListener.refreshMedia(this)
        val s = JSONObject().put("ts", System.currentTimeMillis())

        lastLocation?.takeIf { ageMs(it) < 30_000 }?.let { l ->
            s.put("location", JSONObject().apply {
                put("lat", l.latitude)
                put("lng", l.longitude)
                if (l.hasSpeed()) put("speedKmh", l.speed * 3.6)
                if (l.hasBearing()) put("bearing", l.bearing.toDouble())
                if (l.hasAccuracy()) put("accuracyM", l.accuracy.toDouble())
            })
        }

        CarState.media?.let { m ->
            val media = JSONObject()
                .put("title", m.title).put("artist", m.artist).put("state", m.state).put("app", m.app)
            m.album?.let { media.put("album", it) }
            CarState.artUrl?.let { media.put("artUrl", it) }
            val key = NowPlayingMapper.trackKey(m)
            val art = CarState.artDataUrl
            if (art != null && CarState.artSentForTrack != key) {
                media.put("artDataUrl", art)
                CarState.artSentForTrack = key
            }
            s.put("media", media)
        }

        val nav = CarState.nav
        if (nav != null) {
            s.put("nav", JSONObject().apply {
                put("active", nav.active)
                nav.app?.let { put("app", it) }
                nav.nextTurn?.let { put("nextTurn", it) }
                nav.distanceToTurn?.let { put("distanceToTurn", it) }
                nav.eta?.let { put("eta", it) }
                nav.remainingDistance?.let { put("remainingDistance", it) }
                nav.remainingTime?.let { put("remainingTime", it) }
            })
            prefs.destination?.let { name ->
                val d = JSONObject().put("name", name)
                prefs.destinationLat?.let { d.put("lat", it) }
                prefs.destinationLng?.let { d.put("lng", it) }
                s.put("destination", d)
            }
        } else {
            s.put("nav", JSONObject().put("active", false))
        }
        buffer.append(s.toString())
        CarState.queued = buffer.size()
    }

    private fun flush() {
        val token = prefs.deviceToken ?: return
        val server = prefs.serverUrl
        repeat(10) { // at most 10 batches per tick
            val batch = buffer.peek(BATCH)
            if (batch.isEmpty()) return
            try {
                ApiClient.sendSnapshots(server, token, batch)
                buffer.drop(batch.size)
                CarState.lastUploadTs = System.currentTimeMillis()
                CarState.lastError = null
            } catch (e: ApiException) {
                if (e.code == 401) CarState.lastError = "Pairing no longer valid. Pair again."
                else if (e.code in 400..499) buffer.drop(batch.size).also { CarState.lastError = e.message }
                else CarState.lastError = e.message
                return
            } catch (e: Exception) {
                CarState.lastError = "Offline: ${e.javaClass.simpleName}. Will retry."
                return
            } finally {
                CarState.queued = buffer.size()
            }
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Drive sync", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle("DriveSync is sharing your drive")
            .setContentText("Location, music and navigation are sent to your dashboard.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    companion object {
        private const val INTERVAL_MS = 5_000L
        private const val BATCH = 100
        private const val CHANNEL = "drive"
        private const val NOTIFICATION_ID = 1
        @Volatile var running = false

        fun hasLocationPermission(c: Context) =
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun start(c: Context) {
            c.startForegroundService(Intent(c, TelemetryService::class.java))
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, TelemetryService::class.java))
        }
    }
}
