package com.hybrid.vpn.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hybrid.vpn.data.ConfigRepository
import com.hybrid.vpn.service.orchestrator.CascadeOrchestratorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * BootReceiver - Handles BOOT_COMPLETED and QUICKBOOT_POWERON to auto-start the cascade
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "android.intent.action.LOCKED_BOOT_COMPLETED") {

            // Check if autostart is enabled in settings
            val autostartEnabled = runBlocking {
                ConfigRepository(context).generalSettingsFlow.first().bootAutostart
            }

            if (autostartEnabled) {
                // Start the cascade orchestrator service
                val serviceIntent = Intent(context, CascadeOrchestratorService::class.java).apply {
                    action = CascadeOrchestratorService.ACTION_START_CASCADE
                }
                context.startForegroundService(serviceIntent)
            }
        }
    }
}

/**
 * NetworkChangeReceiver - Handles network connectivity changes
 * Can be used to trigger cascade restart on network changes
 */
class NetworkChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == "android.net.conn.CONNECTIVITY_CHANGE") {
            // Network changed - could trigger health check or restart
            // For now, just log - the watchdog in CascadeOrchestratorService handles this
        }
    }
}

/**
 * PackageChangeReceiver - Handles app install/uninstall/update
 * Useful for per-app VPN list updates
 */
class PackageChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val packageName = intent.data?.schemeSpecificPart

        when (action) {
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED -> {
                if (packageName != null) {
                    // Notify TProxyService to update allowed/disallowed apps
                    // This would be done via IPC or shared preferences
                }
            }
        }
    }
}