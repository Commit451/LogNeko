# LogNekko

A standalone, local-first Android Logcat viewer for desktop. Built from the official [JetBrains Kotlin Multiplatform wizard](https://kmp.jetbrains.com/) with **Desktop as the only target**, package/bundle identity **`com.commit451.logcat`**.

Tagged builds appear on [GitHub Releases](https://github.com/Commit451/LogNekko/releases), with installers for macOS (Apple Silicon and Intel), Windows x64, and Linux x64. Releases inherit the repository's visibility; private-repository downloads require repository access. See [release instructions](docs/RELEASING.md) for publishing a version or testing builds without publishing.

## What works

![LogNekko viewing verification messages from a real Android emulator](docs/lognekko-v0.1.png)

- Discovers your existing Android SDK / ADB; never downloads or bundles another ADB.
- Lists USB devices, running emulators, and already-connected wireless ADB devices.
- Shows unauthorized/offline devices with actionable status; refreshes discovery every three seconds.
- Streams the **main, system, and crash** buffers as complete binary Logcat records, initially loading the latest **2,000 entries**. Multiline messages, UIDs, and exact timestamps are preserved.
- Android Studio-style typed queries with suggestions: `age:`, `is:`, `level:`, `line:`, `message:`, `name:`, `package:`, `package:mine`, `process:`, and `tag:`. Press **Ctrl+Space**, type a key prefix, or use the filter icon. See [filter syntax and examples](docs/FILTERS.md).
- Same-key positive terms combine with OR; different keys and exclusions combine with AND. Supports quotes, `&`/`|`, parentheses, negation, exact matches, and guarded Java regular expressions. The extra tag/PID/severity controls further narrow the query.
- Resolves package/process identities from the connected device, offers actual names as suggestions, and displays package/UID/process details. Configure **My packages** in ADB setup for `package:mine`.
- Add `name:"My filter"` and click **Save** (or press Enter with suggestions closed) to save a complete filter; restore/delete it from **Saved**.
- A virtualized, color-coded log table with timestamp, severity, PID/TID, tag, and message.
- Click a row for its full message, text selection, and **Copy**.
- **Pause** freezes the displayed snapshot and age cutoff while capture continues; **Resume** reveals captured logs. Filters still work on the paused snapshot.
- **Follow** scrolls to new matching rows. Turn it off to inspect earlier logs.
- **Clear view** discards only the local buffer. The device and other log viewers are unaffected.
- **Clear device** explicitly confirms the selected device, then runs `adb -s <serial> logcat -b main -b system -b crash -c`. This also removes history for other tools. New device logs can appear immediately afterward.
- Automatic reconnection, system light/dark appearance, and keyboard shortcuts.

**Shortcuts:** Cmd on macOS / Ctrl elsewhere + `F` to focus search, `K` to clear the local view, `P` to pause/resume.

## Requirements

To **run a packaged application**, Java is included. You need only your already-installed **Android SDK Platform-Tools (`adb`)** and a device with USB debugging authorized, or a running emulator.

To **build from source**, use JDK 21 or newer to start the Gradle wrapper. The project selects a Java 21 toolchain automatically. Internet access is needed for the first Gradle/dependency download. Android Studio and the Android Gradle plugin are **not** required to build this desktop project.

## Run from source

```sh
./gradlew :desktopApp:run
```

On Windows:

```powershell
.\gradlew.bat :desktopApp:run
```

Open the project root in IntelliJ IDEA or Android Studio if you prefer an IDE.

## ADB discovery

The saved explicit path takes precedence. With no explicit path, discovery checks:

1. `ANDROID_HOME/platform-tools/adb`
2. `ANDROID_SDK_ROOT/platform-tools/adb`
3. Entries on `PATH`
4. Standard Android Studio SDK folders:
   - macOS: `~/Library/Android/sdk/platform-tools/adb`
   - Linux: `~/Android/Sdk/platform-tools/adb`
   - Windows: `%LOCALAPPDATA%/Android/Sdk/platform-tools/adb.exe`
5. Common Unix/Homebrew binary locations.

This also works when Finder launches the app without your shell's environment. **ADB setup** accepts an executable, a `platform-tools` folder, or an SDK root. A bad explicit path is reported rather than silently replaced. The selected executable is verified with `adb version`.

If a device is **unauthorized**, unlock it and accept the USB debugging prompt. If it is **offline**, reconnect it or restart the emulator. LogNekko never runs `adb kill-server`. Wireless pairing/connecting is left to the developer's existing `adb` workflow.

## Privacy and memory

- No login, analytics, telemetry, HTTP client, or cloud backend.
- Device logs remain in memory; they are never automatically saved or uploaded.
- The capture ring is bounded to **50,000 rows or 16,777,216 text characters**, whichever is reached first. Oldest rows rotate out. This is a text budget, not a total JVM heap bound; object overhead, UI state, and a paused snapshot consume additional memory.
- Individual displayed messages are capped at 16,384 characters.
- The ADB path override, My packages, and explicitly saved filter definitions are stored using Java Preferences under `com/commit451/logcat`. Saved filters include their search text; avoid saving secrets in queries. Unnamed searches and captured logs are not automatically persisted.
- Switching devices or reconnecting begins a fresh capture with the latest 2,000 entries. Closing the app discards the session.
- Copying a selected log row explicitly places it on the system clipboard; logs may contain sensitive application data.

There is deliberately **no log database**. Small, explicitly saved filter preferences use Java Preferences; SQLDelight remains the intended option if durable log sessions are added later. Captured device logs are never persisted by default.

## Architecture / stack

- Kotlin **2.4.21** and Compose Multiplatform **1.12.2**, as generated by the official wizard.
- Material 3 **1.12.0-alpha03**, also retained from the wizard.
- AndroidX **Navigation 3 (1.2.0)**, following Askarasu's serializable `NavKey` / `NavBackStack` / `NavDisplay` pattern.
- Kotlin coroutines / `StateFlow`; batched ingestion and background filtering.
- `shared/src/commonMain`: UI, navigation, parsing, filtering, bounded buffer, and capture coordination.
- `shared/src/jvmMain`: SDK discovery and a shell-free, cancellable `ProcessBuilder` ADB adapter.
- `desktopApp`: the desktop window, clipboard, saved SDK preference, and native packaging.
- `shared/src/commonTest`: parser, filtering, buffer, device parsing, and capture state-machine tests.
- `shared/src/jvmTest`: desktop UI, process lifecycle/discovery, and opt-in real-emulator tests.

No Android, iOS, browser, or server target is configured.

## Tests

```sh
./gradlew :shared:jvmTest
```

Desktop UI tests require a graphical desktop session. On headless Linux, use `xvfb-run -a ./gradlew :shared:jvmTest`. The live-device test is skipped unless explicitly opted in.

To exercise real ADB and actual Compose UI controls against a **disposable emulator**:

```sh
LOGCAT_TEST_ADB="$HOME/Library/Android/sdk/platform-tools/adb" \
LOGCAT_TEST_SERIAL=emulator-5554 \
./gradlew :shared:jvmTest --rerun-tasks
```

**Warning:** this opt-in test clears the emulator's main/system/crash Logcat buffers. It refuses a serial that does not begin with `emulator-`. It writes unique test messages, verifies search/tag/PID/severity, row copy, pause/resume, local clear, confirmation cancellation, actual device clear by reading the device back, post-clear capture, and setup/back navigation. It never fabricates successful ADB output.

Reports: `shared/build/reports/tests/jvmTest/`; JUnit XML: `shared/build/test-results/jvmTest/`; live UI screenshot: `shared/build/reports/live-logcat.png`.

## Package a standalone app

```sh
./gradlew :desktopApp:createDistributable
# Native installer for the operating system you are building on:
./gradlew :desktopApp:packageDistributionForCurrentOS
```

macOS output:

```text
desktopApp/build/compose/binaries/main/app/LogNekko.app
desktopApp/build/compose/binaries/main/dmg/
```

The tag-triggered workflow builds each operating system on its native GitHub runner. Local builds only produce packages for the current OS/architecture; this is not cross-compilation. macOS downloads are separate Apple Silicon and Intel builds, not a universal binary. Windows and Linux also have portable archives containing the Java runtime.

Push a version tag such as `v0.1.0` to build and publish the complete download set automatically. The tag controls the in-app version and installer metadata; local builds default to `appVersion` in `gradle.properties` and can override it with `-PappVersion=0.2.3`. JDK 21's macOS packager rejects a zero major, so its internal package/build version is `(major + 1).minor.patch` (for example `1.1.0` for app version `0.1.0`). Finder and the app retain the real version. Release download filenames also use the real version.

These are local development distribution builds: **ad-hoc signed, not Developer ID signed or notarized**. macOS may ask for approval for an externally downloaded copy. Do not disable Gatekeeper globally; use the system's per-app approval workflow or build locally.

The original terminal icon exports are checked in. Reproduce them with `python3 scripts/generate_icons.py` after installing Pillow. No icon generation is needed for normal builds.

## v0.1 boundaries

No saved log sessions, SQLDelight schema, export files, direct Android Studio project integration, ADB installation/pairing UI, or auto-update service. `package:mine` uses your configured application IDs rather than inspecting an IDE project. Unavailable historical process names and ambiguous shared-UID identities remain unknown instead of being guessed.
