# Typed Logcat filters

The main **Filter query** field supports these Android Studio-style filters, plus exact PID filtering:

- `age:5m` — keep entries at most five minutes old. Units: `s`, `m`, `h`, `d`.
- `is:crash` — Java application-crash records and native `libc`/`DEBUG` fatal records.
- `is:stacktrace` — Java-style stack traces, regardless of severity. Multiline log messages remain one entry.
- `is:firebase` — Android Studio's Firebase tag allowlist.
- `is:info` / `is:warn` / `is:error` etc. — an **exact** severity.
- `level:WARN` — WARN and above. Levels: VERBOSE, DEBUG, INFO, WARN, ERROR, ASSERT. FATAL/WARNING and single-letter aliases are also accepted.
- `line:needle` — search the formatted entry, including timestamp, PID/TID, tag, package, process, and message.
- `message:needle` — search only the message body.
- `name:"Network errors"` — name the filter. It does not restrict matching rows; the last `name:` wins.
- `package:com.example` — package name contains the value.
- `pid:1234` — exactly process ID `1234`, not a TID or a number in the message. `-pid:1234` excludes that PID; `pid=:1234` is also accepted. Values must be non-negative whole numbers within the Int range; regex is not supported for PID.
- `process:worker` — process name contains the value, including app subprocess names such as `com.example.app:worker`.
- `tag:Network` — log tag contains the value.

## Type to complete

![LogNeko filter suggestions from the actual desktop UI](filter-suggestions.png)

Type a prefix such as `pa` or `tag:` to open suggestions. **Ctrl+Space** requests suggestions explicitly; the filter icon offers the same entry point. Use **Up/Down** to choose, **Enter/Tab** to insert, and **Escape** to dismiss. Completion replaces only the current term at the caret and preserves the rest of the query.

Package, process, and tag values are suggested from the connected device/current session. `is:`, `level:`, and `age:` have value suggestions. Quoted values are inserted automatically when a suggested value contains spaces or special characters.

## Combine filters

```text
package:com.example.app tag:Network tag:Database level:WARN age:5m
```

This means `(Network OR Database) AND package contains com.example.app AND WARN-or-higher AND at most five minutes old`.

- Repeated, non-negated terms with the same key use **OR**.
- Different keys use **AND**.
- Negated terms each use **AND**; exclusions are not combined into an OR.
- Explicit `&` and `|` support parentheses; `&` has higher precedence than `|`.
- Whitespace between explicit expressions is an implicit, lower-precedence AND.
- Adjacent unquoted words remain a single ordinary-search phrase.

Examples:

```text
(tag:Network | level:ERROR) & package=:com.example.app
package:com.example.app -tag:Choreographer -message:heartbeat
message:"connection refused"
process=:com.example.app:worker
tag~:Network|Database
message~:"timeout|connection (reset|refused)"
name:"My app errors" package=:com.example.app level:ERROR
```

String fields (`line`, `message`, `package`, `process`, `tag`) accept:

- `-tag:value` for exclusion
- `tag~:pattern` for a Java regular expression
- `tag=:value` for an exact value
- `-tag~:pattern` / `-tag=:value` for negated regex/exact matches

Literal matching is case-insensitive unless **Match case** is enabled. Log-level names remain case-insensitive. Single or double quotes support spaces; escape embedded quotes with a backslash. Unknown colon-containing words, such as URLs, remain ordinary text searches.

Use the main query for `tag:`, `pid:`, and `level:`; there are no separate Tag/PID fields or sidebar severity controls. The **×** in the query field clears the query and Match case setting. Older saved minimum levels appear as explicit `& level:...` query terms, so every restriction remains visible and editable.

Malformed/incomplete expressions show a validation error rather than silently becoming a different filter. Queries are limited to 4,096 characters and regex patterns to 1,024. Regex matching has a bounded evaluation budget to prevent pathological patterns from hanging the viewer; an over-budget pattern produces a visible error asking you to simplify it. Java regex features such as lookaround are supported.

## Filtering your apps

LogNeko is a standalone viewer with no current IDE project or deployment context.
Choose an explicit application ID from the connected device's `package:` suggestions.
Use `package=:com.example.app` for an exact ID, or save a reusable query covering
several variants:

```text
name:"My apps" package=:com.example.app package=:com.example.app.debug
```

The old `package:mine` shortcut and **My packages** setup have been removed.
Typing the retired shortcut shows an error asking for an explicit package; it
does not become a substring search for `mine`. Existing saved queries using it
remain available to edit or delete, and unrelated saves preserve them. Replace
the shortcut with the intended package ID(s), then save the query again. Old
package lists are no longer read or used. Package filters match package metadata,
not messages mentioning an application ID; use `message:` explicitly when needed.

