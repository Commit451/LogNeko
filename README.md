# LogNeko

Standalone LogCat as an app.

## Run
Use JDK 21 for Gradle and compilation. Packaging uses Azul Zulu 21.

```
./gradlew :desktopApp:run
```

## Layout and devices

Choose a connected device or emulator from the dropdown next to the LogNeko title
in the app bar. Opening the menu refreshes the device list without interrupting an active
stream. It shows device names, serials, and connection status. Offline and unauthorized devices
remain visible but cannot be selected. The log table uses the full window width,
without a sidebar or a status footer.

The trash button (⌘K or Ctrl+K) clears only this window’s log history. Capture
continues, and the device’s Logcat buffers are never cleared.

Open the top-right gear for full-screen **Settings**. **ADB setup** is on that page;
Back from setup returns to Settings, and the **X** in the top-left returns to logs.
Capture continues while Settings is open, preserving your filter, Pause, and Follow
choices. **Settings → Log view** contains **Match case** and **Soft wrap**.
Focus the filter query to see syntax tips above the suggestions.

### Getting ADB

LogNeko uses an existing ADB first. If it cannot find one, it asks Android CLI
for its SDK with `android --no-metrics info` and checks that SDK’s ADB version.
If setup is needed, choose **Set up ADB**. Follow the link to Google’s Android CLI
installer if needed, open a new terminal, run `android --no-metrics sdk install platform-tools`,
then select **Auto-detect**. Alternatively, choose a local SDK or ADB executable.

## App lifetime and background activity

LogNeko captures and processes logs only while the app is open. Closing its window
quits the app and stops log readers, device discovery, and metadata polling;
minimizing the window or switching to another app does not quit it.

ADB normally auto-starts a detached server that can survive the app that launched
it. On macOS, that helper can be attributed to LogNeko as background activity even
though the log reader has stopped. LogNeko now reuses an already-running ADB server
without taking ownership, or starts a **foreground server owned by the app** when
none exists. On exit it stops its own server and clients, never a server that was
already running for Android Studio or another tool. It installs no login item or
background service. A server borrowed by another tool after LogNeko starts it is
still app-owned and stops when LogNeko quits; that tool can start its own server.

Custom TCP server settings (`ADB_SERVER_SOCKET` or
`ANDROID_ADB_SERVER_ADDRESS` / `ANDROID_ADB_SERVER_PORT`) are respected. An
unavailable remote server, unsupported non-TCP socket, or incompatible existing
server produces an error rather than silently starting or replacing a daemon.

## Wrapping and horizontal scrolling

**Soft wrap starts off**, like Android Studio Logcat. A long logical line remains
on one line and can be read using the horizontal scrollbar or sideways wheel /
trackpad scrolling; message bodies are not cut off with an ellipsis. Turn on the
**Soft wrap** switch under **Settings → Log view** to wrap at the available log-view width. The
choice is saved between launches, independently of capture, filters, and Pause.

Headers and messages form one text stream, so wrapped continuation lines can use
the full view width instead of staying in a narrow message cell. Real newlines
remain newlines in both modes: with wrapping off, continuation lines are padded
to align beneath the message; with wrapping on, only the original indentation is
retained. JSON is not automatically pretty-printed. Tags and package names use
Studio-style middle shortening at 23 and 35 characters respectively; full captured
values remain available to filtering and whole-record Copy.

As a safety guard, a visible logical line over 100,000 characters (including its
formatted header) forces wrapping for the view. The UI explains this and disables
the toggle while necessary. LogNeko retains the user's saved choice and returns
to it when those records are filtered out or cleared, rather than permanently
changing that preference. Column order, visibility, colors, and timestamp
precision remain LogNeko's existing choices; this is presentation-rule parity,
not a pixel-identical clone of the IntelliJ editor.

## Selecting and copying logs

- **Drag directly over text** to highlight exactly the characters you want: one
  value inside a JSON blob, several wrapped lines, or a range across multiple logs.
  **⌘C / Ctrl+C** and **Copy** copy the highlighted formatted text, including its
  column padding and, when wrapping is off, continuation-line alignment padding.
  Visual soft wraps never add newlines to Copy; Unicode and captured data are not
  rewritten. Use whole-record Copy for the complete original record.
