#!/usr/bin/env python3
"""Launch the packaged macOS app with a Finder-like PATH and verify owned cleanup.

Requires an already-connected test device/emulator. Does not clear device logs.
"""
import json
import os
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
APP = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT / "desktopApp/build/compose/binaries/main/app/LogNekko.app"
REPORTS = ROOT / "build/reports"
REPORTS.mkdir(parents=True, exist_ok=True)


def process_rows():
    return [line.strip().split(None, 2) for line in subprocess.check_output(
        ["/bin/ps", "-ax", "-o", "pid=,ppid=,command="], text=True
    ).splitlines()]


def alive(pid):
    return any(int(row[0]) == pid for row in process_rows())


environment = dict(os.environ)
for key in ("JAVA_HOME", "ANDROID_HOME", "ANDROID_SDK_ROOT"):
    environment.pop(key, None)
environment["PATH"] = "/usr/bin:/bin"
children = []
with (REPORTS / "packaged-launch.log").open("w") as output:
    process = subprocess.Popen([str(APP / "Contents/MacOS/LogNekko")], env=environment, stdout=output, stderr=subprocess.STDOUT)
    try:
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            assert process.poll() is None, "Packaged app exited during startup"
            children = [int(row[0]) for row in process_rows()
                        if len(row) == 3 and int(row[1]) == process.pid and " logcat " in row[2]]
            if children:
                break
            time.sleep(0.2)
        assert children, "Packaged app did not discover ADB and start a logcat reader"
        open_files = subprocess.check_output(["/usr/sbin/lsof", "-p", str(process.pid), "-Fn"], text=True)
        bundled_runtime = any("LogNekko.app/Contents/runtime/" in line and "libjvm" in line for line in open_files.splitlines())
        assert bundled_runtime, "App did not load its own bundled Java runtime"
        time.sleep(2)
        assert process.poll() is None, "Packaged app exited after connecting"
    finally:
        process.terminate()
        process.wait(timeout=10)
        deadline = time.monotonic() + 5
        while any(alive(pid) for pid in children) and time.monotonic() < deadline:
            time.sleep(0.1)
        assert not any(alive(pid) for pid in children), "App shutdown left an owned logcat reader running"

report = {
    "packaged_app_launched": True,
    "finder_like_environment": True,
    "bundled_java_loaded": bundled_runtime,
    "sdk_auto_discovered": True,
    "live_logcat_child_started": True,
    "shutdown_removed_owned_logcat_children": True,
}
(REPORTS / "packaged-smoke.json").write_text(json.dumps(report, indent=2) + "\n")
print(json.dumps(report, indent=2))
