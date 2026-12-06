package com.drivesync.ai

import android.Manifest
import com.drivesync.ai.carlink.CarLink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    /** bumped on resume so permission rows re-check after the user returns from Settings */
    private val resumeCount = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF38BDF8))) {
                Surface(Modifier.fillMaxSize()) { SetupScreen(resumeCount.intValue) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount.intValue++
    }
}

@Composable
private fun SetupScreen(resumeCount: Int) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()

    var server by remember { mutableStateOf(prefs.serverUrl) }
    var code by remember { mutableStateOf("") }
    var paired by remember { mutableStateOf(prefs.isPaired) }
    var pairStatus by remember { mutableStateOf<String?>(null) }
    // If sharing was switched on but the service is not running (app updated, killed by the system),
    // resume it as soon as the app is opened.
    val canSync = prefs.syncEnabled && TelemetryService.hasLocationPermission(context)
    LaunchedEffect(Unit) {
        if (canSync && !TelemetryService.running) runCatching { TelemetryService.start(context) }
    }
    var syncOn by remember { mutableStateOf(canSync) }
    var destination by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
    }

    // live status line
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            val last = CarState.lastUploadTs
            status = buildString {
                append(if (TelemetryService.running) "Syncing" else "Stopped")
                if (last > 0) append(" · last upload ${(System.currentTimeMillis() - last) / 1000}s ago")
                if (CarState.queued > 0) append(" · ${CarState.queued} queued")
                CarState.media?.let { append("\n♪ ${it.title} – ${it.artist}") }
                CarState.nav?.let { append("\n➜ ${it.nextTurn ?: "Navigating"}") }
                CarState.lastError?.let { append("\n⚠ $it") }
            }
            delay(1000)
        }
    }

    // re-read on resume / after permission results
    val key = resumeCount + refresh
    val notifAccess = remember(key) { DriveSyncNotificationListener.isEnabled(context) }
    val location = remember(key) { TelemetryService.hasLocationPermission(context) }
    val bgLocation = remember(key) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val notifications = remember(key) {
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val battery = remember(key) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("DriveSync", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Section("1. Pair with your dashboard") {
            if (paired) {
                Text("Paired with ${prefs.serverUrl}")
                TextButton(onClick = {
                    TelemetryService.stop(context)
                    prefs.deviceToken = null
                    prefs.syncEnabled = false
                    syncOn = false
                    paired = false
                }) { Text("Unpair") }
            } else {
                OutlinedTextField(
                    value = server, onValueChange = { server = it },
                    label = { Text("Server address") },
                    placeholder = { Text("https://xxxx.lambda-url.us-east-1.on.aws") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = code, onValueChange = { v -> code = v.filter(Char::isDigit).take(6) },
                    label = { Text("6-digit code from the dashboard") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                Button(
                    enabled = server.isNotBlank() && code.length == 6,
                    onClick = {
                        val url = server.trim().trimEnd('/')
                        val parsed = url.toHttpUrlOrNull()
                        if (parsed == null || parsed.encodedPath != "/" || url.count { it == ':' } > 2) {
                            pairStatus = "That server address isn't valid. Example: https://xxxx.lambda-url.us-east-1.on.aws"
                            return@Button
                        }
                        pairStatus = "Pairing…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ApiClient.pair(url, code, "${Build.MANUFACTURER} ${Build.MODEL}") }
                            }
                            result.onSuccess { token ->
                                prefs.serverUrl = url
                                prefs.deviceToken = token
                                paired = true
                                pairStatus = null
                                code = ""
                            }.onFailure { pairStatus = "Pairing failed: ${it.message}" }
                        }
                    },
                ) { Text("Pair") }
                pairStatus?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }

        Section("2. Permissions") {
            PermissionRow("Notification access (Google Maps + Spotify)", notifAccess) {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            PermissionRow("Location", location) {
                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            if (Build.VERSION.SDK_INT >= 33) {
                PermissionRow("Notifications", notifications) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
            PermissionRow("Battery: don't restrict", battery) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                PermissionRow("Location \"Allow all the time\" (optional: auto-start after reboot)", bgLocation, enabled = location) {
                    openAppSettings(context)
                }
            }
        }

        Section("3. Sync while driving") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Share my drive", Modifier.weight(1f))
                Switch(
                    checked = syncOn,
                    enabled = location,
                    onCheckedChange = { on ->
                        prefs.syncEnabled = on
                        syncOn = on
                        if (on) TelemetryService.start(context) else TelemetryService.stop(context)
                    },
                )
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }

        Section("4. Start a trip") {
            OutlinedTextField(
                value = destination, onValueChange = { destination = it },
                label = { Text("Where to?") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            var finding by remember { mutableStateOf(false) }
            Button(enabled = destination.isNotBlank() && !finding, onClick = {
                val name = destination.trim()
                finding = true
                scope.launch {
                    // Look the place up first, so the dashboard can draw the route and Maps goes to the same point.
                    val place = withContext(Dispatchers.IO) { Destinations.find(context, name) }
                    finding = false
                    prefs.setDestination(name, place?.first, place?.second)
                    val q = place?.let { "${it.first},${it.second}" } ?: name
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q)))
                        .setPackage(MapsNotificationParser.GOOGLE_MAPS)
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(q))))
                    }
                }
            }) { Text(if (finding) "Finding place…" else "Navigate with Google Maps") }
        }

        Section("5. Car display") { CarDisplaySection(syncOn) }
        Spacer(Modifier.padding(8.dp))
    }
}

