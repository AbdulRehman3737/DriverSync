package com.drivesync.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsNotificationParserTest {
    private val maps = MapsNotificationParser.GOOGLE_MAPS
    private val NAV = "navigation"

    @Test
    fun realS23NotificationFromGoogleMaps() {
        // captured from a Galaxy S23 Ultra (Android 17), Maps navigation started
        val nav = MapsNotificationParser.parse(maps, NAV, "Head north-east", null, "Arrive 2:28 pm", true)!!
        assertEquals("Head north-east", nav.nextTurn)
        assertEquals("2:28 pm", nav.eta)
    }

    @Test
    fun ignoresOtherOngoingMapsNotifications() {
        // Maps also shows "Updating offline maps 90%" as an ongoing notification without a category
        assertNull(MapsNotificationParser.parse(maps, null, "Updating offline maps", "90%", null, true))
    }

    @Test
    fun parsesDistanceTitleAndSubText() {
        val nav = MapsNotificationParser.parse(maps, NAV, "250 m", "Turn right onto Canal Bank Rd", "14 min · 8.4 km · 10:42 ETA", true)!!
        assertTrue(nav.active)
        assertEquals("250 m", nav.distanceToTurn)
        assertEquals("Turn right onto Canal Bank Rd", nav.nextTurn)
        assertEquals("14 min", nav.remainingTime)
        assertEquals("8.4 km", nav.remainingDistance)
        assertEquals("10:42", nav.eta)
    }

    @Test
    fun parsesDistanceAndStreetInTitle() {
        val nav = MapsNotificationParser.parse(maps, NAV, "1.2 km · Johar Town Rd", "", "ETA 3:45 PM", true)!!
        assertEquals("1.2 km", nav.distanceToTurn)
        assertEquals("Johar Town Rd", nav.nextTurn)
        assertEquals("3:45 PM", nav.eta)
    }

    @Test
    fun instructionOnlyTitle() {
        val nav = MapsNotificationParser.parse(maps, NAV, "Head south", "toward Main Blvd", null, true)!!
        assertNull(nav.distanceToTurn)
        assertEquals("Head south toward Main Blvd", nav.nextTurn)
        assertNull(nav.eta)
    }

    @Test
    fun hoursAndMilesAreUnderstood() {
        val nav = MapsNotificationParser.parse(maps, NAV, "500 ft", "Keep left", "1 hr 5 min • 62 mi • 6:10 PM", true)!!
        assertEquals("1 hr 5 min", nav.remainingTime)
        assertEquals("62 mi", nav.remainingDistance)
        assertEquals("6:10 PM", nav.eta)
    }

    @Test
    fun ignoresOtherAppsAndNonOngoingNotifications() {
        assertNull(MapsNotificationParser.parse("com.spotify.music", NAV, "250 m", "Turn right", null, true))
        assertNull(MapsNotificationParser.parse(maps, NAV, "Traffic update", "Heavy traffic ahead", null, false))
        assertNull(MapsNotificationParser.parse(maps, NAV, "", "", null, true))
    }
}
