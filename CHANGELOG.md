# Changelog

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
