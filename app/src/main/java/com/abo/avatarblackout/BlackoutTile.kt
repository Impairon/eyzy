package com.abo.avatarblackout

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/**
 * Quick Settings is deliberately a service switch, not an app launcher.
 * Android owns accessibility-service permission; this tile can only control
 * Swizy after the user has enabled that service in system Settings.
 */
class BlackoutTile : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        val service = AvatarService.instance
        if (service == null) {
            Toast.makeText(
                this,
                translate("Enable Swizy in Android Accessibility settings first."),
                Toast.LENGTH_LONG
            ).show()
            update()
            return
        }

        val shouldEnable = !Prefs.isEnabled(this)
        Prefs.set(this, shouldEnable)
        if (!shouldEnable || Prefs.tileAction(this) != Prefs.TileAction.START_APP_AND_PAW) {
            service.dismissManualHideControl()
        }
        service.refresh()

        if (shouldEnable &&
            Prefs.tileAction(this) == Prefs.TileAction.START_APP_AND_PAW
        ) {
            service.summonManualHideControl()
        }

        update()
    }

    private fun update() {
        val tile = qsTile ?: return
        val serviceConnected = AvatarService.instance != null
        val enabled = serviceConnected && Prefs.isEnabled(this)
        tile.label = translate(if (enabled) "Swizy on" else "Swizy")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = translate(if (serviceConnected) {
                if (enabled) "Protection active" else "Protection paused"
            } else {
                "Enable accessibility service"
            })
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun translate(value: String): String {
        val language = if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val locales = getSystemService(android.app.LocaleManager::class.java).applicationLocales
                if (!locales.isEmpty) locales[0].language else null
            }.getOrNull()
        } else null
        val selected = language?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("avb", MODE_PRIVATE).getString("app_language", "ar")
            ?: "ar"
        return UiText.translate(value, selected, this)
    }
}
