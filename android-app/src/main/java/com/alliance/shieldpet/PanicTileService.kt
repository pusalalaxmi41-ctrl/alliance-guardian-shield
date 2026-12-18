package com.alliance.shieldpet

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.alliance.shieldpet.platform.AppRuntimeGraph
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Optional system shortcut. Android shows it only after the owner adds it. */
class PanicTileService : TileService() {
    private val graph by lazy { AppRuntimeGraph.get(this) }
    private var refreshJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        refreshJob?.cancel()
        refreshJob = graph.appScope.launch {
            while (true) {
                updateTileState()
                delay(5000L)
            }
        }
    }

    private fun updateTileState() {
        val shield = graph.shield
        val rules = shield.rules.value
        val left = (rules.panicUntil - System.currentTimeMillis() + 59_999L) / 60_000L
        val ready = shield.connected.value && rules.selected.isNotEmpty()
        val active = ready && left > 0
        qsTile?.apply {
            label = when {
                !ready -> "Set up Shield"
                active -> "Panic · $left min left"
                else -> "Panic · ${rules.panicMinutes} min"
            }
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { activate() } else activate()
    }

    @Suppress("DEPRECATION")
    private fun activate() {
        val shield = graph.shield
        if (shield.connected.value) shield.startPanic(shield.rules.value.panicMinutes)
        updateTileState()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("destination", "shield")
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 414, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else startActivityAndCollapse(intent)
    }

    override fun onStopListening() {
        refreshJob?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        refreshJob?.cancel()
        super.onDestroy()
    }
}
