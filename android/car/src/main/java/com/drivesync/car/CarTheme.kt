package com.drivesync.car

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import java.util.Date

// Same palette as the web dashboard: warm ink, ivory, brass.
val Ink = Color(0xFF0C0B0A)
val Ink2 = Color(0xFF14120F)
val Panel = Color(0xE016140F)
val Line = Color(0x1AF3EDE2)
val Ivory = Color(0xFFF3EDE2)
val Muted = Color(0x94F3EDE2)
val Faint = Color(0x5CF3EDE2)
val Brass = Color(0xFFC9A96E)
val BrassHi = Color(0xFFE2C894)
val Sage = Color(0xFF9CC49A)
val Rose = Color(0xFFD48A7C)
val Serif = FontFamily.Serif

val CarColors = darkColorScheme(
    primary = Brass, onPrimary = Ink, secondary = BrassHi,
    background = Ink, onBackground = Ivory, surface = Ink2, onSurface = Ivory,
    surfaceVariant = Ink2, onSurfaceVariant = Muted, outline = Line, error = Rose,
)

/** Current time as the head unit formats it (12 or 24 h), refreshed every few seconds. */
@Composable
fun clockText(): String {
    val context = LocalContext.current
    val format = android.text.format.DateFormat.getTimeFormat(context)
    val text by produceState(format.format(Date())) {
        while (true) {
            value = format.format(Date())
            delay(5_000)
        }
    }
    return text
}

@Composable
fun dateText(): String {
    val text by produceState(android.text.format.DateFormat.format("EEEE, d MMMM", Date()).toString()) {
        while (true) {
            delay(60_000)
            value = android.text.format.DateFormat.format("EEEE, d MMMM", Date()).toString()
        }
    }
    return text
}

enum class Glyph { Play, Pause, Next, Previous }

/** Simple drawn media icons (keeps the app free of the large icon library). */
@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun triangle(left: Float, right: Float, pointRight: Boolean) = Path().apply {
            if (pointRight) {
                moveTo(left, h * 0.18f); lineTo(right, h * 0.5f); lineTo(left, h * 0.82f)
            } else {
                moveTo(right, h * 0.18f); lineTo(left, h * 0.5f); lineTo(right, h * 0.82f)
            }
            close()
        }
        when (glyph) {
            Glyph.Play -> drawPath(triangle(w * 0.26f, w * 0.84f, true), color)
            Glyph.Pause -> {
                val bw = w * 0.2f
                drawRoundRect(color, Offset(w * 0.24f, h * 0.2f), Size(bw, h * 0.6f), CornerRadius(bw * 0.3f))
                drawRoundRect(color, Offset(w * 0.56f, h * 0.2f), Size(bw, h * 0.6f), CornerRadius(bw * 0.3f))
            }
            Glyph.Next -> {
                drawPath(triangle(w * 0.16f, w * 0.7f, true), color)
                drawRoundRect(color, Offset(w * 0.7f, h * 0.18f), Size(w * 0.11f, h * 0.64f), CornerRadius(w * 0.03f))
            }
            Glyph.Previous -> {
                drawPath(triangle(w * 0.3f, w * 0.84f, false), color)
                drawRoundRect(color, Offset(w * 0.19f, h * 0.18f), Size(w * 0.11f, h * 0.64f), CornerRadius(w * 0.03f))
            }
        }
    }
}
