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

`BrandingUiTest` renders the actual app composables, asserts the LogNeko brand, exercises explicit record selection and Copy, opens Settings → ADB setup, and returns to the console with the selection intact and no details UI. The image is captured from the test rendering at `shared/build/reports/logneko.png`; the device and records are explicitly synthetic fixtures, not a real-device capture or an external native-window screenshot. `QueryUiTest` similarly produces the filter-completion screenshot. Earlier verification sections below describe historical inspection behavior, superseded by the selection-only console.

## Full-window settings and compact console

The compact-layout changes passed **144 JVM/Compose tests with zero failures,
errors, or skips**, including both opt-in live suites against a separately launched
read-only disposable emulator. The fixture app was removed after verification.
The **46 Python release tests**, workflow lint, Git whitespace checks, full Gradle
`build`, and `:desktopApp:createDistributable` also passed.

`ConsoleLayoutUiTest` renders at the minimum supported 1060 × 640 window size and
checks that Settings fills the window, the X stays at the top-left, setup returns
to Settings, and all column switches remain accessible. It verifies that the
device selector sits immediately above the filter bar, the table spans the window
and reaches its bottom, and the old sidebar/footer are absent. Device tests cover
duplicate model names distinguished by serial, offline/unauthorized entries,
keyboard selection, Escape/outside dismissal, empty lists, refresh-in-progress,
disconnect/reconnect, and missing-ADB onboarding. Capture continues while Settings
is open; filtering, Pause, Follow, and selected-row details survive navigation.

`DesktopFilterSettingsTest` and `UnifiedFilterUiTest` verify that saved sidebar
minimum levels become visible query terms with the same AND semantics, including
existing OR expressions, every severity, resaving, and over-budget repair.

Rendered captures are `shared/build/reports/console-minimum-size.png`,
`settings-minimum-size.png`, and `device-dropdown.png`. These layout captures use
explicitly synthetic data; `live-logcat.png` and `typed-filters-live.png` instead
use actual log records generated on the disposable emulator.

The rebuilt local macOS app passed strict ad-hoc signature verification and the
packaged smoke test: Finder-like environment, bundled Java, SDK discovery, live
Logcat child creation, and owned-child cleanup on exit. Its `--version` command
also ran with an empty PATH and JAVA_HOME unset. This verifies the local app image,
not a new DMG, notarization, or published release.

## Column settings verification

`ColumnSettingsUiTest` exercises the top-right Settings button and every column
switch against the production app UI, using explicitly synthetic log records.
It verifies the default-hidden PID / TID column, immediate header/cell changes
and alignment, reclaimed message width, unchanged filtering/details/Copy,
all-columns-hidden recovery, continued capture and Follow, settings navigation
and app recreation with real local preferences, and visible save-error recovery.
The full-screen settings capture is written to `shared/build/reports/column-settings.png`.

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

## Character and multi-row drag selection

The selection changes passed **165 JVM/Compose tests with zero failures, errors,
or skips**, including both opt-in live-device suites on a separately launched
read-only disposable emulator. The **46 Python release tests**, workflow lint,
full Gradle `build`, and `:desktopApp:createDistributable` also passed.

`LogSelectionUiTest` contains ten real mouse/keyboard UI regressions covering:

- Downward and upward drag highlights, chronological Copy, and complete multiline
  records even when fields are hidden or time is abbreviated.
- Ordinary clicks and under-slop movement still opening details, while horizontal
  or multi-row drags do not; Shift-click range extension and Escape/Deselect.
- Held edge scrolling in both directions, copying rows recycled out of the lazy
  viewport, and Cmd/Ctrl+A selecting all filtered records rather than all capture.
- Cmd/Ctrl+C and the Copy button, with exact readback from an isolated AWT clipboard;
  search-field shortcuts remain isolated from the log selection.
- Selection restoration through Settings, column changes, live arrivals without
  viewport jumps or selection growth, Follow resumption, filter/clear reset, and
  bounded-buffer endpoint eviction without selecting replacement rows.

