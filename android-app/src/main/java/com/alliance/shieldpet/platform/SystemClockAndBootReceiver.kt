package com.alliance.shieldpet.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SystemClockAndBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val graph = AppRuntimeGraph.get(context)
        graph.dayTracker.refreshToday()
        graph.sessionCoordinator.onTick()
        val pending = goAsync()
        graph.appScope.launch(Dispatchers.IO) {
            try {
                graph.reminder.refresh(graph.repository.dao.getBedtimePlan(), graph.shield.rules.value)
            } finally {
                pending.finish()
            }
        }
    }
}
