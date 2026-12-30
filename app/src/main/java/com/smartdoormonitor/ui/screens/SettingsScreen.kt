package com.smartdoormonitor.ui.screens

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.PermissionStatus
import com.smartdoormonitor.data.PhotoFitMode
import com.smartdoormonitor.data.ScreenOrientationMode
import com.smartdoormonitor.data.SlideshowFolderInfo
import com.smartdoormonitor.data.SlideshowSourceType
import com.smartdoormonitor.data.TriggerSource
import com.smartdoormonitor.data.UnlockMode
import com.smartdoormonitor.data.WebhookMethod
import com.smartdoormonitor.services.TtsVoiceOption
import com.smartdoormonitor.ui.components.AppPickerDialog
import com.smartdoormonitor.ui.components.VoicePickerDialog
import com.smartdoormonitor.ui.theme.MonitorColors
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    permissions: PermissionStatus,
    folderInfo: SlideshowFolderInfo,
    availableVoices: List<TtsVoiceOption>,
    isImportingPhotos: Boolean,
    photoStatusMessage: String?,
    testUnlockMessage: String?,
    testUnlockIsError: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onPickGooglePhotos: () -> Unit,
    onClearCachedPhotos: () -> Unit,
    onPickSlideshowFolder: () -> Unit,
    onOpenMotionZoneEditor: () -> Unit,
    onPreviewVoice: () -> Unit,
    onOpenTtsSettings: () -> Unit,
    onTestStream: () -> Unit,
    onTestUnlock: () -> Unit,
    onTestVoicePrompt: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenFullScreenIntentSettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onBackToIdle: () -> Unit
) {
    var showTriggerAppPicker by remember { mutableStateOf(false) }
    var showHomeMateAppPicker by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showRtspPassword by remember { mutableStateOf(false) }

    // Keep local text state decoupled from async DataStore emissions so typing never jumps the cursor
    var rtspUrl by remember { mutableStateOf(settings.rtspUrl) }
    var subStreamUrl by remember { mutableStateOf(settings.subStreamRtspUrl) }
    var triggerPkg by remember { mutableStateOf(settings.triggerPackageName) }
    var triggerKeywords by remember { mutableStateOf(settings.triggerKeywords) }
    var voicePromptText by remember { mutableStateOf(settings.voicePromptText) }
    var voiceKeywords by remember { mutableStateOf(settings.voiceTriggerKeywords) }
    var homeMatePkg by remember { mutableStateOf(settings.homeMatePackageName) }
    var homeMateBtnText by remember { mutableStateOf(settings.homeMateButtonText) }
    var webhookUrl by remember { mutableStateOf(settings.webhookUrl) }
    var webhookAuth by remember { mutableStateOf(settings.webhookAuthHeader) }

    if (showTriggerAppPicker) {
        AppPickerDialog(
            title = "Pick Trigger App (e.g. Tapo)",
            selectedPackage = triggerPkg,
            onSelect = { pkg ->
                triggerPkg = pkg
                onUpdateSettings { it.copy(triggerPackageName = pkg) }
            },
            onDismiss = { showTriggerAppPicker = false }
        )
    }

    if (showHomeMateAppPicker) {
        AppPickerDialog(
            title = "Pick Unlock App (HomeMate Smart)",
            selectedPackage = homeMatePkg,
            onSelect = { pkg ->
                homeMatePkg = pkg
                onUpdateSettings { it.copy(homeMatePackageName = pkg) }
            },
            onDismiss = { showHomeMateAppPicker = false }
        )
    }

    if (showVoicePicker) {
        VoicePickerDialog(
            voices = availableVoices,
            selectedVoiceName = settings.selectedVoiceName,
            onSelectVoice = { voiceName ->
                onUpdateSettings { it.copy(selectedVoiceName = voiceName) }
            },
            onDismiss = { showVoicePicker = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MonitorColors.SurfaceDark)
    ) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MonitorColors.PureBlack.copy(alpha = 0.7f))
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBackToIdle) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Idle",
                        tint = MonitorColors.TextPrimary
                    )
                }
                Column {
                    Text(
                        text = "Smart Door Monitor",
                        color = MonitorColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Kiosk Settings & Permissions",
                        color = MonitorColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Button(
                onClick = onTestStream,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MonitorColors.AccentBlue,
                    contentColor = Color(0xFF04131E)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test Stream", fontWeight = FontWeight.SemiBold)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Permission Status Panel
            item {
                SettingsCard(
                    title = "Permissions Checklist",
                    icon = Icons.Rounded.Security
                ) {
                    PermissionRow(
                        title = "Notification Listener Access",
                        subtitle = "Detects Tapo motion & person alerts",
                        granted = permissions.notificationListenerGranted,
                        onClick = onOpenNotificationListenerSettings
                    )
                    PermissionRow(
                        title = "Accessibility Service (HomeMate Unlock)",
                        subtitle = "Clicks 'Unlock Door' inside HomeMate Smart",
                        granted = permissions.accessibilityGranted,
                        onClick = onOpenAccessibilitySettings
                    )
                    PermissionRow(
                        title = "Draw Over Other Apps",
                        subtitle = "Brings live camera feed forward immediately",
                        granted = permissions.overlayGranted,
                        onClick = onOpenOverlaySettings
                    )
                    PermissionRow(
                        title = "Full-Screen Intent Alerts",
                        subtitle = "Wakes lock screen reliably on Android 14+",
                        granted = permissions.fullScreenIntentGranted,
                        onClick = onOpenFullScreenIntentSettings
                    )
                    PermissionRow(
                        title = "Microphone (RECORD_AUDIO)",
                        subtitle = "Required for hands-free voice unlock",
                        granted = permissions.microphoneGranted,
                        onClick = onRequestMicrophone
                    )
                    PermissionRow(
                        title = "Post Notifications",
                        subtitle = "Required for silent wakeup fallback on Android 13+",
                        granted = permissions.postNotificationsGranted,
                        onClick = onRequestPostNotifications
                    )
                    PermissionRow(
                        title = "Ignore Battery Optimizations",
                        subtitle = "Keeps listener alive 24/7 on OxygenOS",
                        granted = permissions.batteryOptimizationIgnored,
                        onClick = onOpenBatteryOptimization
                    )

                    TextButton(
                        onClick = onOpenAppDetails,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(
                            text = "Restricted setting? Open App Info → ⋮ Allow",
                            fontSize = 12.sp,
                            color = MonitorColors.AccentBlue
                        )
                    }
                }
            }

            // 2. Camera RTSP Stream
            item {
                SettingsCard(
                    title = "Camera RTSP Stream",
                    icon = Icons.Rounded.Videocam
                ) {
                    OutlinedTextField(
                        value = rtspUrl,
                        onValueChange = {
                            rtspUrl = it
                            onUpdateSettings { s -> s.copy(rtspUrl = it) }
                        },
                        label = { Text("RTSP URL") },
                        placeholder = { Text(AppSettings.DEFAULT_RTSP_URL) },
                        singleLine = true,
                        visualTransformation = if (showRtspPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showRtspPassword = !showRtspPassword }) {
                                Icon(
                                    imageVector = if (showRtspPassword) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = "Toggle URL visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = subStreamUrl,
                        onValueChange = {
                            subStreamUrl = it
                            onUpdateSettings { s -> s.copy(subStreamRtspUrl = it) }
                        },
                        label = { Text("Sub-Stream URL Override (optional)") },
                        placeholder = { Text(AppSettings.deriveSubStreamUrl(rtspUrl).ifBlank { "rtsp://…/stream2" }) },
                        supportingText = {
                            val resolved = if (subStreamUrl.isBlank()) {
                                val derived = AppSettings.deriveSubStreamUrl(rtspUrl)
                                val display = if (showRtspPassword) {
                                    derived
                                } else {
                                    derived.replace(
                                        Regex("^(rtsp://)[^/]+@", RegexOption.IGNORE_CASE),
                                        "$1•••@"
                                    )
                                }
                                "Auto: $display"
                            } else {
                                "Using custom sub-stream override for local motion detection"
                            }
                            Text(resolved)
                        },
                        singleLine = true,
                        visualTransformation = if (showRtspPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = "Uses RTP over TCP (ExoPlayer Media3 1.11.2) with low-latency buffering and automatic reconnect.",
                        color = MonitorColors.TextMuted,
                        fontSize = 12.sp
                    )

                    ToggleRow(
                        title = "Mute camera audio by default",
                        subtitle = "You can also toggle mute on the live feed",
                        checked = settings.muteStreamAudio,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(muteStreamAudio = checked) }
                        }
                    )

                    OutlinedButton(
                        onClick = onTestStream,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Test RTSP Stream")
                    }
                }
            }

            // 3. Motion Trigger & Live Duration
            item {
                SettingsCard(
                    title = "Motion Trigger & Duration",
                    icon = Icons.Rounded.NotificationsActive
                ) {
                    Text(
                        text = "Trigger Source",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TriggerSource.entries.forEach { source ->
                            FilterChip(
                                selected = settings.triggerSource == source,
                                onClick = {
                                    onUpdateSettings { it.copy(triggerSource = source) }
                                },
                                label = { Text(source.label, fontSize = 12.sp) }
                            )
                        }
                    }

                    Button(
                        onClick = onOpenMotionZoneEditor,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MonitorColors.AccentBlue,
                            contentColor = Color(0xFF04131E)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CropFree,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Configure Motion Zone & Sensitivity", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "Current ROI: Sensitivity %d · Min Area %d%% · Dwell %.1fs",
                            settings.motionSensitivity,
                            settings.motionMinAreaPercent,
                            settings.motionDwellSeconds
                        ),
                        color = MonitorColors.TextMuted,
                        fontSize = 12.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = triggerPkg,
                            onValueChange = {
                                triggerPkg = it
                                onUpdateSettings { s -> s.copy(triggerPackageName = it) }
                            },
                            label = { Text("Trigger App Package") },
                            placeholder = { Text(AppSettings.DEFAULT_TRIGGER_PACKAGE) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { showTriggerAppPicker = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick")
                        }
                    }

                    OutlinedTextField(
                        value = triggerKeywords,
                        onValueChange = {
                            triggerKeywords = it
                            onUpdateSettings { s -> s.copy(triggerKeywords = it) }
                        },
                        label = { Text("Optional Keyword Filter (comma-separated)") },
                        placeholder = { Text("motion, person, door, detected") },
                        supportingText = {
                            Text("Leave empty to trigger on all notifications from this app.")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    SliderSetting(
                        label = "Live Feed Duration",
                        valueText = "${settings.liveDurationSeconds}s",
                        value = settings.liveDurationSeconds.toFloat(),
                        valueRange = 15f..120f,
                        steps = 20,
                        onValueChange = { v ->
                            val snapped = ((v / 5f).roundToInt() * 5).coerceIn(15, 120)
                            onUpdateSettings { it.copy(liveDurationSeconds = snapped) }
                        }
                    )

                    ToggleRow(
                        title = "Auto-Extend on Movement",
                        subtitle = "Checks video frames in the final 15s and extends if someone is still moving",
                        checked = settings.autoExtendOnMotion,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(autoExtendOnMotion = checked) }
                        }
                    )

                    if (settings.autoExtendOnMotion) {
                        Text(
                            text = "Max Auto-Extend Cap",
                            color = MonitorColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppSettings.MAX_LIVE_CAP_OPTIONS.forEach { seconds ->
                                val label = if (seconds >= 60 && seconds % 60 == 0) {
                                    "${seconds / 60}m"
                                } else {
                                    "${seconds}s"
                                }
                                FilterChip(
                                    selected = settings.maxLiveExtendCapSeconds == seconds,
                                    onClick = {
                                        onUpdateSettings { it.copy(maxLiveExtendCapSeconds = seconds) }
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                    ToggleRow(
                        title = "Auto-Clear Tapo Notifications",
                        subtitle = "Dismisses handled and stale trigger notifications so they don't pile up",
                        checked = settings.autoClearTriggerNotifications,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(autoClearTriggerNotifications = checked) }
                        }
                    )
                }
            }

            // 4. Voice Prompt & Hands-Free Unlock
            item {
                val selectedVoiceLabel = remember(availableVoices, settings.selectedVoiceName) {
                    if (settings.selectedVoiceName.isBlank()) {
                        "System Default"
                    } else {
                        availableVoices.firstOrNull { it.name == settings.selectedVoiceName }
                            ?.displayLabel
                            ?: settings.selectedVoiceName
                    }
                }

                SettingsCard(
                    title = "Voice Prompt & Hands-Free Unlock",
                    icon = Icons.Rounded.RecordVoiceOver
                ) {
                    ToggleRow(
                        title = "Enable Voice Prompt on Alert",
                        subtitle = "Speaks via media volume, then listens for unlock keyword",
                        checked = settings.voicePromptEnabled,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(voicePromptEnabled = checked) }
                        }
                    )

                    OutlinedTextField(
                        value = voicePromptText,
                        onValueChange = {
                            voicePromptText = it
                            onUpdateSettings { s -> s.copy(voicePromptText = it) }
                        },
                        label = { Text("TTS Prompt Text") },
                        placeholder = { Text(AppSettings.DEFAULT_VOICE_PROMPT_TEXT) },
                        enabled = settings.voicePromptEnabled,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // TTS Voice picker dropdown + Preview Voice button side-by-side
                    Text(
                        text = "Spoken Voice (${availableVoices.count { it.isIndianLocale }} Indian / ${availableVoices.size} total)",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MonitorColors.SurfaceElevated)
                                .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(10.dp))
                                .clickable { showVoicePicker = true }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = selectedVoiceLabel,
                                color = MonitorColors.TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = "Select voice",
                                tint = MonitorColors.TextSecondary
                            )
                        }

                        Button(
                            onClick = onPreviewVoice,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MonitorColors.AccentBlue,
                                contentColor = Color(0xFF04131E)
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Preview Voice", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }

                    SliderSetting(
                        label = "Speech Rate",
                        valueText = String.format(Locale.US, "%.2fx", settings.voiceSpeechRate),
                        value = settings.voiceSpeechRate,
                        valueRange = 0.7f..1.3f,
                        steps = 11,
                        onValueChange = { v ->
                            val snapped = ((v * 20f).roundToInt() / 20f).coerceIn(0.7f, 1.3f)
                            onUpdateSettings { it.copy(voiceSpeechRate = snapped) }
                        }
                    )

                    SliderSetting(
                        label = "Pitch",
                        valueText = String.format(Locale.US, "%.2fx", settings.voicePitch),
                        value = settings.voicePitch,
                        valueRange = 0.7f..1.3f,
                        steps = 11,
                        onValueChange = { v ->
                            val snapped = ((v * 20f).roundToInt() / 20f).coerceIn(0.7f, 1.3f)
                            onUpdateSettings { it.copy(voicePitch = snapped) }
                        }
                    )

                    OutlinedButton(
                        onClick = onOpenTtsSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Android TTS Settings")
                    }

                    OutlinedTextField(
                        value = voiceKeywords,
                        onValueChange = {
                            voiceKeywords = it
                            onUpdateSettings { s -> s.copy(voiceTriggerKeywords = it) }
                        },
                        label = { Text("Unlock Keywords (comma-separated)") },
                        placeholder = { Text("yes, open, unlock, haan") },
                        enabled = settings.voicePromptEnabled,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = "Listen Duration",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppSettings.VOICE_LISTEN_DURATION_OPTIONS.forEach { seconds ->
                            FilterChip(
                                selected = settings.voiceListenTimeoutSeconds == seconds,
                                onClick = {
                                    onUpdateSettings { it.copy(voiceListenTimeoutSeconds = seconds) }
                                },
                                label = { Text("${seconds}s") }
                            )
                        }
                    }

                    ToggleRow(
                        title = "Mute Mic Restart Beep",
                        subtitle = "Silences start/stop chimes between recognition restarts (keeps TTS prompt audible)",
                        checked = settings.muteMicRestartBeep,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(muteMicRestartBeep = checked) }
                        }
                    )

                    OutlinedButton(
                        onClick = onTestVoicePrompt,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Test Voice Prompt Now")
                    }
                }
            }

            // 5. Door Unlock Backend
            item {
                SettingsCard(
                    title = "Door Unlock Backend",
                    icon = Icons.Rounded.LockOpen
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        UnlockMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.unlockMode == mode,
                                onClick = {
                                    onUpdateSettings { it.copy(unlockMode = mode) }
                                },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    if (settings.unlockMode == UnlockMode.ACCESSIBILITY) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = homeMatePkg,
                                onValueChange = {
                                    homeMatePkg = it
                                    onUpdateSettings { s -> s.copy(homeMatePackageName = it) }
                                },
                                label = { Text("HomeMate Smart Package") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = { showHomeMateAppPicker = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                            ) {
                                Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pick")
                            }
                        }

                        OutlinedTextField(
                            value = homeMateBtnText,
                            onValueChange = {
                                homeMateBtnText = it
                                onUpdateSettings { s -> s.copy(homeMateButtonText = it) }
                            },
                            label = { Text("Button / Node Text to Click") },
                            placeholder = { Text("unlock door") },
                            supportingText = {
                                Text("Case-insensitive match. Returns via Back twice after clicking.")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = webhookUrl,
                            onValueChange = {
                                webhookUrl = it
                                onUpdateSettings { s -> s.copy(webhookUrl = it) }
                            },
                            label = { Text("Webhook URL (HTTP/HTTPS)") },
                            placeholder = { Text("http://192.168.1.50/unlock") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WebhookMethod.entries.forEach { method ->
                                FilterChip(
                                    selected = settings.webhookMethod == method,
                                    onClick = {
                                        onUpdateSettings { it.copy(webhookMethod = method) }
                                    },
                                    label = { Text(method.label) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = webhookAuth,
                            onValueChange = {
                                webhookAuth = it
                                onUpdateSettings { s -> s.copy(webhookAuthHeader = it) }
                            },
                            label = { Text("Authorization Header (optional)") },
                            placeholder = { Text("Bearer <token>") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    SliderSetting(
                        label = "Unlock Cooldown Guard",
                        valueText = "${settings.unlockCooldownSeconds}s",
                        value = settings.unlockCooldownSeconds.toFloat(),
                        valueRange = 2f..30f,
                        steps = 27,
                        onValueChange = { v ->
                            onUpdateSettings {
                                it.copy(unlockCooldownSeconds = v.roundToInt().coerceIn(2, 30))
                            }
                        }
                    )

                    Button(
                        onClick = onTestUnlock,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MonitorColors.UnlockGreen,
                            contentColor = Color(0xFF032318)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Test Unlock", fontWeight = FontWeight.Bold)
                    }

                    if (!testUnlockMessage.isNullOrBlank()) {
                        Text(
                            text = testUnlockMessage,
                            color = if (testUnlockIsError) {
                                MonitorColors.AlertRed
                            } else {
                                MonitorColors.UnlockGreen
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // 6. Idle Slideshow & Display Brightness
            item {
                SettingsCard(
                    title = "Idle Slideshow & Brightness",
                    icon = Icons.Rounded.PhotoLibrary
                ) {
                    // Active slideshow source summary
                    val activeSourceSubtitle = when (folderInfo.sourceType) {
                        SlideshowSourceType.CACHED_PICKER -> {
                            val fallbackNote = if (folderInfo.localPhotoCount > 0) {
                                " · Local fallback ready (${folderInfo.localPhotoCount})"
                            } else {
                                ""
                            }
                            "${folderInfo.cachedPhotoCount} cached photo(s) active offline$fallbackNote"
                        }
                        SlideshowSourceType.LOCAL_FOLDER -> {
                            "${folderInfo.localPhotoCount} photo(s) from local folder"
                        }
                        SlideshowSourceType.NONE -> {
                            folderInfo.errorMessage ?: "No slideshow photos configured yet"
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MonitorColors.SurfaceElevated)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when (folderInfo.sourceType) {
                                SlideshowSourceType.CACHED_PICKER -> "Active Source: Google Photos Cache"
                                SlideshowSourceType.LOCAL_FOLDER -> "Active Source: ${folderInfo.localFolderName}"
                                SlideshowSourceType.NONE -> "Active Source: Clock Only"
                            },
                            color = MonitorColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp
                        )
                        Text(
                            text = activeSourceSubtitle,
                            color = if (folderInfo.errorMessage != null && folderInfo.sourceType == SlideshowSourceType.NONE) {
                                MonitorColors.WarningAmber
                            } else {
                                MonitorColors.TextSecondary
                            },
                            fontSize = 12.sp
                        )
                        if (folderInfo.sourceType != SlideshowSourceType.LOCAL_FOLDER && settings.slideshowFolderUri.isNotBlank()) {
                            Text(
                                text = "Local folder saved: ${folderInfo.localFolderName}",
                                color = MonitorColors.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    // Action buttons: Google Photos Picker & Local Folder alongside each other
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onPickGooglePhotos,
                            enabled = !isImportingPhotos,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MonitorColors.AccentBlue,
                                contentColor = Color(0xFF04131E)
                            )
                        ) {
                            if (isImportingPhotos) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF04131E)
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Pick Photos from Google Photos",
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        OutlinedButton(
                            onClick = onPickSlideshowFolder,
                            enabled = !isImportingPhotos
                        ) {
                            Icon(
                                Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Select Local Folder")
                        }
                    }

                    // Cached count + Clear Cached Photos button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Cached offline photos: ${folderInfo.cachedPhotoCount}",
                            color = MonitorColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        OutlinedButton(
                            onClick = onClearCachedPhotos,
                            enabled = folderInfo.cachedPhotoCount > 0 && !isImportingPhotos,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Cached Photos", fontSize = 12.sp)
                        }
                    }

                    if (!photoStatusMessage.isNullOrBlank()) {
                        Text(
                            text = photoStatusMessage,
                            color = if (isImportingPhotos) MonitorColors.AccentBlue else MonitorColors.UnlockGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Text(
                        text = "Tip: Picked photos are copied into internal storage so they work offline permanently. Clearing them falls back to your local folder.",
                        color = MonitorColors.TextMuted,
                        fontSize = 11.sp
                    )

                    ToggleRow(
                        title = "Shuffle Photos",
                        subtitle = "Randomize slideshow order on load",
                        checked = settings.shuffleSlideshow,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(shuffleSlideshow = checked) }
                        }
                    )

                    Text(
                        text = "Photo Fit Mode",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PhotoFitMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.photoFitMode == mode,
                                onClick = {
                                    onUpdateSettings { it.copy(photoFitMode = mode) }
                                },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    Text(
                        text = "Orientation",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ScreenOrientationMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.screenOrientationMode == mode,
                                onClick = {
                                    onUpdateSettings { it.copy(screenOrientationMode = mode) }
                                },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    Text(
                        text = "Photo Interval",
                        color = MonitorColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(5, 10, 15, 30, 60).forEach { seconds ->
                            FilterChip(
                                selected = settings.slideshowIntervalSeconds == seconds,
                                onClick = {
                                    onUpdateSettings { it.copy(slideshowIntervalSeconds = seconds) }
                                },
                                label = { Text("${seconds}s") }
                            )
                        }
                    }

                    ToggleRow(
                        title = "Auto-dim screen in Idle Mode",
                        subtitle = "Dims OLED display while idle and restores on alert",
                        checked = settings.autoDimInIdle,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(autoDimInIdle = checked) }
                        }
                    )

                    if (settings.autoDimInIdle) {
                        SliderSetting(
                            label = "Idle Brightness",
                            valueText = "${(settings.idleBrightness * 100).roundToInt()}%",
                            value = settings.idleBrightness,
                            valueRange = 0.05f..0.80f,
                            steps = 14,
                            onValueChange = { v ->
                                onUpdateSettings { it.copy(idleBrightness = v.coerceIn(0.05f, 0.80f)) }
                            }
                        )
                    }

                    SliderSetting(
                        label = "Alert Brightness",
                        valueText = "${(settings.alertBrightness * 100).roundToInt()}%",
                        value = settings.alertBrightness,
                        valueRange = 0.25f..1.0f,
                        steps = 14,
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(alertBrightness = v.coerceIn(0.25f, 1.0f)) }
                        }
                    )
                }
            }

            // 7. Night Mode Schedule
            item {
                val context = LocalContext.current
                val use24Hour = remember(context) { DateFormat.is24HourFormat(context) }
                val isNightNow = settings.isInNightMode()

                SettingsCard(
                    title = "Night Mode Schedule",
                    icon = Icons.Rounded.Bedtime
                ) {
                    ToggleRow(
                        title = "Enable Night Mode",
                        subtitle = when {
                            !settings.nightModeEnabled -> "Quiet hours disabled"
                            isNightNow -> "Active now (${AppSettings.formatTime24(settings.nightStartHour, settings.nightStartMinute)} – ${AppSettings.formatTime24(settings.nightEndHour, settings.nightEndMinute)})"
                            else -> "Scheduled (${AppSettings.formatTime24(settings.nightStartHour, settings.nightStartMinute)} – ${AppSettings.formatTime24(settings.nightEndHour, settings.nightEndMinute)})"
                        },
                        checked = settings.nightModeEnabled,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(nightModeEnabled = checked) }
                        }
                    )

                    if (settings.nightModeEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hour, minute ->
                                            onUpdateSettings {
                                                it.copy(nightStartHour = hour, nightStartMinute = minute)
                                            }
                                        },
                                        settings.nightStartHour,
                                        settings.nightStartMinute,
                                        use24Hour
                                    ).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Start: ${AppSettings.formatTime24(settings.nightStartHour, settings.nightStartMinute)}")
                            }

                            OutlinedButton(
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hour, minute ->
                                            onUpdateSettings {
                                                it.copy(nightEndHour = hour, nightEndMinute = minute)
                                            }
                                        },
                                        settings.nightEndHour,
                                        settings.nightEndMinute,
                                        use24Hour
                                    ).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("End: ${AppSettings.formatTime24(settings.nightEndHour, settings.nightEndMinute)}")
                            }
                        }

                        SliderSetting(
                            label = "Night Volume (TTS Prompt)",
                            valueText = "${settings.nightVoiceVolumePercent}%",
                            value = settings.nightVoiceVolumePercent.toFloat(),
                            valueRange = 0f..100f,
                            steps = 19,
                            onValueChange = { v ->
                                val snapped = ((v / 5f).roundToInt() * 5).coerceIn(0, 100)
                                onUpdateSettings { it.copy(nightVoiceVolumePercent = snapped) }
                            }
                        )

                        ToggleRow(
                            title = "Night Screen Off (OLED Blackout)",
                            subtitle = "Pure #000000 idle screen at minimum brightness; tap anywhere to wake briefly",
                            checked = settings.nightScreenOffEnabled,
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(nightScreenOffEnabled = checked) }
                            }
                        )

                        SliderSetting(
                            label = "Night Live Brightness",
                            valueText = "${(settings.nightLiveBrightness * 100).roundToInt()}%",
                            value = settings.nightLiveBrightness,
                            valueRange = 0.05f..1.0f,
                            steps = 18,
                            onValueChange = { v ->
                                val snapped = ((v * 20f).roundToInt() / 20f).coerceIn(0.05f, 1.0f)
                                onUpdateSettings { it.copy(nightLiveBrightness = snapped) }
                            }
                        )
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MonitorColors.SurfaceCard)
            .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MonitorColors.AccentBlue,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                color = MonitorColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        HorizontalDivider(color = MonitorColors.BorderSubtle.copy(alpha = 0.6f))
        content()
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (granted) {
                    MonitorColors.UnlockGreen.copy(alpha = 0.08f)
                } else {
                    MonitorColors.WarningAmber.copy(alpha = 0.09f)
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = if (granted) MonitorColors.UnlockGreen else MonitorColors.WarningAmber,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MonitorColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = MonitorColors.TextSecondary,
                fontSize = 12.sp
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (granted) {
                        MonitorColors.UnlockGreenDark.copy(alpha = 0.55f)
                    } else {
                        MonitorColors.AccentBlue.copy(alpha = 0.2f)
                    }
                )
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = if (granted) "OK" else "Grant",
                color = if (granted) MonitorColors.UnlockGreen else MonitorColors.AccentBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = MonitorColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = MonitorColors.TextSecondary,
                fontSize = 12.sp
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SliderSetting(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = MonitorColors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = valueText,
                color = MonitorColors.AccentBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps
        )
    }
}
