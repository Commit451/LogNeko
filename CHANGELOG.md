# Changelog

## 0.0.11

- Refresh the device list whenever the dropdown opens and space out device rows in the app bar.
- Give logs more room by placing the filter query beside Pause, Follow, and the trash button.
- Clear only the current view. LogNeko no longer offers to erase device logs.
- Find query tips and saved filters in the filter dropdown, reset with ×, and change Match case and Soft wrap in Settings.
- Use JDK 21 for Gradle, compilation, and packaging.

## 0.0.10

- Update Compose Multiplatform and Material 3 to 1.13.0, Kotlin to 2.5.0, and kotlinx.serialization to 1.13.0.
- Run Gradle 9.9.3 on JDK 25 while keeping Java 21 and the existing fonts bundled with the app. No separate Java installation is required.

## 0.0.9

- Remove click-to-open log details: plain clicks no longer reveal UI or implicitly copy a whole record.
- Keep text selection following wheel/trackpad scrolling while the mouse button is held, including partial endpoints and offscreen messages in both directions.
- Verify multi-message dragging, edge auto-scroll, and exact Copy with soft wrapping both off and on.

## 0.0.8

- Automatically remember the active filter query and Match case between launches, without requiring a named Save.
- Preserve the complete query, including package names, `age:30s`, tags, levels, exclusions, and regex/Boolean expressions. Age remains relative to the current time after reopening.
- Store active filters and named presets with AndroidX Preferences DataStore, importing existing filters once without resetting unrelated settings.
- Restore filters before capture starts, remember Reset without deleting named presets, and finish pending asynchronous saves on normal shutdown.
- Keep unfinished queries editable and show storage failures instead of silently falling back to unrestricted logs. Captured logs remain memory-only.
- Apply severity colors to log messages and detail text, with readable palettes in both light and dark themes.
- Use the LogNeko icon for the mounted macOS installer volume instead of Java's mascot.

## 0.0.7

- Stop leaving an automatically started ADB server running after LogNeko closes, which can make macOS report background activity for the app.
- Keep any server started by LogNeko as an app-owned foreground process and stop it with the log readers on window close or app shutdown.
- Preserve ADB servers that were already running for Android Studio or other tools; report incompatible servers instead of restarting them.
- Prevent disconnected ADB clients from silently launching a detached replacement server, and handle slow server startup and cancellation safely.
- Add regression coverage for server ownership and shutdown, plus live-emulator checks of the packaged macOS app's window-close and termination paths.

## 0.0.5

- Rename the app, repository, package/bundle ID, native launchers, icons, test fixture, and release tooling to **LogNeko** / `com.commit451.logneko`.
- Reuse the existing Apple signing and notarization credentials and preserve saved ADB/filter settings.
- Keep published releases and Git history unchanged; the new name applies to future builds.
- Add persistent column visibility and date/time display settings.
- Clear the local view without showing a redundant confirmation banner.
- Consolidate Tag and PID filtering into the main query bar, including exact `pid:` matches, exclusions, autocomplete, and inline validation.
- Preserve saved filters that used the old Tag/PID fields by converting their conditions into visible query terms.
- Remove the project-specific `package:mine` shortcut and My packages setup; retain device-package autocomplete and explicit package filters.
- Keep old `package:mine` saved queries editable with a clear replacement error rather than deleting or silently reinterpreting them.
- Fix a capture race that could drop a log entry when a batch deadline expired before the receiving coroutine resumed on a busy UI thread.

The `0.0.4` candidate was not published: native release validation exposed the capture race, and publication was cancelled before this corrected version.

## 0.0.3

- Sign macOS downloads with Commit 451 LLC's Developer ID, notarize them with Apple, and staple each DMG's ticket.
- Require Gatekeeper acceptance before release publication; never fall back to unsigned macOS release builds.
- Correct the application bundle ID and Kotlin package (the exact historical identity is preserved in the release tag).
- Keep existing saved settings when changing the app identity.

## Initial development build

Initial desktop-only implementation (`com.commit451.logcat`), originally labeled `0.1.0` in local development builds rather than a published version tag.

- Existing-SDK ADB discovery with explicit path setup.
- Device selection, status, refresh, and reconnect.
- Live main/system/crash Logcat capture with bounded in-memory retention.
- Search, tag, PID, and minimum-level filters.
- Pause/resume, follow, inspect, and copy.
- Separate local clear and confirmed device-buffer clear.
- System-aware light/dark theme and keyboard shortcuts.
- Standalone native packaging with an embedded Java runtime.
- Core, subprocess, desktop UI, and opt-in live-emulator verification.
