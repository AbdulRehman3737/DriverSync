package com.drivesync.ai

/**
 * Maps media-session values to [MediaInfo] and picks which player to show.
 * Kept free of Android types so it can be unit tested on the JVM.
 */
object NowPlayingMapper {
    const val SPOTIFY = "com.spotify.music"

    // android.media.session.PlaybackState constants
    private const val STATE_STOPPED = 1
    private const val STATE_PAUSED = 2
    private const val STATE_PLAYING = 3
    private const val STATE_BUFFERING = 6

    data class Session(
        val packageName: String,
        val title: String?,
        val artist: String?,
        val album: String?,
        val playbackState: Int?,
    )

    fun stateName(playbackState: Int?): String = when (playbackState) {
        STATE_PLAYING, STATE_BUFFERING -> "playing"
        STATE_PAUSED -> "paused"
        else -> "stopped"
    }

    fun map(s: Session): MediaInfo? {
        val title = s.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return MediaInfo(
            title = title.take(200),
            artist = s.artist?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: "Unknown artist",
            album = s.album?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
            state = stateName(s.playbackState),
            app = s.packageName,
        )
    }

    /** Prefers whatever is playing (Spotify first), then a paused Spotify, then any other session. */
    fun pick(sessions: List<Session>): MediaInfo? {
        val mapped = sessions.mapNotNull { s -> map(s)?.let { s to it } }
        fun rank(p: Pair<Session, MediaInfo>): Int {
            val playing = p.second.state == "playing"
            val spotify = p.first.packageName == SPOTIFY
            return when {
                playing && spotify -> 0
                playing -> 1
                spotify -> 2
                else -> 3
            }
        }
        return mapped.minByOrNull(::rank)?.second
    }

    /**
     * Picks a public https cover link from the media session, upgraded to Spotify's 640 px size.
     * Spotify cover ids encode the size: ...00001e02... is 300 px, ...0000b273... is 640 px.
     */
    fun hiResArtUrl(uris: List<String>): String? {
        // Spotify on Android: content://com.spotify.mobile.android.mediaapi/spotify%3Aimage%3A<id>?...
        // The <id> is also served publicly by Spotify's image CDN.
        val id = uris.firstNotNullOfOrNull { SPOTIFY_IMAGE.find(it)?.groupValues?.get(1) }
            ?: uris.firstOrNull { it.startsWith("https://i.scdn.co/image/") }?.substringAfterLast('/')
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9]{10,64}")) }
            ?.replace("ab67616d00001e02", "ab67616d0000b273")
            ?.replace("ab67616d00004851", "ab67616d0000b273")
            ?.let { "https://i.scdn.co/image/$it" }
    }

    private val SPOTIFY_IMAGE = Regex("spotify(?:%3A|:)image(?:%3A|:)([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)

    fun trackKey(m: MediaInfo?): String? = m?.let { "${it.app}|${it.title}|${it.artist}" }
}
