# LogNeko

Standalone LogCat as an app.

## Run
```
./gradlew :desktopApp:run
```

## Filtering

Use the main **Filter query** bar for both tags and process IDs:

- `tag:HttpClient` matches tags containing `HttpClient`.
- `pid:1234` matches exactly process ID `1234`, not a TID or a number in the message.
- `tag:HttpClient pid:1234` combines both conditions.
- `pid:1234 pid:5678` matches either PID; `-pid:1234` excludes that PID.

PID values must be non-negative whole numbers; invalid values show an inline error.
Use **Ctrl+Space** or the filter icon for suggestions, including `pid:`. Existing
saved filters with separate Tag/PID values are converted into query terms while
preserving their AND conditions, minimum level, and Match case setting.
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
the table: filtering, captured logs, row details, and Copy still use the full record.

Under **Time**, the **Include date** switch chooses between `MM-dd HH:mm:ss.SSS`
and `HH:mm:ss.SSS`. It starts on, is remembered between launches, and is disabled
while Time is hidden without forgetting your choice. Time-only mode narrows the
column; captured timestamps and copied logs keep their full date and precision.

## License

LogNeko is available under the MIT license. See the LICENSE file for more info.
