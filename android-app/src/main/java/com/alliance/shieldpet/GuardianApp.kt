package com.alliance.shieldpet

import android.app.Application
import com.alliance.shieldpet.platform.AppRuntimeGraph

class GuardianApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppRuntimeGraph.get(this)
    }
}