The original implementation failed the new drag-highlight regression before the
change. `shared/build/reports/drag-selection.png` is a rendered production-UI
capture at 1060px width using explicitly synthetic fixture logs; it is not a native
window capture or evidence of real-device data. `LiveAdbUiTest` separately drags
over real ADB-generated records and verifies complete multi-row keyboard/button
Copy before exercising the existing single-row detail path. Whole-record mouse
tests start in the left gutter; dragging glyphs instead selects exact text.

`LogTextSelectionUiTest` adds eleven character-selection regressions using actual
mouse drags at Compose's glyph/caret coordinates, with exact clipboard readback:

- A substring inside JSON, reverse selection, and a single character below the
  ordinary row-drag movement threshold.
- Multiline JSON with original indentation/newlines, and a distant middle section
  of a large soft-wrapped JSON blob without injecting visual-wrap newlines.
- Japanese text, emoji, combining marks, metadata substrings, and cross-column
  selection that includes only displayed fields.
- Partial first/last messages across logs, including edge scrolling that recycles
  the original anchor out of the lazy viewport, and scrolling within one oversized
  multiline record.
- Shift-click extension, Settings restoration, and safe invalidation after
  column/time presentation changes.

The whole-row-only implementation failed the JSON-substring regression before
the correction. A before/after pixel check with identical mouse-hover state proves
that only the selected text range is highlighted, not its metadata or whole row.
`shared/build/reports/json-text-selection.png` shows that production UI at the
minimum 1060 × 640 size with explicitly synthetic JSON. The live ADB suite also
selects and copies just `warning` from an actual captured log message, excluding
the rest of the message and its metadata.

The rebuilt local macOS app passed strict ad-hoc signature validation, bundled
`--version` with no PATH/JAVA_HOME, and the packaged-app smoke test: Finder-like
environment, bundled Java, existing SDK discovery, live Logcat reader creation,
and owned-reader cleanup on exit. This is a verified local app image, not a newly
published or notarized release.

## Studio-style formatting, wrapping, and horizontal scrolling

The combined source passed **189 JVM/Compose tests with zero failures, errors, or
skips**, including the desktop startup test and both live suites on a separately
launched read-only disposable emulator. The **46 Python release tests**, workflow
lint, full Gradle `build`, and `:desktopApp:createDistributable` passed as well.

`LogWrappingUiTest` verifies the actual production UI with real mouse/key input:

- Default-off wrapping, a visible functional horizontal scrollbar, sideways wheel
  scrolling, and exact Copy of a substring initially beyond the right edge.
- A remembered Soft-Wrap toggle, full-width continuation lines, hard-newline
  padding only in unwrapped mode, and unchanged captured messages.
- Preference readback and app recreation using isolated real Java Preferences,
  Settings navigation, and visible failed-save/retry behavior.
- Held horizontal edge-drag selection, resize reflow without changing an existing
  selection, and no accidental detail-panel opening while selecting.
- A 60,000-character unwrapped logical line whose natural pixel width exceeds
  Compose's packed Constraints limit, including normal-size rendering and exact
  copying of the final character at its far end.
- The 100,000-character logical-line safeguard, a clear forced-wrap indication,
  and restoration of the user's saved choice after those logs leave the view.

`LogPresentationTest` checks formatter padding, JSON/Unicode preservation, metadata
shortening, complete raw-record Copy, hidden fields, and the exact safety-boundary
conditions including formatted header width. `LogHorizontalScrollTest` verifies
clamping, resize, lazy-item width retention, and pruning evicted records.
`ViewSettingsControllerTest` and `DesktopViewSettingsTest` cover defaults,
persistence, capture/filter/pause preservation, failures, cancellation, and
temporary safety wrapping without overwriting the user's stored preference.

The existing column tests now inspect actual field annotations and glyph
coordinates in the unified Text rather than relying on retired per-cell widgets.
The eleven text-selection regressions still run in explicit wrapped mode, while
the new suite covers the default unwrapped mode. `LiveAdbUiTest` additionally
copies the exact `warning` substring from a real ADB record with wrapping both
off and on.

Rendered synthetic-data evidence is in `shared/build/reports/`:
`log-unwrapped-scrolled-selection.png`, `log-soft-wrapped.png`, and
`log-extreme-unwrapped.png`. The main documentation image is refreshed from the
production-UI synthetic branding test. These are Compose-rendered captures, not
external native-window screenshots.

