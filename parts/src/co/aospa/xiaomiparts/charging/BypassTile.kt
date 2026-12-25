/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.SmartCharge.State

class BypassTile : TileService() {
    private val listener: (State) -> Unit = { status ->
        qsTile?.apply {
            state = when (status) {
                State.ON -> Tile.STATE_ACTIVE
                State.OFF -> Tile.STATE_INACTIVE
                else -> Tile.STATE_UNAVAILABLE
            }
            subtitle = if (BypassCharging.changingMode) getString(R.string.charging_switching)
            else when (status) {
                State.OFF -> getString(R.string.bypass_experimental)
                State.UNPLUGGED -> getString(R.string.bypass_tile_unplugged)
                State.UNAVAILABLE -> getString(R.string.bypass_unavailable)
                State.ON -> getString(R.string.bypass_tile_active)
            }
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        BypassCharging.observe(listener)
    }

    override fun onStopListening() {
        BypassCharging.stopObserving(listener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val state = qsTile?.state ?: return
        if (state == Tile.STATE_UNAVAILABLE) return
        val action = Runnable {
            if (qsTile?.state == state && !BypassCharging.changingMode) {
                BypassCharging.setEnabled(state == Tile.STATE_INACTIVE)
            }
        }
        if (isLocked) unlockAndRun(action) else action.run()
    }
}
