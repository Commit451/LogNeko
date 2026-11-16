# LogNekko v0.1 verification

This records the initial manually packaged v0.1 artifact. Subsequent automated tag builds use the pipeline and version mapping documented in [RELEASING.md](RELEASING.md).

The initial artifact below predates the identity correction to `com.commit451.lognekko`. Its original identifier is retained here as historical verification evidence, not the current bundle/package configuration.

Verified on **2026-11-16**, macOS 26.6.2 / Apple Silicon.

## Build and automated behavior

Executed:

```sh
LOGCAT_TEST_ADB="$HOME/Library/Android/sdk/platform-tools/adb" \
LOGCAT_TEST_SERIAL=emulator-5584 \
./gradlew :desktopApp:clean :shared:clean build :desktopApp:createDistributable :desktopApp:packageDmg

./gradlew :desktopApp:packageDmg
```

- Full build/check and native packaging: **successful**.
- Parsed JUnit XML: **42 tests, 0 failures, 0 errors, 0 skipped**.
- Configuration-cache storage and subsequent reuse: successful.
- CRLF-aware Git whitespace check: successful. The official Windows Gradle wrapper retains its CRLF line endings.

Tests cover threadtime/unstructured parsing, Unicode and truncation, combined search/tag/PID/severity filters, invalid PID handling, count/text-bounded rotation, device statuses, setup failures, switching/reconnection, clear-generation ordering, pause/resume, final partial batches on stream failure, failed-clear retention, stale confirmations, command argument safety, process timeout/cancellation, and owned-process cleanup.

Desktop UI tests assert the LogNekko brand and exercise navigation, filter controls, reset, and disabled destructive actions. The live integration test uses a real Android emulator and real ADB, not a simulated backend. It emits uniquely labeled verification messages, then checks:

- Search, tag, PID, and severity through the actual UI.
- Full-row inspection and Copy callback.
- Paused-view stability and live capture on Resume.
- Local clear, with device read-back proving device history remains.
- Cancelled device-clear confirmation, with device history unchanged.
- Confirmed device clear, with device read-back proving old test messages are gone.
- New logs after both types of clear.
- ADB setup and Back navigation without losing the filter.

`lognekko-v0.1.png` is the rendered Compose UI from this real-emulator integration test. Its messages are explicitly emitted test records. It is not a mockup or a captured personal phone log.

## Final DMG verification

- `hdiutil verify`: passed.
- Read-only mount: passed.
- App and executable name: `LogNekko` (`LogNekko.app`).
- Bundle ID: `com.commit451.logcat`.
- Finder/marketing version: `0.1.0`.
- Internal macOS packaging/build number: `1.0.0` (JDK 21 packaging restriction).
- Architecture: arm64.
- `codesign --verify --deep --strict`: passed for the mounted app's **ad-hoc** signature.
- All **55 application/dependency JARs** are byte-identical to the built app image.
- Jpackage adds `Contents/app/.package` and refreshes native signatures when building the DMG. All **29 changed native binaries** were identical after removing signatures from temporary comparison copies; the shipped files were not modified.

The **actual app mounted from the final DMG** was launched with `JAVA_HOME`, `ANDROID_HOME`, and `ANDROID_SDK_ROOT` removed, and `PATH=/usr/bin:/bin`. Runtime checks confirmed:

- App remained running.
- `libjvm` was loaded from the app's bundled runtime.
- Existing SDK was automatically found without shell setup.
- A real, device-scoped ADB Logcat child started.
- Terminating the app removed its owned Logcat child.
- The ADB server and emulator remained available.

Final DMG SHA-256:

```text
b1f0f088e2ff02b7572ceb135fa0eb4efb9c299d9de1987b7e9175bf6a788a3a
```

## Explicit limits

- Windows/Linux formats are configured but were not built or runtime-tested on those operating systems.
- Physical USB devices and wireless pairing were not tested; ADB integration was tested against an existing local emulator in read-only AVD mode.
- The macOS build is not Developer ID signed or notarized.
- External native-window screenshot capture was unavailable in this host session; rendered UI verification comes from the actual Compose UI test harness, while the packaged runtime was independently launched and checked as described above.
- No logs, devices, API responses, or successful tool output were fabricated.
