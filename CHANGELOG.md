# Changelog

## 0.0.3

- Sign macOS downloads with Commit 451 LLC's Developer ID, notarize them with Apple, and staple each DMG's ticket.
- Require Gatekeeper acceptance before release publication; never fall back to unsigned macOS release builds.
- Correct the application bundle ID and Kotlin package to `com.commit451.lognekko`.
- Keep existing saved settings when changing the app identity.

## 0.1.0

Initial desktop-only release (`com.commit451.logcat`).

- Existing-SDK ADB discovery with explicit path setup.
- Device selection, status, refresh, and reconnect.
- Live main/system/crash Logcat capture with bounded in-memory retention.
- Search, tag, PID, and minimum-level filters.
- Pause/resume, follow, inspect, and copy.
- Separate local clear and confirmed device-buffer clear.
- System-aware light/dark theme and keyboard shortcuts.
- Standalone native packaging with an embedded Java runtime.
- Core, subprocess, desktop UI, and opt-in live-emulator verification.
