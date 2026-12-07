package com.shazverse.srkclip

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: tap to start (opens the capture prompt) or stop a recording. */
class RecordTileService : TileService() {

    private val listener: () -> Unit = { update() }

    override fun onStartListening() {
        RecorderState.addListener(listener)
        update()
    }

    override fun onStopListening() {
        RecorderState.removeListener(listener)
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (RecorderState.isBusy) {
            RecorderService.stop(this)
            return
        }
        val i = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_AUTOSTART, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }

    private fun update() {
        val t = qsTile ?: return
        t.state = if (RecorderState.isBusy) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (RecorderState.isBusy) "Stop SRK Clip" else getString(R.string.tile_label)
        t.updateTile()
    }
}
