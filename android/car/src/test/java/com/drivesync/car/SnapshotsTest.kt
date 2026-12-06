package com.drivesync.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotsTest {
    @Test
    fun parsesFullState() {
        val s = Snapshots.parse(
            """{"ts":1,"phone":"Samsung SM-S918B",
               "location":{"lat":31.5,"lng":74.3,"speedKmh":42.4,"bearing":90,"ageMs":800},
               "media":{"title":"Song","artist":"Band","state":"playing","app":"com.spotify.music","artUrl":"https://i.scdn.co/image/abc","artKey":"1f"},
               "nav":{"active":true,"nextTurn":"Turn right onto Main Blvd","distanceToTurn":"200 m","eta":"14:32"},
               "destination":{"name":"UMT","lat":31.45,"lng":74.29}}""",
        )
        assertEquals("Samsung SM-S918B", s.phone)
        assertEquals(42.4, s.location!!.speedKmh!!, 0.001)
        assertEquals(90f, s.location!!.bearing!!, 0.001f)
        assertTrue(s.media!!.playing)
        assertEquals("https://i.scdn.co/image/abc", s.media!!.artId)
        assertEquals("200 m", s.nav!!.distanceToTurn)
        assertNull(s.nav!!.remainingTime)
        assertEquals(31.45, s.destination!!.lat!!, 0.0)
    }

    @Test
    fun emptyStateAndInactiveNav() {
        val s = Snapshots.parse("""{"ts":1,"nav":{"active":false},"media":{"title":"","state":"paused"}}""")
        assertNull(s.location)
        assertNull(s.nav)
        assertNull(s.media) // no title -> nothing to show
        assertNull(s.destination)
    }

    @Test
    fun artFallsBackToPhoneCopyAndRejectsNonHttps() {
        val m = Snapshots.parse("""{"media":{"title":"A","artist":"B","state":"paused","artUrl":"http://x/y","artKey":"9a"}}""").media!!
        assertFalse(m.playing)
        assertNull(m.artUrl)
        assertEquals("9a", m.artId)
    }

    @Test
    fun parsesOsrmGeometryAsLatLng() {
        val route = Snapshots.parseOsrm("""{"code":"Ok","routes":[{"geometry":{"type":"LineString","coordinates":[[74.3,31.5],[74.31,31.51]]}}]}""")
        assertEquals(listOf(31.5 to 74.3, 31.51 to 74.31), route)
        assertEquals(emptyList<Pair<Double, Double>>(), Snapshots.parseOsrm("""{"code":"NoRoute","routes":[]}"""))
    }

    @Test
    fun formats() {
        assertEquals("0", Format.speed(0.8))
        assertEquals("43", Format.speed(42.6))
        assertEquals("–", Format.speed(null))
        assertEquals("Turn right onto…", Format.shorten("Turn right onto Main Boulevard", 18))
        assertEquals("Short", Format.shorten("Short", 18))
    }
}
