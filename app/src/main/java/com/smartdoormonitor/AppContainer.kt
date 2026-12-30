package com.smartdoormonitor

import android.content.Context
import com.smartdoormonitor.data.AppStateManager
import com.smartdoormonitor.data.PhotoRepository
import com.smartdoormonitor.data.SettingsRepository
import com.smartdoormonitor.player.RtspPlayerManager
import com.smartdoormonitor.unlock.DoorUnlockCoordinator

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsRepository = SettingsRepository(appContext)
    val photoRepository = PhotoRepository(appContext)
    val appStateManager = AppStateManager()
    val unlockCoordinator = DoorUnlockCoordinator()
    val rtspPlayerManager = RtspPlayerManager(appContext)
    val backgroundMotionPlayerManager = RtspPlayerManager(appContext, disableAudio = true)
}
