package com.drivesync.car

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** First run: find the phone on the network and pair with the code shown in the phone app. */
@Composable
fun PairScreen(session: CarSession) {
    var code by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        val k = (minOf(maxWidth.value, maxHeight.value) / 600f).coerceIn(0.75f, 1.6f)
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(listOf(Brass.copy(alpha = 0.16f), Color.Transparent), Offset(w * 0.25f, h * 0.35f), maxOf(w, h) * 0.6f),
            ),
        )
        val landscape = maxWidth > maxHeight
        val brand = @Composable {
            Column(Modifier.widthIn(max = (440 * k).dp)) {
                Text("DRIVESYNC", color = Brass, fontSize = (13 * k).sp, letterSpacing = (4 * k).sp, fontWeight = FontWeight.Medium)
                Text("Car display", fontFamily = Serif, fontSize = (58 * k).sp, lineHeight = (60 * k).sp, color = Ivory)
                Spacer(Modifier.height((20 * k).dp))
                Step(k, "1", "On your phone, turn on the hotspot and connect this screen to it.")
                Step(k, "2", "Open DriveSync on the phone and switch on \"Share my drive\".")
                Step(k, "3", "Under \"Car display\", tap Pair and type the code here.")
            }
        }
        val card = @Composable {
            Column(
                Modifier.widthIn(max = (440 * k).dp).clip(RoundedCornerShape((26 * k).dp)).background(Panel)
                    .border(1.dp, Line, RoundedCornerShape((26 * k).dp)).padding((26 * k).dp),
                verticalArrangement = Arrangement.spacedBy((14 * k).dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (session.foundHost != null) {
                        Box(Modifier.size((10 * k).dp).clip(CircleShape).background(Sage))
                        Spacer(Modifier.width((10 * k).dp))
                        Text("Found ${session.phoneName ?: "your phone"}", color = Ivory, fontSize = (17 * k).sp)
                    } else {
                        CircularProgressIndicator(Modifier.size((16 * k).dp), color = Brass, strokeWidth = 2.dp)
                        Spacer(Modifier.width((10 * k).dp))
                        Text("Looking for your phone…", color = Muted, fontSize = (17 * k).sp)
                    }
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { v ->
                        code = v.filter(Char::isDigit).take(6)
                        if (code.length == 6 && !session.pairBusy) session.pair(code, address.takeIf { manual })
                    },
                    label = { Text("6-digit code") },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = (30 * k).sp, letterSpacing = (8 * k).sp, textAlign = TextAlign.Center, color = Ivory),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (manual) {
                    OutlinedTextField(
                        value = address, onValueChange = { address = it.trim() },
                        label = { Text("Phone address") }, placeholder = { Text("e.g. 192.168.43.1") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                session.pairError?.let { Text(it, color = Rose, fontSize = (14 * k).sp) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = code.length == 6 && !session.pairBusy,
                        onClick = { session.pair(code, address.takeIf { manual }) },
                    ) { Text(if (session.pairBusy) "Pairing…" else "Pair", fontSize = (16 * k).sp) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { manual = !manual }) {
                        Text(if (manual) "Find automatically" else "Enter address", color = Muted, fontSize = (14 * k).sp)
                    }
                }
            }
        }
        val pad = (36 * k).dp
        if (landscape) {
            Row(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(pad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Box(Modifier.weight(1f)) { brand() }
                Spacer(Modifier.width(pad))
                Box(Modifier.weight(1f)) { card() }
            }
        } else {
            Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(pad),
                verticalArrangement = Arrangement.spacedBy(pad, Alignment.CenterVertically),
            ) {
                brand()
                card()
            }
        }
    }
}

@Composable
private fun Step(k: Float, n: String, text: String) {
    Row(Modifier.padding(vertical = (6 * k).dp)) {
        Text(n, fontFamily = Serif, color = Brass, fontSize = (22 * k).sp, modifier = Modifier.width((28 * k).dp))
        Text(text, color = Muted, fontSize = (16 * k).sp, lineHeight = (22 * k).sp)
    }
}
