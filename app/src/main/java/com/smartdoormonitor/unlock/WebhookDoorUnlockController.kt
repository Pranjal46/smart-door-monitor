package com.smartdoormonitor.unlock

import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.WebhookMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class WebhookDoorUnlockController : DoorUnlockController {
    override suspend fun unlock(settings: AppSettings): UnlockResult = withContext(Dispatchers.IO) {
        val rawUrl = settings.webhookUrl.trim()
        if (rawUrl.isBlank()) {
            return@withContext UnlockResult.Error("Webhook URL is empty. Configure it in Settings.")
        }
        if (!rawUrl.startsWith("http://", ignoreCase = true) &&
            !rawUrl.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext UnlockResult.Error("Webhook URL must start with http:// or https://")
        }

        var connection: HttpURLConnection? = null
        try {
            val url = URL(rawUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = settings.webhookMethod.name
                connectTimeout = 6_000
                readTimeout = 6_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "SmartDoorMonitor/1.0")
                if (settings.webhookAuthHeader.isNotBlank()) {
                    setRequestProperty("Authorization", settings.webhookAuthHeader.trim())
                }
                if (settings.webhookMethod == WebhookMethod.POST) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { out ->
                        out.write("""{"action":"unlock","source":"smart_door_monitor"}""".toByteArray())
                    }
                }
            }

            val code = connection.responseCode
            if (code in 200..299) {
                UnlockResult.Success("Webhook unlock sent (HTTP $code).")
            } else {
                val errorBody = runCatching {
                    connection.errorStream?.bufferedReader()?.readText()?.take(80)
                }.getOrNull().orEmpty()
                val suffix = if (errorBody.isNotBlank()) ": $errorBody" else ""
                UnlockResult.Error("Webhook failed with HTTP $code$suffix")
            }
        } catch (e: Exception) {
            UnlockResult.Error(
                "Webhook error: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        } finally {
            connection?.disconnect()
        }
    }
}
