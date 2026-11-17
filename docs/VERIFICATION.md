# LogNeko verification

The current product name is **LogNeko**, the macOS bundle/Kotlin package is **`com.commit451.logneko`**, and the desktop entry point is `com.commit451.logneko.MainKt`.

The rename does not rewrite historical tags, published downloads, or earlier verification records in Git history. The original initial-packaging report is available in the history of this file. Existing Java Preferences under `com/commit451/logcat` are retained so the rename does not discard saved ADB paths, My packages, or saved filters.

## Verified rename checks

The renamed source passed local macOS Apple Silicon validation:

- **46 Python release/workflow/identity tests passed.**
- **84 JVM/Compose tests passed**, with **2 live-device tests intentionally skipped**; no failures or errors. All reported test classes use `com.commit451.logneko`.
- Workflow lint and Git whitespace checks passed.
- Incremental version-source generation removed the old package before the clean compilation.
- The optional Android fixture APK was built and its actual manifest label, package, and DEX package were verified.
- The actual local DMG passed image verification, read-only mounting, bundle/launcher identity checks, and strict ad-hoc signature verification. Its app launched both `--version` using bundled Java with an empty `PATH` and the normal GUI.
- Application JARs contain the renamed main/version classes and no previous package classes.

This local DMG is a development build, **not a newly published or notarized release**. Its SHA-256 is `255fb6eca6a4270133d628a6b9015556bc2c1ed0beef286560caf34712e231e1`; the marketing version is the unchanged development default `0.1.0`, not a new release tag.

## Repeatable source checks

```sh
python3 -m unittest discover -s scripts -p 'test_release*.py' -v
actionlint .github/workflows/pr-tests.yml .github/workflows/release.yml
LOGCAT_TEST_ADB= LOGCAT_TEST_SERIAL= LOGCAT_TEST_FIXTURE_APK= \
LOGNEKO_REQUIRE_SIGNING=false LOGNEKO_SIGNING_IDENTITY= LOGNEKO_SIGNING_KEYCHAIN= \
./gradlew --no-daemon --max-workers=2 clean build :shared:jvmTest --rerun \
  :desktopApp:createDistributable :desktopApp:packageDmg --console=plain
```

The normal test run deliberately skips the two opt-in live-device suites. Instructions for a separately selected disposable emulator are in [FILTERS.md](FILTERS.md). Never interpret these skips as physical-device verification.

The identity regression tests check native names, icons, Kotlin packages/source paths, optional Android fixture identity, preserved settings, and the absence of the previous spelling in current source and filenames. Generated outputs, IDE caches, and Git history are excluded from that source guard.

## Rendered UI

![LogNeko rendered by the production Compose UI with explicitly synthetic test data](logneko.png)

`BrandingUiTest` renders the actual app composables, asserts the LogNeko brand, exercises row selection and Copy, opens ADB setup, and returns to the console. The image is captured from the test rendering at `shared/build/reports/logneko.png`; the device and records are explicitly synthetic fixtures, not a real-device capture or an external native-window screenshot. `QueryUiTest` similarly produces the filter-completion screenshot.

## Column settings verification

`ColumnSettingsUiTest` exercises the top-right Settings button and every column
switch against the production app UI, using explicitly synthetic log records.
It verifies the default-hidden PID / TID column, immediate header/cell changes
and alignment, reclaimed message width, unchanged filtering/details/Copy,
all-columns-hidden recovery, continued capture and Follow, settings navigation
and app recreation with real local preferences, and visible save-error recovery.
The dialog capture is written to `shared/build/reports/column-settings.png`.

The Time column's **Include date** switch is tested in both directions, including
time-only header/cell alignment and reclaimed width, full-date Copy, disabled
behavior while Time is hidden, persistence across app recreation, and save-error
recovery. `LogTimeFormatTest` covers midnight/date boundaries, fractional precision,
threadtime records, and preservation of empty or unrecognized timestamp values.
The time-only console and settings captures are written to
`shared/build/reports/time-only.png` and `shared/build/reports/time-format-settings.png`.

`ColumnSettingsControllerTest` covers defaults, restored settings, rapid updates,
preserved capture/filter/pause state, write failures, and cancellation.
`DesktopColumnSettingsTest` checks every column's saved values, all-off/all-on
configurations, missing/invalid preference defaults, and preservation of the
existing ADB path, My packages, and saved filters.

These tests run as part of the same `:shared:jvmTest` lifecycle above and do not
require or modify an Android device.

## Native package verification

For a local macOS build, verify the actual DMG, mount it read-only, and check:

- `LogNeko.app`, its `LogNeko` native executable, and `LogNeko.cfg`.
- `CFBundleIdentifier=com.commit451.logneko` and `app.mainclass=com.commit451.logneko.MainKt`.
- Application JAR entries under `com/commit451/logneko/`, without stale package classes.
- Expected architecture and marketing/internal versions.
- `--version` works with `JAVA_HOME` unset and an empty `PATH` using the bundled Java runtime.
- The normal GUI stays running and exits cleanly.

Local builds without signing configuration have an **ad-hoc development signature**, not Developer ID/notarization. The existing Apple certificate/API credentials remain unchanged; real signing, notarization, stapling, and Gatekeeper validation are performed by the [release workflow](RELEASING.md). A manual workflow dispatch is build-only and never publishes a release.
