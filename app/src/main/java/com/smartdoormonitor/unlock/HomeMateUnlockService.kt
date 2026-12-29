package com.smartdoormonitor.unlock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartdoormonitor.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class HomeMateUnlockService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        Log.i(TAG, "HomeMateUnlockService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active inspection happens on demand during unlock requests.
    }

    override fun onInterrupt() {
        Log.w(TAG, "HomeMateUnlockService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isConnected.value = false
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        instance = null
        super.onDestroy()
    }

    suspend fun performHomeMateUnlock(
        targetPackage: String,
        targetButtonText: String
    ): UnlockResult {
        val cleanPackage = targetPackage.trim()
        val cleanLabel = targetButtonText.trim()

        if (cleanPackage.isEmpty()) {
            return UnlockResult.Error("HomeMate Smart package name is empty.")
        }
        if (cleanLabel.isEmpty()) {
            return UnlockResult.Error("Unlock button text is empty.")
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(cleanPackage)?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
        } ?: return UnlockResult.Error("App '$cleanPackage' is not installed.")

        try {
            startActivity(launchIntent)
        } catch (e: Exception) {
            return UnlockResult.Error("Could not launch '$cleanPackage': ${e.localizedMessage}")
        }

        // Wait for HomeMate Smart window to settle (~1000ms)
        delay(INITIAL_SETTLE_DELAY_MS)

        val matchedNode = waitForTargetNode(cleanPackage, cleanLabel, MAX_SEARCH_TIMEOUT_MS)
        if (matchedNode == null) {
            returnToMonitorApp()
            return UnlockResult.Error(
                "Could not find '$cleanLabel' button inside $cleanPackage."
            )
        }

        val clicked = clickNodeOrGesture(matchedNode)
        if (!clicked) {
            returnToMonitorApp()
            return UnlockResult.Error(
                "Found '$cleanLabel' but could not perform tap action."
            )
        }

        // Give the unlock command a moment to register, then exit back twice
        delay(BACK_STEP_DELAY_MS)
        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(BACK_STEP_DELAY_MS)
        performGlobalAction(GLOBAL_ACTION_BACK)

        // Ensure Smart Door Monitor returns to foreground even if back stack differed
        delay(RETURN_VERIFY_DELAY_MS)
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (activePkg != packageName) {
            bringMonitorToFront()
        }

        return UnlockResult.Success("Door unlock triggered via HomeMate Smart.")
    }

    private suspend fun waitForTargetNode(
        targetPackage: String,
        targetText: String,
        timeoutMs: Long
    ): AccessibilityNodeInfo? {
        return withTimeoutOrNull(timeoutMs) {
            val normalizedTarget = targetText.lowercase()
            while (true) {
                val roots = collectCandidateRoots(targetPackage)
                for (root in roots) {
                    val found = findMatchingNode(root, normalizedTarget)
                    if (found != null) return@withTimeoutOrNull found
                }
                delay(NODE_POLL_INTERVAL_MS)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    }

    private fun collectCandidateRoots(targetPackage: String): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            rootInActiveWindow?.let { active ->
                if (active.packageName?.toString() == targetPackage) {
                    roots.add(active)
                }
            }
        }
        runCatching {
            windows?.forEach { window ->
                val root = window.root ?: return@forEach
                if (root.packageName?.toString() == targetPackage && roots.none { it == root }) {
                    roots.add(root)
                }
            }
        }
        if (roots.isEmpty()) {
            runCatching {
                rootInActiveWindow?.let { roots.add(it) }
            }
        }
        return roots
    }

    private fun findMatchingNode(
        root: AccessibilityNodeInfo,
        normalizedTarget: String
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var partialMatch: AccessibilityNodeInfo? = null
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_SCANNED) {
            val node = queue.removeFirst()
            visited++

            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val contentDesc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()?.trim()?.lowercase().orEmpty()
            } else {
                ""
            }

            if (text == normalizedTarget || contentDesc == normalizedTarget) {
                return node
            }

            if (partialMatch == null &&
                (text.contains(normalizedTarget) ||
                    contentDesc.contains(normalizedTarget) ||
                    hint.contains(normalizedTarget))
            ) {
                partialMatch = node
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        return partialMatch
    }

    private suspend fun clickNodeOrGesture(node: AccessibilityNodeInfo): Boolean {
        // 1. Direct ACTION_CLICK if clickable
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }

        // 2. Walk up to 4 ancestors to find a clickable container (common in Compose/React/Flutter apps)
        var parent: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (parent != null && depth < 4) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            parent = parent.parent
            depth++
        }

        // 3. Fallback to gesture tap at node center bounds
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (!bounds.isEmpty && bounds.centerX() >= 0 && bounds.centerY() >= 0) {
            return dispatchTapGesture(bounds.exactCenterX(), bounds.exactCenterY())
        }

        // 4. Last attempt: raw ACTION_CLICK even if isClickable reported false
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        return suspendCancellableCoroutine { continuation ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
                null
            )
            if (!dispatched && continuation.isActive) {
                continuation.resume(false)
            }
        }
    }

    private suspend fun returnToMonitorApp() {
        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(BACK_STEP_DELAY_MS)
        bringMonitorToFront()
    }

    private fun bringMonitorToFront() {
        runCatching {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            startActivity(intent)
        }
    }

    companion object {
        private const val TAG = "HomeMateUnlockService"
        private const val INITIAL_SETTLE_DELAY_MS = 1_000L
        private const val BACK_STEP_DELAY_MS = 500L
        private const val RETURN_VERIFY_DELAY_MS = 350L
        private const val NODE_POLL_INTERVAL_MS = 300L
        private const val MAX_SEARCH_TIMEOUT_MS = 8_000L
        private const val MAX_NODES_SCANNED = 600

        @Volatile
        var instance: HomeMateUnlockService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