The rebuilt app image passed strict ad-hoc signature verification, bundled
`--version` with an empty PATH and JAVA_HOME unset, and the Finder-like packaged
smoke test including live ADB discovery and owned-reader cleanup. Its packaged
shared-JAR entry payloads match the tested build, including the new view settings.
No release or notarization was performed.

## App-lifetime-only ADB helpers

The previous packaged app was reproduced starting an `adb ... fork-server`
daemon on an isolated port and leaving that daemon alive after app exit. Its
logcat clients already had shutdown cleanup; the missing ownership boundary was
the auto-started ADB server. The macOS notification itself was not reproduced or
read from another user's machine.

The corrected build passed **206 JVM/Compose tests with zero failures, errors,
or skips**, including both live-device suites on a separately launched read-only
`emulator-5582`. **46 Python release-safety tests**, workflow lint, full Gradle
`build`, `:desktopApp:createDistributable`, and strict ad-hoc signature validation
also passed. Bundled `--version` runs with JAVA_HOME unset and an empty PATH.

`AdbServerLifecycleTest` uses synthetic executable fixtures on isolated ports to
verify foreground server ownership, preservation of a pre-existing server,
concurrent startup, replacement after an owned-server crash, version mismatch
without restarting another tool's server, startup cancellation/timeout/failure,
close during startup, all device-command endpoint arguments, binary reader
cleanup, and custom TCP endpoint parsing. A delayed-readiness test failed before
the readiness correction: ADB can listen before device discovery finishes, so a
short version-probe read timeout must be retried within the overall deadline.
`LogcatControllerTest` additionally verifies that close stops readers, discovery,
metadata polling, queued logs, and subsequent attempts to restart the controller.

The **actual packaged macOS app** passed four live-emulator combinations:

- Borrowed ADB server + window close.
- Borrowed ADB server + SIGTERM.
- App-owned foreground ADB server + window close.
- App-owned foreground ADB server + SIGTERM.

Each run checks bundled Java, SDK discovery, a real logcat child for the selected
emulator, removal of owned children, no new detached server after exit, and the
unchanged pre-existing server PID. Owned mode also proves the temporary server
port is no longer listening. Window mode uses a test-only native JVM agent to
post the actual AWT `WINDOW_CLOSING` event; it exercises the production close
handler without Accessibility permission, but is not a physical mouse click or
an external screenshot. The driver is not included in the app distribution.

With an already-booted disposable emulator and existing test ADB server:

```sh
python3 scripts/smoke_packaged_macos.py --server-mode existing --exit-mode window --serial emulator-5582
python3 scripts/smoke_packaged_macos.py --server-mode existing --exit-mode sigterm --serial emulator-5582
python3 scripts/smoke_packaged_macos.py --server-mode owned --exit-mode window --serial emulator-5582
python3 scripts/smoke_packaged_macos.py --server-mode owned --exit-mode sigterm --serial emulator-5582
```

Reports are `build/reports/packaged-{existing,owned}-{window,sigterm}.json`.
The app chooses the first online device, so use an isolated test environment where
that is the explicitly selected emulator. This verifies the local app image;
no new version, DMG, notarization, or published release was produced. Windows,
Linux, native Cmd-Q, and uncatchable SIGKILL/Force Quit were not runtime-tested.

## Active filters remembered between launches

The DataStore active-filter changes passed **232 JVM/Compose tests with zero failures or
errors**, with the **two opt-in live-device tests skipped**. The **51 Python
release tests**, workflow lint, Git whitespace checks, Gradle `build`, and
`:desktopApp:createDistributable` also passed.

`ActiveFilterControllerTest` verifies restoration before the first capture, exact
filter matching, ordered edits and Reset, invalid-query recovery, unchanged named
presets, and save-failure/cancellation behavior. Delayed-write tests prove rapid
edits stay ordered and close waits for pending saves without blocking filtering.
`DataStoreFilterSettingsTest` closes and reopens real isolated DataStore files,
covering exact text/Unicode, all options, malformed drafts, named presets, Flow
updates, platform paths, read errors, and one-time migration without resurrecting
reset/deleted values. Legacy Java Preferences writer fixtures exist only in tests;
the production legacy adapter is read-only.

