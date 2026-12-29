package com.smartdoormonitor.unlock

import com.smartdoormonitor.data.AppSettings

sealed class UnlockResult {
    data class Success(val message: String) : UnlockResult()
    data class CooldownActive(val remainingSeconds: Int) : UnlockResult()
    data class Error(val reason: String) : UnlockResult()
}

interface DoorUnlockController {
    suspend fun unlock(settings: AppSettings): UnlockResult
}
