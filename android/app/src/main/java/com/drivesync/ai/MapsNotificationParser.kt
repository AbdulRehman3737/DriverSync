package com.drivesync.ai

/**
 * Turns the text of the Google Maps navigation notification into [NavInfo].
 *
 * Google Maps shows an ongoing notification while navigating, for example:
 *   title    = "250 m"  or  "250 m · Canal Bank Rd"  or  "Turn right onto Canal Bank Rd"
 *   text     = "Turn right onto Canal Bank Rd"  or  "toward Johar Town"
 *   subText  = "14 min · 8.4 km · 10:42 ETA"   (order and wording vary by version / language)
 * The format is not a public API, so parsing is defensive: anything not recognised is left null.
 * Only notifications with category "navigation" count: Maps also posts other ongoing notifications
 * (e.g. "Updating offline maps 90%") that must not be mistaken for directions.
 */
object MapsNotificationParser {
    const val GOOGLE_MAPS = "com.google.android.apps.maps"

    private val SEPARATORS = Regex("\\s*[·•|]\\s*")
    private val DISTANCE = Regex("^\\d+([.,]\\d+)?\\s?(km|m|mi|ft|yd)\\b", RegexOption.IGNORE_CASE)
    private val DURATION = Regex("\\b\\d+\\s?(h|hr|hrs|hour|hours|min|mins)\\b", RegexOption.IGNORE_CASE)
    private val CLOCK = Regex("\\b\\d{1,2}:\\d{2}(\\s?[AaPp][Mm])?\\b")

    const val CATEGORY_NAVIGATION = "navigation" // android.app.Notification.CATEGORY_NAVIGATION

    fun isNavigation(packageName: String, category: String?, ongoing: Boolean) =
        packageName == GOOGLE_MAPS && ongoing && category == CATEGORY_NAVIGATION

    fun parse(packageName: String, category: String?, title: String?, text: String?, subText: String?, ongoing: Boolean): NavInfo? {
        if (!isNavigation(packageName, category, ongoing)) return null
        val t = title?.trim().orEmpty()
        val x = text?.trim().orEmpty()
        if (t.isEmpty() && x.isEmpty()) return null

        var distanceToTurn: String? = null
        var nextTurn: String?
        val titleParts = t.split(SEPARATORS).filter { it.isNotBlank() }
        if (titleParts.isNotEmpty() && DISTANCE.matches(titleParts[0].trim())) {
            distanceToTurn = titleParts[0].trim()
            val rest = titleParts.drop(1).joinToString(" · ")
            nextTurn = listOf(x, rest).firstOrNull { it.isNotBlank() }
        } else {
            nextTurn = listOf(t, x).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
        }

        var eta: String? = null
        var remainingDistance: String? = null
        var remainingTime: String? = null
        subText?.split(SEPARATORS)?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { part ->
            when {
                part.contains("ETA", ignoreCase = true) || part.contains("arrive", ignoreCase = true) ->
                    eta = CLOCK.find(part)?.value ?: part
                CLOCK.containsMatchIn(part) && eta == null -> eta = CLOCK.find(part)!!.value
                DISTANCE.containsMatchIn(part) && remainingDistance == null -> remainingDistance = part
                DURATION.containsMatchIn(part) && remainingTime == null -> remainingTime = part
            }
        }

        return NavInfo(
            active = true,
            app = GOOGLE_MAPS,
            nextTurn = nextTurn?.take(200),
            distanceToTurn = distanceToTurn,
            eta = eta,
            remainingDistance = remainingDistance,
            remainingTime = remainingTime,
        )
    }
}
