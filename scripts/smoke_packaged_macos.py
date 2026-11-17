#!/usr/bin/env python3
"""Verify a packaged macOS app's runtime, ADB ownership, and shutdown.

By default, requires an already-connected test device/emulator and ADB server.
Owned-server mode uses a fresh isolated port; it never stops the shared server.
Window mode posts a real WINDOW_CLOSING event with a test-only native JVM agent.
No device logs are cleared. No Accessibility/Screen Recording permissions needed.
"""
import argparse
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]


def process_rows():
    return [line.strip().split(None, 2) for line in subprocess.check_output(
        ["/bin/ps", "-ax", "-o", "pid=,ppid=,command="], text=True
    ).splitlines()]


def server_rows():
    return [row for row in process_rows() if len(row) == 3 and
            ("fork-server server" in row[2] or " server nodaemon" in row[2])]


def alive(pid):
    return any(int(row[0]) == pid for row in process_rows())


def server_ready(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=0.5) as connection:
            connection.sendall(b"000chost:version")
            response = b""
            while len(response) < 12:
                data = connection.recv(12 - len(response))
                if not data:
                    return False
                response += data
            return response.startswith(b"OKAY0004")
    except OSError:
        return False


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("app", nargs="?", type=Path,
                        default=ROOT / "desktopApp/build/compose/binaries/main/app/LogNeko.app")
    parser.add_argument("--server-mode", choices=("existing", "owned"), default="existing")
    parser.add_argument("--exit-mode", choices=("sigterm", "window"), default="sigterm")
    parser.add_argument("--no-device", action="store_true", help="Verify server ownership without requiring a logcat reader")
    parser.add_argument("--serial", help="Require a logcat reader for this explicitly selected test device")
    args = parser.parse_args()
    app = args.app.resolve()
    reports = ROOT / "build/reports"
    reports.mkdir(parents=True, exist_ok=True)
    label = f"packaged-{args.server_mode}-{args.exit_mode}"
    before = {int(row[0]) for row in server_rows()}
    if args.server_mode == "existing":
        assert before, "Start a test ADB server separately before exercising borrowed-server mode"

    environment = dict(os.environ)
    for key in ("JAVA_HOME", "ANDROID_HOME", "ANDROID_SDK_ROOT", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS"):
        environment.pop(key, None)
    environment["PATH"] = "/usr/bin:/bin"
    port = None
    if args.server_mode == "owned":
        with socket.socket() as reservation:
            reservation.bind(("127.0.0.1", 0))
            port = reservation.getsockname()[1]
        environment["ADB_SERVER_SOCKET"] = f"tcp:localhost:{port}"
        environment["ADB_MDNS_AUTO_CONNECT"] = "0"  # Do not attach unrelated wireless devices in this probe.

    children = set()
    owned_servers = []
    owned_ready = False
    with tempfile.TemporaryDirectory(prefix="logneko-shutdown-", dir=os.environ.get("TMPDIR")) as scratch:
        scratch = Path(scratch)
        trigger = scratch / "close-window"
        if args.exit_mode == "window":
            java_home = Path(subprocess.check_output(["/usr/libexec/java_home", "-v", "21"], text=True).strip())
            agent = scratch / "window-close-agent.dylib"
            subprocess.run(["/usr/bin/clang", "-dynamiclib", "-Wall", "-Wextra", "-Werror",
                            f"-I{java_home}/include", f"-I{java_home}/include/darwin",
                            str(ROOT / "scripts/fixtures/window_close_agent.c"), "-o", str(agent)], check=True)
            environment["JAVA_TOOL_OPTIONS"] = f"-agentpath:{agent}={trigger}"
        with (reports / f"{label}.log").open("w") as output:
            process = subprocess.Popen([str(app / "Contents/MacOS/LogNeko")], env=environment,
                                       stdout=output, stderr=subprocess.STDOUT)
            try:
                deadline = time.monotonic() + 30
                readers = []
                while time.monotonic() < deadline:
                    assert process.poll() is None, "Packaged app exited during startup; inspect its launch log"
                    rows = process_rows()
                    direct = [row for row in rows if len(row) == 3 and int(row[1]) == process.pid]
                    children.update(int(row[0]) for row in direct)
                    readers = [int(row[0]) for row in direct if " logcat " in row[2]
                               and (not args.serial or f" -s {args.serial} " in row[2])]
                    owned_servers = [int(row[0]) for row in direct if " server nodaemon" in row[2]]
                    owned_ready = bool(owned_servers) and server_ready(port)
                    if (readers or args.no_device) and (owned_ready or args.server_mode == "existing"):
                        break
                    time.sleep(0.2)
                assert readers or args.no_device, "App did not start a logcat reader for the expected test device"
                if args.server_mode == "owned":
                    assert len(owned_servers) == 1, "Expected exactly one directly owned foreground ADB server"
                    assert owned_ready, "The owned server did not finish startup"
                else:
                    assert not owned_servers, "App should borrow the already-running server"
                open_files = subprocess.check_output(["/usr/sbin/lsof", "-p", str(process.pid), "-Fn"], text=True)
                bundled_runtime = any("LogNeko.app/Contents/runtime/" in line and "libjvm" in line
                                      for line in open_files.splitlines())
                assert bundled_runtime, "App did not load its own bundled Java runtime"
                time.sleep(2)
                assert process.poll() is None, "Packaged app exited after connecting"
                if args.exit_mode == "window":
                    trigger.touch()
                else:
                    process.terminate()
                process.wait(timeout=10)
                if args.exit_mode == "window":
                    assert process.returncode == 0, f"Window close did not exit normally: {process.returncode}"
                deadline = time.monotonic() + 5
                while any(alive(pid) for pid in children) and time.monotonic() < deadline:
                    time.sleep(0.1)
                assert not any(alive(pid) for pid in children), "Shutdown left an owned ADB process running"
                after = {int(row[0]) for row in server_rows()}
                assert before <= after, "Shutdown stopped a pre-existing ADB server"
                assert not after - before, "Shutdown left a new detached ADB server running"
                if port is not None:
                    with socket.socket() as probe:
                        probe.settimeout(1)
                        assert probe.connect_ex(("127.0.0.1", port)) != 0, "Owned server port is still listening"
            finally:
                if process.poll() is None:
                    process.terminate()
                    process.wait(timeout=10)

    report = {
        "packaged_app": str(app),
        "packaged_app_launched": True,
        "finder_like_environment": True,
        "bundled_java_loaded": bundled_runtime,
        "sdk_auto_discovered": bool(readers or owned_servers),
        "live_logcat_child_started": bool(readers),
        "server_mode": args.server_mode,
        "owned_foreground_server_started": bool(owned_servers),
        "exit_mode": args.exit_mode,
        "test_only_window_event_agent": args.exit_mode == "window",
        "shutdown_removed_owned_children": True,
        "no_new_detached_server_after_exit": True,
        "preexisting_servers_preserved": sorted(before),
    }
    (reports / f"{label}.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
