# LogNeko

Standalone LogCat as an app.

## Run
```
./gradlew :desktopApp:run
```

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
