package com.hybrid.vpn.tile

import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.hybrid.vpn.R
import com.hybrid.vpn.service.orchestrator.CascadeOrchestratorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * VPNQuickSettingsTile - Quick Settings tile for controlling the Hybrid VPN cascade
 */
class VPNQuickSettingsTile : TileService() {

    private val scope = CoroutineScope(Dispatchers.Main)

    override fun onClick() {
        super.onClick()
        toggleCascade()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    private fun toggleCascade() {
        val tile = getQsTile()
        val isActive = tile.state == Tile.STATE_ACTIVE

        scope.launch {
            val intent = Intent(this@VPNQuickSettingsTile, CascadeOrchestratorService::class.java).apply {
                action = if (isActive) {
                    CascadeOrchestratorService.ACTION_STOP_CASCADE
                } else {
                    CascadeOrchestratorService.ACTION_START_CASCADE
                }
            }
            startForegroundService(intent)

            // Update tile immediately for responsiveness
            tile.state = if (isActive) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.updateTile()
        }
    }

    private fun updateTile() {
        val tile = getQsTile()

        scope.launch {
            // Check cascade status (simplified - in reality would query service)
            // For now, show as inactive until cascade is running
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.qs_tile_label)
            tile.subtitle = getString(R.string.qs_tile_subtitle_inactive)
            tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_tile_h)
            tile.updateTile()
        }
    }

    companion object {
        const val TILE_LABEL = "Hybrid VPN"
    }
}