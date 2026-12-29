package com.smartdoormonitor.unlock

import com.smartdoormonitor.data.AppSettings

class AccessibilityDoorUnlockController : DoorUnlockController {
    override suspend fun unlock(settings: AppSettings): UnlockResult {
        val service = HomeMateUnlockService.instance
            ?: return UnlockResult.Error(
                "Accessibility service is off. Enable 'Smart Door Unlock (HomeMate)' in Settings."
            )

        return service.performHomeMateUnlock(
            targetPackage = settings.homeMatePackageName,
            targetButtonText = settings.homeMateButtonText
        )
    }
}
