# AudI — Audio Intelligence

**AudI** (`com.audi`) is a lightweight Android app built with Kotlin and Jetpack Compose that inspects live audio playback on your device—showing what is playing, how it is routed, and the **actual audio quality reaching your ears**.

## Features

- **Now Playing Detection & Playback Controls:** Captures active track title, artist, album, playback state, and source app (streaming services vs. local players) via Android's `MediaSessionManager`, with in-app transport controls and song playback requests.
- **End-to-End Audio Quality:** Compares the source stream bitrate against the active output link bitrate to display the effective bitrate and quality tier reaching your ears, along with any bottleneck (e.g., Bluetooth AAC/SBC vs. source stream).
- **Output Device & Codec Details:** Identifies the active output device (**Speaker**, **Wired Headphones**, **USB Audio**, or **Bluetooth**), its name, active sample rate/bit depth, Bluetooth codec (`LDAC`, `aptX HD`, `aptX`, `AAC`, `SBC`, `LC3`), and streaming bitrate.
- **Vibe-Based Discovery & Auto-DJ:** Dedicated **Monitor** and **Discover** tabs. Learns from local listening signals (completions, skips, and dismissals) to rank **Up Next** recommendations using session vibe, time-decayed affinity, novelty, and diversity re-ranking, with an optional **Auto-DJ** mode and manual song search.
- **Responsive Material 3 UI:** Clean, minimal Google-style layout with adaptive navigation (`NavigationBar` / `NavigationRail`) for phones, foldables, and tablets.
- **Privacy First:** Listening history and taste signals are stored locally on-device in SQLite (and can be cleared anytime). Artist/track names may be queried against public music catalogs (Deezer public API with iTunes Search fallback) solely to discover similar tracks—no personal data, account info, analytics, or logs are sent to any private server.

## Audio Quality Tiers (Bitrate Standards)

| Tier | Bitrate Range |
| :--- | :--- |
| **Hi-Res Lossless** | `> 1411 kbps` |
| **CD Lossless** | `850 – 1411 kbps` |
| **High Quality** | `256 – 849 kbps` |
| **Standard** | `1 – 255 kbps` |

## Permissions

- **Notification Access (`BIND_NOTIFICATION_LISTENER_SERVICE`):** Required by Android to read active `MediaController` sessions from external music apps.
- **Bluetooth Connect (`BLUETOOTH_CONNECT`, Android 12+):** Used to read connected Bluetooth device names and A2DP codec details.
- **Internet (`INTERNET`):** Used to query public music catalog APIs (Deezer / iTunes Search) for similar-track discovery.

## Build & Test

```powershell
# Run unit tests
.\gradlew.bat testDebugUnitTest

# Build and install debug APK
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.audi/.MainActivity
```
