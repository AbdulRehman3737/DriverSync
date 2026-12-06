package com.drivesync.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowPlayingMapperTest {
    private fun session(pkg: String, title: String?, state: Int?, artist: String? = "Artist") =
        NowPlayingMapper.Session(pkg, title, artist, "Album", state)

    @Test
    fun upgradesSpotifyCoverTo640px() {
        val url = NowPlayingMapper.hiResArtUrl(
            listOf("content://com.spotify.music/art/1", "https://i.scdn.co/image/ab67616d00001e02abc123"),
        )
        assertEquals("https://i.scdn.co/image/ab67616d0000b273abc123", url)
        assertNull(NowPlayingMapper.hiResArtUrl(listOf("http://evil.example/x.jpg")))
    }

    @Test
    fun readsSpotifyContentUriFromRealPhone() {
        // captured from Spotify on a Galaxy S23 Ultra
        val uri = "content://com.spotify.mobile.android.mediaapi/spotify%3Aimage%3Aab67616d0000b273e9689a452fa66cbe50477f6e?transformation=NONE"
        assertEquals("https://i.scdn.co/image/ab67616d0000b273e9689a452fa66cbe50477f6e", NowPlayingMapper.hiResArtUrl(listOf(uri)))
    }

    @Test
    fun mapsSpotifySession() {
        val m = NowPlayingMapper.map(session(NowPlayingMapper.SPOTIFY, "Blinding Lights", 3, "The Weeknd"))!!
        assertEquals("Blinding Lights", m.title)
        assertEquals("The Weeknd", m.artist)
        assertEquals("playing", m.state)
        assertEquals(NowPlayingMapper.SPOTIFY, m.app)
    }

    @Test
    fun missingTitleMeansNothingPlaying() {
        assertNull(NowPlayingMapper.map(session(NowPlayingMapper.SPOTIFY, "  ", 3)))
    }

    @Test
    fun missingArtistGetsPlaceholder() {
        assertEquals("Unknown artist", NowPlayingMapper.map(session("x", "Song", 2, artist = null))!!.artist)
    }

    @Test
    fun stateNames() {
        assertEquals("playing", NowPlayingMapper.stateName(6))
        assertEquals("paused", NowPlayingMapper.stateName(2))
        assertEquals("stopped", NowPlayingMapper.stateName(1))
        assertEquals("stopped", NowPlayingMapper.stateName(null))
    }

    @Test
    fun picksPlayingSpotifyOverOthers() {
        val picked = NowPlayingMapper.pick(
            listOf(
                session("com.google.android.youtube", "Video", 3),
                session(NowPlayingMapper.SPOTIFY, "Spotify Song", 3),
            ),
        )
        assertEquals("Spotify Song", picked!!.title)
    }

    @Test
    fun playingOtherAppBeatsPausedSpotify() {
        val picked = NowPlayingMapper.pick(
            listOf(session(NowPlayingMapper.SPOTIFY, "Paused", 2), session("com.other", "Live", 3)),
        )
        assertEquals("Live", picked!!.title)
    }
}
