package com.detikwar.floatingclock.overlay

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.detikwar.floatingclock.data.SettingsRepository

class ClickThroughTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val repo = SettingsRepository.getInstance(applicationContext)
        repo.update { it.copy(isClickThrough = !it.isClickThrough) }
        FloatingClockService.syncSettingsIfRunning(applicationContext)
        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val enabled = SettingsRepository.getInstance(applicationContext).current.isClickThrough
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Click-Through"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (enabled) "Tembus Aktif" else "Bisa Digeser"
        }
        tile.updateTile()
    }
}
