package com.aircast.app.send

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.ui.MainActivity

/** The button in Android's quick settings: shares to the last TV, or stops. Android itself still asks about the screen. */
class ShareTile : TileService() {
    private val sharing get() = ScreenShareService.phase != ScreenShareService.Phase.IDLE

    override fun onStartListening() = paint()

    private fun paint() {
        val t = qsTile ?: return
        t.state = if (sharing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "AirCast"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (sharing) ScreenShareService.tvName else App.instance.prefs.lastTvName.ifEmpty { "Share screen" }
        t.updateTile()
    }

    override fun onClick() {
        if (sharing) { ScreenShareService.stop(this); qsTile?.run { state = Tile.STATE_INACTIVE; updateTile() }; return }
        if (isLocked) unlockAndRun(::open) else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val i = intent(this)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    companion object {
        fun intent(c: Context): Intent = Intent(c, MainActivity::class.java).setAction(MainActivity.CONNECT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Android 13 and later can add the button for you. Before that, people drag it there themselves. */
        @SuppressLint("NewApi")
        fun offer(c: Context, byHand: () -> Unit) {
            if (Build.VERSION.SDK_INT < 33) { byHand(); return }
            val bar = c.getSystemService(android.app.StatusBarManager::class.java)
            runCatching {
                bar.requestAddTileService(android.content.ComponentName(c, ShareTile::class.java), "AirCast", Icon.createWithResource(c, R.drawable.ic_stat), c.mainExecutor) { result ->
                    if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) App.instance.say("The button is in your quick settings already.")
                    else if (result >= android.app.StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE) byHand()
                }
            }.onFailure { byHand() }
        }
    }
}
