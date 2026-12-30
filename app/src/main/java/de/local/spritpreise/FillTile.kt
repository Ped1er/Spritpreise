package de.local.spritpreise

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.*
import de.local.spritpreise.core.*

/** Kachel „Tankfüllung eintragen“ in den Schnelleinstellungen */
class FillTile : TileService() {
    override fun onStartListening() { super.onStartListening(); qsTile?.apply { label = tr(S.fill_add); state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() { super.onClick(); if (isLocked) unlockAndRun(::open) else open() }
    /** Ohne Fahrzeug öffnet sich nur die App */
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") @Suppress("DEPRECATION")
    private fun open() { val i = Intent(this, MainActivity::class.java).setAction(SHORTCUT).putExtra("shortcut", "fill").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) else startActivityAndCollapse(i) }
}
