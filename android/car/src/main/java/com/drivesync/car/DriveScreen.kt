package com.drivesync.car

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The main car screen: huge album art and controls on one side, the map and directions on the other. */
@Composable
fun DriveScreen(session: CarSession) {
    val tint by animateColorAsState(session.tint, tween(1400), label = "tint")
    var showMenu by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        val k = (minOf(maxWidth.value, maxHeight.value) / 600f).coerceIn(0.75f, 1.8f)
        val landscape = maxWidth > maxHeight
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // ambient glow taken from the album art
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(tint.copy(alpha = 0.26f), tint.copy(alpha = 0.06f), Color.Transparent),
                    center = if (landscape) Offset(w * 0.2f, h * 0.42f) else Offset(w * 0.5f, h * 0.78f),
                    radius = maxOf(w, h) * 0.62f,
                ),
            ),
        )
        val pad = (18 * k).dp
        if (landscape) {
            Row(Modifier.fillMaxSize().padding(pad)) {
                MusicPanel(session, k, Modifier.weight(0.42f).fillMaxHeight()) { showMenu = true }
                Spacer(Modifier.width(pad))
                DrivePanel(session, k, Modifier.weight(0.58f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad)) {
                DrivePanel(session, k, Modifier.weight(0.55f).fillMaxWidth())
                Spacer(Modifier.height(pad))
                MusicPanel(session, k, Modifier.weight(0.45f).fillMaxWidth()) { showMenu = true }
            }
        }
        AnimatedVisibility(
            visible = !session.connected,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = pad),
        ) {
            Row(
                Modifier.clip(CircleShape).background(Panel).border(1.dp, Line, CircleShape)
                    .padding(horizontal = (18 * k).dp, vertical = (10 * k).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size((9 * k).dp).clip(CircleShape).background(Rose))
                Spacer(Modifier.width((10 * k).dp))
                Text("Reconnecting to ${session.phoneName ?: "your phone"}…", color = Ivory, fontSize = (15 * k).sp)
            }
        }
    }

    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text("DriveSync Car", fontFamily = Serif) },
            text = { Text("Paired with ${session.phoneName ?: "your phone"}. Forget it to pair a different phone.") },
            confirmButton = { TextButton(onClick = { showMenu = false }) { Text("Close") } },
            dismissButton = {
                TextButton(onClick = { showMenu = false; session.forget() }) { Text("Forget phone", color = Rose) }
            },
            containerColor = Ink2,
        )
    }
}

@Composable
private fun MusicPanel(session: CarSession, k: Float, modifier: Modifier, onMenu: () -> Unit) {
    val media = session.snapshot?.media
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // the big clock takes over when nothing is playing
            if (media != null) Text(clockText(), fontFamily = Serif, fontSize = (30 * k).sp, color = Ivory, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size((8 * k).dp).clip(CircleShape).background(if (session.connected) Sage else Rose))
            Spacer(Modifier.width((6 * k).dp))
            Text(
                "⋯", color = Muted, fontSize = (26 * k).sp,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onMenu).padding(horizontal = (10 * k).dp),
            )
        }
        if (media == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(clockText(), fontFamily = Serif, fontSize = (110 * k).sp, color = Ivory, fontWeight = FontWeight.Light)
                    Text(dateText(), fontSize = (18 * k).sp, color = Muted)
                    Spacer(Modifier.height((26 * k).dp))
                    Text("Nothing playing", fontSize = (15 * k).sp, color = Faint, letterSpacing = (1.5 * k).sp)
                }
            }
            return@Column
        }
        Spacer(Modifier.height((10 * k).dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight)
            Cover(session.art, side, k)
        }
        Spacer(Modifier.height((16 * k).dp))
        Text(
            media.title, fontFamily = Serif, fontSize = (32 * k).sp, lineHeight = (36 * k).sp, color = Ivory,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height((4 * k).dp))
        Text(
            listOfNotNull(media.artist.takeIf { it.isNotBlank() }, media.album).joinToString("  ·  "),
            fontSize = (16 * k).sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height((16 * k).dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((22 * k).dp)) {
            RoundButton(Glyph.Previous, (60 * k).dp, filled = false) { session.command("previous") }
            RoundButton(if (media.playing) Glyph.Pause else Glyph.Play, (80 * k).dp, filled = true) { session.command("toggle") }
            RoundButton(Glyph.Next, (60 * k).dp, filled = false) { session.command("next") }
        }
    }
}

