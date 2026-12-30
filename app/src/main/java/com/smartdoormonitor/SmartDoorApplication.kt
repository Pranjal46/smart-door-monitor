package com.smartdoormonitor

import android.app.Application
import com.smartdoormonitor.services.ScreenWakeHelper

class SmartDoorApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ScreenWakeHelper.ensureAlertChannel(this)
    }

    override fun onTerminate() {
        container.rtspPlayerManager.release()
        container.backgroundMotionPlayerManager.release()
        super.onTerminate()
    }
}
