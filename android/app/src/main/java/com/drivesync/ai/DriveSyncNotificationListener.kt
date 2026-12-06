package com.drivesync.ai

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.media.session.MediaSessionManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Reads the Google Maps navigation notification. Being an enabled notification listener
 * also gives the app permission to read media sessions (Spotify's now playing).
 */
class DriveSyncNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        runCatching { activeNotifications?.forEach(::handle) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn)

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (MapsNotificationParser.isNavigation(sbn.packageName, sbn.notification.category, sbn.isOngoing)) {
            CarState.nav = null
            Prefs(this).clearDestination() // navigation ended
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName != MapsNotificationParser.GOOGLE_MAPS) return
        val extras = sbn.notification.extras
        val nav = MapsNotificationParser.parse(
            sbn.packageName,
            sbn.notification.category,
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString(),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            sbn.isOngoing,
        )
        if (nav != null) CarState.nav = nav
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, DriveSyncNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        private fun controllers(context: Context): List<MediaController>? {
            if (!isEnabled(context)) return null
            val msm = context.getSystemService(MediaSessionManager::class.java) ?: return null
            return runCatching {
                msm.getActiveSessions(ComponentName(context, DriveSyncNotificationListener::class.java))
            }.getOrNull()
        }

        /** Play / pause / skip on the player that is shown (sent from the car display). */
        fun control(context: Context, command: String): Boolean {
            val app = CarState.media?.app ?: return false
            val c = controllers(context)?.firstOrNull { it.packageName == app } ?: return false
            val t = c.transportControls
            when (command) {
                "play" -> t.play()
                "pause" -> t.pause()
                "toggle" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
                "next" -> t.skipToNext()
                "previous" -> t.skipToPrevious()
                else -> return false
            }
            return true
        }

        private var lastRefresh = 0L

        /** Like [refreshMedia], but skips the work if it ran less than [maxAgeMs] ago. */
        fun refreshMediaIfStale(context: Context, maxAgeMs: Long) {
            if (android.os.SystemClock.elapsedRealtime() - lastRefresh >= maxAgeMs) refreshMedia(context)
        }

        /** Reads active media sessions (Spotify first) into [CarState]. Needs notification access. */
        @Synchronized
        fun refreshMedia(context: Context) {
            lastRefresh = android.os.SystemClock.elapsedRealtime()
            val controllers = controllers(context) ?: return

            val sessions = controllers.map { c ->
                val md = c.metadata
                NowPlayingMapper.Session(
                    packageName = c.packageName,
                    title = md?.getString(MediaMetadata.METADATA_KEY_TITLE),
                    artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                    album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM),
                    playbackState = c.playbackState?.state,
                )
            }
            val media = NowPlayingMapper.pick(sessions)
            val key = NowPlayingMapper.trackKey(media)
            if (key != NowPlayingMapper.trackKey(CarState.media)) {
                // new song: grab the album art once
                val controller = controllers.firstOrNull { it.packageName == media?.app && it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == media.title }
                val bmp = controller?.metadata?.let {
                    it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                }
                CarState.artDataUrl = bmp?.let(::toDataUrl)
                CarState.artJpeg = bmp?.let(::toJpeg)
                CarState.artKey = key?.let { Integer.toHexString(it.hashCode()) }
                val uris = controller?.metadata?.let { md ->
                    listOf(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                        .mapNotNull { md.getString(it) }
                }.orEmpty()
                android.util.Log.i("DriveSync", "art: bitmap=${bmp?.width}x${bmp?.height} uris=$uris")
                CarState.artUrl = NowPlayingMapper.hiResArtUrl(uris)
                CarState.artSentForTrack = null
            }
            CarState.media = media
        }

        /** Album art for the car display: JPEG up to 720 px. */
        private fun toJpeg(bmp: Bitmap): ByteArray? = runCatching {
            val side = minOf(720, maxOf(bmp.width, bmp.height))
            val out = ByteArrayOutputStream()
            Bitmap.createScaledBitmap(bmp, side, side, true).compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }.getOrNull()

        /** Album art as a 512 px JPEG data URL, sharp enough to fill the dashboard (kept under ~180 KB). */
        private fun toDataUrl(bmp: Bitmap): String? = runCatching {
            val side = minOf(512, maxOf(bmp.width, bmp.height))
            val scaled = Bitmap.createScaledBitmap(bmp, side, side, true)
            for (quality in intArrayOf(85, 75, 60)) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val url = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (url.length < 180_000) return@runCatching url
            }
            null
        }.getOrNull()
    }
}
