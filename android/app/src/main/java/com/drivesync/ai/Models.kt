package com.drivesync.ai

/** What Google Maps is telling the driver right now (parsed from its navigation notification). */
data class NavInfo(
    val active: Boolean,
    val app: String? = null,
    val nextTurn: String? = null,
    val distanceToTurn: String? = null,
    val eta: String? = null,
    val remainingDistance: String? = null,
    val remainingTime: String? = null,
)

/** What Spotify (or another player) is playing right now. */
data class MediaInfo(
    val title: String,
    val artist: String,
    val album: String?,
    val state: String, // playing | paused | stopped
    val app: String,
)

/** Latest values from the notification listener, read by the telemetry service. */
object CarState {
    @Volatile var nav: NavInfo? = null
    @Volatile var media: MediaInfo? = null
    /** Album art as a small JPEG data URL; sent once per song. */
    @Volatile var artDataUrl: String? = null
    @Volatile var artSentForTrack: String? = null
    /** Spotify's own high-resolution cover link (https://i.scdn.co/...), when the player exposes one. */
    @Volatile var artUrl: String? = null
    @Volatile var lastError: String? = null
    @Volatile var lastUploadTs: Long = 0
    @Volatile var queued: Int = 0
}
