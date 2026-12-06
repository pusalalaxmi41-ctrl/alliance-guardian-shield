package com.alliance.shieldpet.platform

import android.os.SystemClock
import com.alliance.shieldpet.domain.MonotonicClock

object SystemMonotonicClock : MonotonicClock {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
}
