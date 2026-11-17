#!/usr/bin/env python3
"""Synthetic ADB process/socket fixture. Never connects to Android devices."""
import json
import os
from pathlib import Path
import socket
import struct
import sys
import time

root = Path(__file__).parent
args = sys.argv[1:]
with (root / "commands.jsonl").open("a") as output:
    output.write(json.dumps(args) + "\n")
if args == ["version"]:
    print("Android Debug Bridge version 1.0.41")
    sys.exit(0)
if args[-2:] == ["server", "nodaemon"]:
    with (root / "server-pids").open("a") as output:
        output.write(str(os.getpid()) + "\n")
    if (root / "fail-start").exists():
        sys.exit(17)
    if (root / "stall-start").exists():
        time.sleep(60)
    port = int(args[1].rsplit(":", 1)[1])
    with socket.socket() as server:
        server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        server.bind(("127.0.0.1", port))
        server.listen()
        if (root / "slow-ready").exists():
            time.sleep(1.2)
        while True:
            connection, _ = server.accept()
            with connection:
                connection.settimeout(1)
                try:
                    header = connection.recv(4)
                    if not header:
                        continue
                    request = connection.recv(int(header, 16))
                    if request != b"host:version":
                        raise RuntimeError("Unexpected fixture request")
                    version_file = root / "server-version"
                    version = int(version_file.read_text()) if version_file.exists() else 41
                    connection.sendall(b"OKAY0004" + f"{version:04x}".encode())
                except (OSError, ValueError):
                    pass
else:
    # A plain client must never be allowed to auto-start a daemon.
    if args[:2] != ["-H", "127.0.0.1"] or args[2] != "-P":
        raise RuntimeError("Client did not use explicit non-autostart endpoint")
    with socket.create_connection(("127.0.0.1", int(args[3])), timeout=1):
        pass
    command = args[4:]
    if command == ["devices", "-l"]:
        print("List of devices attached\nfixture-device\tdevice model:Synthetic_fixture")
    elif "logcat" in command and "-c" not in command:
        (root / "reader-pid").write_text(str(os.getpid()))
        if "-B" in command:
            payload = b"\x04Fixture\x00synthetic lifecycle record\x00"
            sys.stdout.buffer.write(struct.pack("<HHiiiiII", len(payload), 28, 1, 2, 1, 0, 0, 10001) + payload)
            sys.stdout.buffer.flush()
        else:
            print("11-16 12:34:56.789 1 2 I Fixture: synthetic lifecycle record", flush=True)
        time.sleep(60)
    elif command[-2:] == ["date", "+%s"]:
        print("1")
    elif "packages" in command:
        print("package:com.example.fixture uid:10001")
    elif "ps" in command:
        print("PID UID ELAPSED NAME\n1 10001 00:01 com.example.fixture")
    elif "-c" not in command:
        raise RuntimeError("Unexpected fixture command: " + repr(command))