- Keep the mouse button held and use the **scroll wheel / trackpad** to extend a
  text selection through additional messages. The highlight follows the text under
  the pointer even while the mouse stays still, and Copy includes all intermediate
  messages that have scrolled offscreen. Holding the pointer at the top/bottom edge
  also auto-scrolls. In unwrapped mode, holding at the left/right edge scrolls and
  extends the selection horizontally.
- **Drag in the left margin** for complete-record selection. Copy then includes
  full records in display order, even offscreen rows and fields hidden by column
  settings. Text selection instead copies displayed fields with their rendered
  spacing and newlines between records; hidden fields are never inserted.
- **Shift-click** extends the selection from its anchor. **⌘A / Ctrl+A** while the
  log list is focused selects all matching records, not just the visible viewport.
- **Clicking a log never opens details, a popup, or another panel.** A plain click
  clears an existing selection and sets its next Shift-click anchor; it does not
  select or implicitly copy the entire record. **Escape** or **Deselect** also
  clears the range. Only an actual selection is copied.

Capture continues during selection, but Follow temporarily stops moving the view
until you deselect. New records do not expand the selection. Changing the filter
or device, clearing logs, or evicting a selected endpoint from the bounded buffer
clears the selection rather than copying a different range. Changing wrapping or column/time
presentation clears character selections whose offsets would no longer correspond
to the same display. Search-field keyboard shortcuts still operate on the search
text, not the selected logs.

## Filtering

The current query and **Match case** choice are remembered automatically between
launches and applied as soon as logs arrive. Open the filter dropdown to **Save** a query with a `name:` or
use **Saved** to apply or delete a preset. The **×** in the query field resets the
query and Match case without deleting saved filters.
Search text is stored locally, so avoid entering secrets as query values. Captured
logs still stay in memory only. Incomplete queries reopen unchanged with their
validation error, ready to edit rather than silently showing unfiltered logs.

Active and named filters use **AndroidX Preferences DataStore**. The whole query
is retained, including package names, `age:30s`, tags, levels, and Boolean/regex
expressions. Age stays relative to the current time after reopening. Existing
Java Preferences filters are imported once; new filter writes go only to DataStore.
See [filter storage](docs/FILTERS.md#storage-and-restoration) for file locations.

Use the main **Filter query** bar for tags, process IDs, and log levels:

- `tag:HttpClient` matches tags containing `HttpClient`.
- `pid:1234` matches exactly process ID `1234`, not a TID or a number in the message.
- `tag:HttpClient pid:1234` combines both conditions.
- `pid:1234 pid:5678` matches either PID; `-pid:1234` excludes that PID.
- `level:WARN` shows warning and higher; `is:error` matches only errors.

PID values must be non-negative whole numbers; invalid values show an inline error.
Use **Ctrl+Space** or the filter icon for suggestions, including `pid:`. Existing
saved filters with separate Tag/PID or sidebar minimum-level values are converted
into visible query terms while preserving their AND conditions and Match case setting.
If combining a legacy filter exceeds query safety limits, it stays available to
edit with an inline validation error; the original saved values are retained until
you shorten and resave it (or delete it).

For applications, use `package:com.example.app` (contains) or
`package=:com.example.app` (exact), with autocomplete from the connected device.
LogNeko has no current project/deployment context: `package:mine` and the
**My packages** setup are removed. Saved queries using that retired shortcut stay
editable with a clear error until you replace it with explicit package ID(s).
Save a named query to reuse an app or a set of build variants.

See [typed filters](docs/FILTERS.md) for the full syntax.

## Column settings

Open **Settings** (the gear in the top-right) to show or hide **Time**, **Level**,
**PID / TID**, **Tag**, **Package**, and **Message** using individual switches.
PID / TID is hidden by default; the other columns start visible. Changes apply
immediately and are remembered between launches. Hiding a column only changes
the table: filtering, captured logs, and whole-record Copy still use
the full record. Character-based Copy uses only the highlighted displayed text.

Under **Time**, the **Include date** switch chooses between `MM-dd HH:mm:ss.SSS`
and `HH:mm:ss.SSS`. It starts on, is remembered between launches, and is disabled
while Time is hidden without forgetting your choice. Time-only mode narrows the
column; captured timestamps and whole-record Copy keep their full date and precision.

## License

LogNeko is available under the MIT license. See the LICENSE file for more info.