`ActiveFilterUiTest` drives typing, autocomplete, Match case, preset selection,
Reset, and failed-save recovery through the production Compose UI, then recreates
it against new instances of a real file-backed DataStore. It explicitly verifies
`package=:com.example.app ... age:30s`, rejects wrong-package/expired records, and
checks that a later launch uses the new clock rather than a stored absolute cutoff.
`FilterStartupUiTest` checks loading, read-error Retry, and finishing states without
displaying an unfiltered console. Logs/devices are explicitly synthetic; the
restored view is captured at `shared/build/reports/restored-filters.png`.
`ActiveFilterRelaunchTest` additionally starts three separate JVMs to write,
restore/reset, and verify empty defaults. Child JVMs halt without shutdown hooks,
proving edits were committed to the `.preferences_pb` file rather than retained
only in process memory. Named presets survive an active-filter Reset too.

The local macOS app passed strict ad-hoc signature verification, bundled
`--version` with an empty PATH and no JAVA_HOME, and the Finder-like packaged
startup/window-close and SIGTERM smoke tests with isolated app-owned ADB servers.
Both removed their helpers and preserved the pre-existing server. The bundle
contains DataStore 1.3.0 and the new repository/owner, but no test-only writer or
process driver. These smoke tests used `--no-device`; they do not establish
live-device capture. No release or notarization was performed.

## Selection-only console and multi-message drag scrolling

The selection-only changes passed **248 JVM/Compose tests with zero failures or
errors**, with **two opt-in live-device tests skipped**. All **51 Python release
tests**, workflow lint, Gradle `build`, and `:desktopApp:createDistributable` passed.

The new click and held-wheel assertions failed against the previous implementation
before the change. `LogTextSelectionUiTest` now verifies that clicking text exposes
no details/identity panel or click action, leaves the viewport unchanged, and does
not copy an unselected record. Real downward and upward wheel events are injected
while the primary mouse button remains held in the middle of the viewport. The
test asserts that highlights extend **before release**, then checks keyboard and
button Copy against the exact text, including partial first/last messages, Unicode,
hard newlines, and intermediate records recycled out of the lazy viewport.

These wheel cases and cross-message edge auto-scroll run with wrapping both off
and on. Existing tests retain coverage for giant multiline messages, horizontal
selection/scrolling, Shift-click, Select All, Settings restoration, filter changes,
buffer eviction, Follow, and selection colors in both themes. Updated live-device
suites no longer expect an inspector, but were not executed in this local run.

Synthetic production-UI captures are `shared/build/reports/multi-message-drag-unwrapped.png`
and `multi-message-drag-wrapped.png`; the main branding image also contains no
inspector. They are not screenshots of real-device logs or an external native window.

The local macOS app passed strict ad-hoc signature verification, bundled
`--version` with JAVA_HOME unset and an empty PATH, and the packaged window-close
smoke test with an isolated app-owned ADB server. Owned helpers stopped and the
pre-existing server survived. That smoke used `--no-device`, so it proves packaged
startup/shutdown rather than live capture. No new release was published.

## Native package verification

For a local macOS build, verify the actual DMG, mount it read-only, and check:

- `LogNeko.app`, its `LogNeko` native executable, and `LogNeko.cfg`.
- `CFBundleIdentifier=com.commit451.logneko` and `app.mainclass=com.commit451.logneko.MainKt`.
- Application JAR entries under `com/commit451/logneko/`, without stale package classes.
- Expected architecture and marketing/internal versions.
- `--version` works with `JAVA_HOME` unset and an empty `PATH` using the bundled Java runtime.
- The normal GUI stays running and exits cleanly.

Local builds without signing configuration have an **ad-hoc development signature**, not Developer ID/notarization. The existing Apple certificate/API credentials remain unchanged; real signing, notarization, stapling, and Gatekeeper validation are performed by the [release workflow](RELEASING.md). A manual workflow dispatch is build-only and never publishes a release.