## Named saved filters

Add `name:"My filter"`, then click **Save** or press Enter after dismissing completion. The complete filter is saved: query and case setting. Saving the same name updates it. Use **Saved** to restore a filter or delete it. Up to 20 named filters can be stored. Legacy separate Tag/PID and minimum-level values are folded into visible query terms with explicit AND conditions; invalid or over-budget legacy queries stay editable rather than disappearing. Their original saved values remain intact until you repair and save or delete the filter.

The **current filter is remembered automatically**, including the exact query text
and **Match case**, and is restored before capture starts on the next launch.
Typing, choosing a suggestion or a saved filter, and toggling Match case all update
this remembered filter; no name or **Save** is required. Clicking **×** remembers an
empty query with Match case off, without deleting named saved filters. Incomplete
or invalid queries reopen unchanged with a validation error rather than silently
becoming an unrestricted filter.

Named filters remain separate reusable presets: editing or resetting the current
filter does not change them unless you click **Save** again in the filter dropdown. Choose **Saved** there to apply or delete a preset. Queries are stored
locally and include any search text you enter, so avoid sensitive tokens or other
secrets as query values. Logs remain in memory and are discarded on app exit.

## Storage and restoration

Both the active filter and named presets are stored in **AndroidX Preferences
DataStore** (`androidx.datastore:datastore-preferences-core`). The shared repository
exposes a Flow of saved settings and suspending, transactional writes. The desktop
owns one DataStore per file and loads it asynchronously before creating the console
or starting capture. Normal shutdown drains accepted writes before closing storage.

The entire query is stored verbatim, not just selected keys. For example:

```text
package=:com.example.app tag:Network pid:451 level:WARN age:30s
```

All of those conditions return on the next launch, along with Match case. An
`age:30s` condition is evaluated against the current host clock after reopening:
it still means the last 30 seconds, not the original launch's cutoff. No log
records, device metadata, absolute age cutoff, or paused snapshot are persisted.

The file is:

- macOS: `~/Library/Application Support/LogNeko/filters.preferences_pb`
- Windows: `%APPDATA%\LogNeko\filters.preferences_pb` (fallback: `~/AppData/Roaming/LogNeko/filters.preferences_pb`)
- Linux: `$XDG_CONFIG_HOME/logneko/filters.preferences_pb` (fallback: `~/.config/logneko/filters.preferences_pb`)

Older filters under Java Preferences `com/commit451/logcat` are imported once.
The import marker prevents Reset or deletion from resurrecting old filters on a
later launch. The legacy copy is left read-only for downgrade safety; new edits
are not written back to it. ADB path, column, and wrapping settings retain their
existing storage and are not changed by this filter migration.

Unreadable storage shows a Retry screen instead of silently replacing saved
filters with defaults. A failed write shows a filter-storage error while the
current in-memory query remains usable.

## Timestamp and identity details

- Capture uses binary `logger_entry` records rather than trying to infer UID or multiline packet boundaries from formatted text.
- `age:` compares the log's actual timestamp with the **host computer's clock**, as Android Studio does. A device with an incorrect clock can therefore produce surprising age matches.
- Age filters update while live even when no new records arrive. Pause freezes the view and its age cutoff; Resume uses the current time again.
- Package/process metadata comes from read-only ADB package UID and process listings. Process start times and UIDs guard against attaching a reused PID to an older row; already-resolved rows retain their captured identity.
- Shared UIDs are only resolved when the process name identifies a known package or a unique UID-to-package mapping is available. Ambiguous names stay unknown. Old entries from processes that ended before capture can lack process/package metadata, particularly after uninstall/UID reuse. A metadata failure does not stop log capture.

## Verification fixture

Normal desktop tests need no Android SDK or connected device. For the full live package/process/stacktrace/crash test, build the optional fixture with the existing SDK (the helper is verified on macOS):

```sh
python3 scripts/build_android_log_fixture.py
LOGCAT_TEST_ADB="$HOME/Library/Android/sdk/platform-tools/adb" \
LOGCAT_TEST_SERIAL=emulator-5554 \
LOGCAT_TEST_FIXTURE_APK="$PWD/build/android-log-emitter/LogNekoTestFixture.apk" \
./gradlew :shared:jvmTest
```

Use a disposable emulator. These tests preserve its Logcat buffers, install a debug-only fixture, emit messages from main/worker processes, deliberately crash **only the fixture process**, verify real filter results, and remove the fixture. Physical-device serials are refused. The fixture is not an Android target or a dependency of the desktop application. Live-device tests bypass Gradle's result cache so they must actually execute.

Semantics reference: [Android Studio Logcat queries](https://developer.android.com/studio/debug/logcat#key-value-search).
