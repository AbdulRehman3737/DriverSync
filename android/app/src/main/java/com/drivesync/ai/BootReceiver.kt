package com.drivesync.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts syncing after the phone boots, if the user had it switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = Prefs(context)
        if (prefs.syncEnabled && prefs.isPaired && TelemetryService.hasLocationPermission(context)) {
            runCatching { TelemetryService.start(context) }
        }
    }
}
