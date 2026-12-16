# Sleep Tracker

On-device sleep tracking app for **iOS** and **Android** that records overnight audio, detects snoring, sleep talking (speech), and coughing, and organizes sessions into episodes and trends. All audio and analysis stay on-device.

## Structure

- [`ios/`](ios/) — Native SwiftUI app (iPhone, Apple Sound Analysis)
- [`android/`](android/) — Native Android app (Android 10+ / API 29+, LiteRT YAMNet)

## Features

- **Track** — Start/end overnight sessions (with background/locked-screen recording), set a wake-up alarm, and automatically recover from microphone interruptions with gap logging.
- **History** — Browse sound timelines, dBFS level summaries, and grouped sound episodes; play/seek joined clips or full recordings, edit/dismiss labels, and log morning ratings, notes, and check-in tags.
- **Trends** — 7- and 30-night charts for sleep duration, sound episodes, rested ratings, bedtime/wake-up consistency, and tag comparisons.
- **Settings** — Sleep goals, weekly bedtime reminders, sound category toggles, recording quality & full-session audio options, auto-retention cleanup (preserving Trends/notes), and session export (JSON + audio).

## Getting Started

### iOS (`ios/`)
1. Open `ios/SleepTracker.xcodeproj` in Xcode.
2. Select the `SleepTracker` target → **Signing & Capabilities** → choose your Apple development team (and update the bundle identifier if needed).
3. Select your iPhone and press **Run** (grant microphone permission when prompted).
4. If you edit `ios/project.yml` or add files outside Xcode, regenerate with `xcodegen generate` inside `ios/`.

### Android (`android/`)
- Open `android/` in Android Studio and press **Run** on an Android 10 (API 29) or newer device (uses Android SDK 36, AGP 9.4.0, Gradle 9.6.0). First build fetches dependencies and the checksum-verified YAMNet model.
- Or build & test from CLI:
  ```bash
  cd android
  ./gradlew testDebugUnitTest assembleDebug
  ```

## Detection & Storage

- **Segmentation & threshold:** Audio is captured in ~8-second mono segments and classified on-device (Apple Sound Analysis on iOS; YAMNet via LiteRT on Android). Segments are kept when an enabled sound (`snoring`, `speech`, `coughing`) is the top prediction at confidence `>= 0.55`.
- **Episodes:** Nearby detections are grouped into episodes using pause allowances of **12s** (snoring), **4s** (speech), and **3s** (coughing); microphone gaps split episodes.
- **Privacy & cleanup:** Pending audio and retained clips stay local (excluded from cloud backup). Retention policies prune old audio while keeping session stats, levels, and check-ins.
- **Licenses (Android):** YAMNet model and LiteRT are distributed under Apache 2.0 ([model card](https://huggingface.co/litert-community/MediaPipe-AudioClassifier-YAMNet), [license](android/app/src/main/assets/Apache-2.0.txt)).
