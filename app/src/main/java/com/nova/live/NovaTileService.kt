package com.nova.live

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class NovaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val ctx = applicationContext
        if (Prefs.wakeEnabled(ctx)) {
            Prefs.setWakeEnabled(ctx, false)
            NovaWakeService.stop(ctx)
            refreshTile()
            return
        }
        val ready = Prefs.apiKey(ctx).isNotBlank() &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ready) {
            Prefs.setWakeEnabled(ctx, true)
            if (NovaWakeService.start(ctx)) {
                refreshTile()
                return
            }
            Prefs.setWakeEnabled(ctx, false)
        }
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_SETUP_WAKE, true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        ctx,
                        0,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Throwable) {
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile: Tile = qsTile ?: return
        val active = Prefs.wakeEnabled(this)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Nova Wake"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "Listening" else "Off"
        }
        try {
            tile.icon = Icon.createWithResource(this, R.drawable.ic_launcher_fg)
        } catch (_: Throwable) {
        }
        tile.updateTile()
    }
}