@Composable
private fun Cover(art: ImageBitmap?, side: Dp, k: Float) {
    val shape = RoundedCornerShape((20 * k).dp)
    Box(Modifier.size(side).shadow((28 * k).dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape).background(Ink2)) {
        Crossfade(art, animationSpec = tween(600), label = "art") { bmp ->
            if (bmp != null) {
                Image(bmp, contentDescription = "Album art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF221E18), Ink2))),
                    contentAlignment = Alignment.Center,
                ) { Text("♪", fontSize = (side.value * 0.3f).sp, color = Faint) }
            }
        }
    }
}

@Composable
private fun RoundButton(glyph: Glyph, size: Dp, filled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (filled) Ivory else Color(0x14F3EDE2))
            .border(1.dp, if (filled) Color.Transparent else Line, CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = androidx.compose.material3.ripple(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, if (filled) Ink else Ivory, size * 0.42f) }
}

@Composable
private fun DrivePanel(session: CarSession, k: Float, modifier: Modifier) {
    val s = session.snapshot
    val nav = s?.nav
    val shape = RoundedCornerShape((26 * k).dp)
    Box(modifier.clip(shape).border(1.dp, Line, shape).background(Ink2)) {
        MapPane(s?.location, session.route, session.track.toList(), s?.destination, Modifier.fillMaxSize())
        // soft edge so the cards read well over the map
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x990C0B0A), Color.Transparent, Color.Transparent, Color(0xAA0C0B0A)))))

        val pad = (16 * k).dp
        if (nav != null) {
            Column(
                Modifier.align(Alignment.TopStart).padding(pad).widthIn(max = (420 * k).dp)
                    .clip(RoundedCornerShape((20 * k).dp)).background(Panel).border(1.dp, Line, RoundedCornerShape((20 * k).dp))
                    .padding(horizontal = (22 * k).dp, vertical = (16 * k).dp),
            ) {
                nav.distanceToTurn?.let {
                    Text(it, fontFamily = Serif, fontSize = (50 * k).sp, lineHeight = (52 * k).sp, color = BrassHi, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    Format.shorten(nav.nextTurn ?: "Follow the route", 90),
                    fontSize = (21 * k).sp, lineHeight = (27 * k).sp, color = Ivory, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            val facts = listOfNotNull(nav.eta, nav.remainingTime, nav.remainingDistance)
            val dest = s.destination?.name
            if (facts.isNotEmpty() || dest != null) {
                Column(
                    Modifier.align(Alignment.BottomStart).padding(pad).widthIn(max = (460 * k).dp)
                        .clip(RoundedCornerShape((18 * k).dp)).background(Panel).border(1.dp, Line, RoundedCornerShape((18 * k).dp))
                        .padding(horizontal = (18 * k).dp, vertical = (12 * k).dp),
                ) {
                    dest?.let { Text(Format.shorten(it, 48), fontFamily = Serif, fontSize = (22 * k).sp, color = Ivory, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), fontSize = (15 * k).sp, color = Muted, maxLines = 1)
                }
            }
        } else if (s != null) {
            Text(
                "Free drive · start a trip on your phone for directions",
                fontSize = (14 * k).sp, color = Muted,
                modifier = Modifier.align(Alignment.TopStart).padding(pad)
                    .clip(CircleShape).background(Panel).padding(horizontal = (14 * k).dp, vertical = (8 * k).dp),
            )
        }

        // speed
        Column(
            Modifier.align(Alignment.BottomEnd).padding(pad).size((96 * k).dp).clip(CircleShape)
                .background(Panel).border(1.dp, Line, CircleShape),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(Format.speed(s?.location?.speedKmh), fontFamily = Serif, fontSize = (38 * k).sp, lineHeight = (38 * k).sp, color = Ivory, fontWeight = FontWeight.SemiBold)
            Text("km/h", fontSize = (11 * k).sp, color = Muted, letterSpacing = (1 * k).sp)
        }
    }
}
