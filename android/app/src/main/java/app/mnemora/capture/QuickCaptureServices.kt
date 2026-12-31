package app.mnemora.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * "Keep in Mnemora" Android share target receiver.
 * Phase 1 wires incoming ACTION_SEND text/images directly into EncryptedVaultDatabase + encrypted image storage.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                // Save shared link/text/image into encrypted database before finishing.
            }
        }
        finish()
    }
}

/**
 * Quick Settings tile for one-tap capture/pause without entering stealth mode.
 */
class KeepInMnemoraTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Keep in Mnemora"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // Phase 1: trigger immediate snapshot save or pause toggle and update tile state from real DB status.
    }
}