/** Pairs the DriveSync Car app on the head unit with this phone (local network only). */
@Composable
private fun CarDisplaySection(syncOn: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pairing = remember { CarLink.pairing(context) }
    var code by remember { mutableStateOf(pairing.code) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var paired by remember { mutableIntStateOf(pairing.pairedCount) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            code = pairing.code?.takeIf { now < pairing.codeExpiresAt }
            paired = pairing.pairedCount
            delay(1000)
        }
    }
    val seen = CarLink.lastDisplaySeen

    Text(
        "Shows your music, Google Maps directions and a live map on the car's screen. " +
            "Turn on your phone's hotspot, connect the head unit to it and open DriveSync Car there.",
        style = MaterialTheme.typography.bodySmall,
    )
    when {
        !syncOn -> Text("Switch on \"Share my drive\" above first: the car display reads from it.", color = MaterialTheme.colorScheme.error)
        code != null -> {
            val left = ((pairing.codeExpiresAt - now) / 1000).coerceAtLeast(0)
            Text(code!!.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
            Text("Enter this on the car screen · expires in ${left / 60}:${"%02d".format(left % 60)}", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { pairing.cancelCode(); code = null }) { Text("Cancel") }
        }
        else -> Button(onClick = { code = pairing.newCode() }) { Text(if (paired > 0) "Pair another car display" else "Pair car display") }
    }
    if (syncOn) {
        val status = when {
            seen > 0 && now - seen < 10_000 -> "Car display connected"
            paired > 0 -> "$paired car display${if (paired > 1) "s" else ""} paired · not connected right now"
            else -> null
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val addresses = remember(now / 10_000) { CarLink.localAddresses() }
        if (addresses.isNotEmpty()) {
            Text("Phone address (if the car screen asks): ${addresses.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (paired > 0) TextButton(onClick = { pairing.forgetAll(); paired = 0 }) { Text("Forget car displays") }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, enabled: Boolean = true, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (granted) "✓" else "•", color = if (granted) Color(0xFF22C55E) else Color(0xFFF43F5E), modifier = Modifier.padding(end = 8.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (!granted) OutlinedButton(onClick = onGrant, enabled = enabled) { Text("Allow") }
    }
}

private fun openAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
}
