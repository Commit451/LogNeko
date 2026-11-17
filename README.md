# LogNeko

Standalone LogCat as an app.

## Run
```
./gradlew :desktopApp:run
```

## Layout and devices

Choose a connected device or emulator from the dropdown directly above the filter
bar. The menu shows device names, serials, and connection status; **Refresh devices**
rescans without interrupting an active stream. Offline and unauthorized devices
remain visible but cannot be selected. The log table uses the full window width,
without a sidebar or a status footer.

Open the top-right gear for full-screen **Settings**. **ADB setup** is on that page;
Back from setup returns to Settings, and the **X** in the top-left returns to logs.
Capture continues while Settings is open, preserving your filter, Pause, and Follow
choices.

## Selecting and copying logs

- **Drag directly over text** to highlight exactly the characters you want: one
  value inside a JSON blob, several wrapped lines, or a range across multiple logs.
  **⌘C / Ctrl+C** and **Copy** copy only that highlighted text. Original whitespace,
  newlines, and Unicode are preserved; visual wrapping adds no newlines to Copy.
- Long messages and stack traces wrap in the main table instead of being cut off.
  Scroll to any part of a large message, or hold the pointer at the top/bottom edge
  while dragging to scroll and extend the selection.
- **Drag in the left margin** for complete-record selection. Copy then includes
  full records in display order, even offscreen rows and fields hidden by column
  settings. Text selection instead copies displayed fields, with tabs between
  columns and newlines between records; hidden fields are never inserted.
- **Shift-click** extends the selection from its anchor. **⌘A / Ctrl+A** while the
  log list is focused selects all matching records, not just the visible viewport.
- **Escape** or **Deselect** clears the range. An ordinary click still opens a
  single record's details; dragging never opens the detail panel.

Capture continues during selection, but Follow temporarily stops moving the view
until you deselect. New records do not expand the selection. Changing the filter
or device, clearing logs, or evicting a selected endpoint from the bounded buffer
clears the selection rather than copying a different range. Changing column/time
presentation clears character selections whose offsets would no longer correspond
to the same display. Search-field keyboard shortcuts still operate on the search
text, not the selected logs.

## Filtering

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
the table: filtering, captured logs, row details, and whole-record Copy still use
the full record. Character-based Copy uses only the highlighted displayed text.

Under **Time**, the **Include date** switch chooses between `MM-dd HH:mm:ss.SSS`
and `HH:mm:ss.SSS`. It starts on, is remembered between launches, and is disabled
while Time is hidden without forgetting your choice. Time-only mode narrows the
column; captured timestamps and whole-record Copy keep their full date and precision.

## License

LogNeko is available under the MIT license. See the LICENSE file for more info.
