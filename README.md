# Smart Door Monitor

A minimal, single-purpose Android kiosk app in Kotlin (Jetpack Compose, Material 3) designed to run 24/7 on a dedicated **OnePlus 9 (8GB/128GB)** — replacing MacroDroid, VLC, and Fotoo.

## Features

- **Idle Mode (Ambient Photo Frame):** Cross-fading photo slideshow loaded from any user-selected local folder (`ACTION_OPEN_DOCUMENT_TREE` with persisted URI permission), ambient clock & date with subtle OLED pixel-shift, optional auto-dim brightness (default 15%), and a subtle semi-transparent Settings gear in the top-right corner.
- **Live Camera Alert Mode:** Automatically triggered by Tapo motion/person notifications via `NotificationListenerService`. Wakes the screen, restores brightness, and streams the RTSP feed over TCP (`androidx.media3:media3-exoplayer-rtsp:1.11.2`) with low-latency buffering and automatic reconnect.
- **Zero-Flicker Consecutive Alerts:** Additional motion notifications while already in Live Mode simply reset the countdown timer (default 45s) without reloading or flickering ExoPlayer or re-running the voice prompt.
- **Voice Prompt & Hands-Free Unlock:** Uses `TextToSpeech` routed explicitly to `AudioManager.STREAM_MUSIC` (*"Do you want to unlock the door?"*), waits for completion, temporarily mutes the camera feed, and opens `SpeechRecognizer` for a configurable timeout (default 6s). Saying any trigger keyword (`yes`, `open`, `unlock`) confirms and triggers unlock automatically.
- **Dual Door Unlock Backend (`DoorUnlockController`):**
  1. **HomeMate Smart Accessibility Mode (default):** Opens HomeMate Smart, locates the configured `unlock door` button (case-insensitive), clicks it (with parent-lookup and gesture-tap fallback), presses Back twice, and returns to the live camera feed. Protected by a configurable cooldown guard (default 5s).
  2. **HTTP Webhook Mode:** Sends an async GET/POST request to a local ESP relay, Home Assistant, or webhook URL with zero UI switching.
- **Persistent Settings:** All configuration is stored via Jetpack DataStore (Preferences) — nothing is hardcoded.

## Project Structure

```text
app/src/main/java/com/smartdoormonitor/
├── MainActivity.kt            # Full-screen immersive kiosk activity & Compose host
├── SmartDoorApplication.kt    # Application entry point
├── AppContainer.kt            # Lightweight dependency container
├── data/                      # AppSettings, DataStore repo, SAF PhotoRepository, PermissionHelper, AppStateManager
├── player/                    # RtspPlayerManager (Media3 ExoPlayer 1.11.2 RTSP over TCP)
├── services/                  # DoorNotificationListenerService, VoicePromptManager, ScreenWakeHelper, BootReceiver
├── unlock/                    # DoorUnlockController, HomeMateUnlockService, Webhook controller, Cooldown coordinator
└── ui/                        # Material 3 dark theme, IdleScreen, LiveCameraScreen, SettingsScreen, AppPickerDialog
```

## 1. Download the Compiled APK from GitHub Actions

Every push to `main` automatically builds and uploads an installable debug APK:

1. Open the repository on GitHub and click the **Actions** tab.
2. Select the latest successful **Build Debug APK** workflow run.
3. Scroll down to **Artifacts** and download **`smart-door-monitor-debug-apk`**.
4. Unzip the downloaded archive to extract `app-debug.apk`.

## 2. Sideload onto the OnePlus 9

1. Transfer `app-debug.apk` to your OnePlus 9 (or download directly on the device).
2. Tap the APK to install. If prompted, allow your browser/file manager to **Install unknown apps**.
3. Alternatively, install via ADB:
   ```bash
   adb install -r app-debug.apk
   ```

## 3. Enable Required Android Permissions

Open **Smart Door Monitor**, tap the subtle **Settings gear icon** in the top-right corner, and work through the **Permissions Checklist**:

> **Important (Android 13 / 14 / 15 / 16 sideload note):**  
> Before toggling Notification Listener or Accessibility for a sideloaded app, Android blocks them as "Restricted settings." Tap **"Restricted setting? Open App Info → ⋮ Allow"** at the bottom of the Permissions card (or go to **Settings → Apps → Smart Door Monitor → ⋮ (top-right) → Allow restricted settings**).

1. **Notification Listener Access** — Enable *Smart Door Motion Listener* so Tapo notifications wake the live camera feed.
2. **Accessibility Service (HomeMate Unlock)** — Enable *Smart Door Unlock (HomeMate)* if using the default HomeMate Smart unlock mode.
3. **Draw Over Other Apps** — Allows bringing the live camera feed to the front immediately over any screen.
4. **Full-Screen Intent Alerts** — Ensures the camera feed wakes the lock screen on Android 14+.
5. **Microphone (`RECORD_AUDIO`)** — Required for hands-free voice unlock (`SpeechRecognizer`).
6. **Post Notifications** — Required for the silent wakeup fallback notification on Android 13+.
7. **Ignore Battery Optimizations** — Select *Allow* so OxygenOS doesn't kill the listener in the background.

### OnePlus 9 / OxygenOS 24/7 Kiosk Tips
- **Battery Management:** In *Settings → Battery → More settings → App battery management → Smart Door Monitor*, enable **Allow background activity**.
- **Recents Lock:** Open the Recents view, tap the `⋮` menu on Smart Door Monitor, and tap **Lock** so OxygenOS won't clear it.
- **Tapo RTSP Setup:** In the Tapo app, open your camera → *Settings → Advanced Settings → Camera Account*, create a local username/password, and set the RTSP URL in Smart Door Monitor (`rtsp://<user>:<pass>@192.168.1.12:554/stream2` for lower latency sub-stream, or `/stream1` for HD).
- **HomeMate Smart:** Make sure the device screen/button containing `"unlock door"` is visible on launch (or customize the button text in Settings). Keep the phone plugged into a smart plug or charger limiter if mounted 24/7.
- **Slideshow Folder:** Pick a local folder of photos via the **Choose** button in Settings to replace Fotoo.

## Local Build

```bash
./gradlew assembleDebug
```
The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
