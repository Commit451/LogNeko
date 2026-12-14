#!/usr/bin/env python3
"""Validate release versions, verify real native packages, and assemble downloads.

Only Python's standard library is used. This module never creates tags/releases.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import plistlib
import re
import shutil
import struct
import subprocess
import tarfile
import tempfile
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APP_PACKAGE = "com.commit451.logneko"
VERSION_PATTERN = r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"
TARGETS = {
    "macos-arm64": ("Darwin", "arm64", ("dmg",)),
    "macos-x64": ("Darwin", "x64", ("dmg",)),
    "windows-x64": ("Windows", "x64", ("msi", "zip")),
    "linux-x64": ("Linux", "x64", ("deb", "tar.gz")),
}


def parse_version(value: str) -> tuple[int, int, int]:
    if not re.fullmatch(VERSION_PATTERN, value):
        raise ValueError("Version must be MAJOR.MINOR.PATCH without a prefix, leading zeroes, or suffix.")
    parts = tuple(map(int, value.split(".")))
    if parts[0] > 255 or parts[1] > 255 or parts[2] > 65535:
        raise ValueError("Version exceeds Windows installer limits (255.255.65535).")
    return parts[0], parts[1], parts[2]


def version_from_tag(tag: str) -> str:
    # Accept either established spelling without changing the actual Git tag.
    version = tag[1:] if tag.startswith("v") else tag
    parse_version(version)
    return version


def mac_package_version(version: str) -> str:
    major, minor, patch = parse_version(version)
    return f"{major + 1}.{minor}.{patch}"


def metadata(event: str, ref: str, requested_version: str) -> dict[str, str]:
    if event == "push":
        version = version_from_tag(ref)
        tag = ref
    elif event == "workflow_dispatch":
        parse_version(requested_version)
        version, tag = requested_version, ""
    else:
        raise ValueError(f"Unsupported release event: {event}")
    return {"version": version, "tag": tag}


def installer_names(version: str, target: str | None = None) -> set[str]:
    parse_version(version)
    selected = {target: TARGETS[target]} if target else TARGETS
    return {f"LogNeko-{version}-{name}.{suffix}" for name, (_, _, suffixes) in selected.items() for suffix in suffixes}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while block := stream.read(4 * 1024 * 1024):
            digest.update(block)
    return digest.hexdigest()


def binary_arch(path: Path) -> str:
    with path.open("rb") as stream:
        header = stream.read(64)
        if header[:4] == b"\xcf\xfa\xed\xfe":
            return {0x01000007: "x64", 0x0100000C: "arm64"}[struct.unpack_from("<I", header, 4)[0]]
        if header[:4] == b"\x7fELF" and header[4:6] == b"\x02\x01":
            return {62: "x64", 183: "arm64"}[struct.unpack_from("<H", header, 18)[0]]
        if header[:2] == b"MZ":
            stream.seek(struct.unpack_from("<I", header, 60)[0])
            signature = stream.read(6)
            if signature[:4] != b"PE\x00\x00":
                raise ValueError("Invalid PE signature")
            return {0x8664: "x64", 0xAA64: "arm64"}[struct.unpack_from("<H", signature, 4)[0]]
    raise ValueError(f"Unsupported executable format: {path.name}")


def temporary_directory():
    return tempfile.TemporaryDirectory(prefix="logneko-release-", dir=os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR") or ROOT / "build")


def run(command: list[str], **kwargs) -> subprocess.CompletedProcess:
    return subprocess.run(command, check=True, **kwargs)


def verify_macos_volume_icon(volume: Path) -> None:
    """Check the mounted installer's icon, not only the contained app's icon."""
    icon = volume / ".VolumeIcon.icns"
    expected = ROOT / "desktopApp/icons/logneko.icns"
    if not icon.is_file() or sha256(icon) != sha256(expected):
        raise ValueError("DMG volume icon does not match LogNeko's app icon")
    custom_icon = run(["xcrun", "GetFileInfo", "-aC", str(volume)],
                      capture_output=True, text=True)
    if custom_icon.stdout.strip() != "1":
        raise ValueError("DMG volume is missing the Finder custom-icon flag")
    print("Verified DMG volume icon: LogNeko artwork and Finder custom-icon flag.")


def smoke_app(app: Path, version: str, target: str) -> None:
    system, arch, _ = TARGETS[target]
    if system == "Darwin":
        executable = app / "Contents/MacOS/LogNeko"
        runtime = app / "Contents/runtime/Contents/Home/lib/server/libjvm.dylib"
        info = plistlib.loads((app / "Contents/Info.plist").read_bytes())
        assert info["CFBundleIdentifier"] == APP_PACKAGE
        config = (app / "Contents/app/LogNeko.cfg").read_text()
        assert f"app.mainclass={APP_PACKAGE}.MainKt" in config.splitlines(), "Packaged launcher uses the wrong Kotlin package"
        assert info["CFBundleName"] == info["CFBundleExecutable"] == "LogNeko"
        assert info["CFBundleShortVersionString"] == version
        assert info["CFBundleVersion"] == mac_package_version(version)
        run(["codesign", "--verify", "--deep", "--strict", str(app)])
    elif system == "Windows":
        executable, runtime = app / "LogNeko.exe", app / "runtime/bin/server/jvm.dll"
    else:
        executable, runtime = app / "bin/LogNeko", app / "lib/runtime/lib/server/libjvm.so"
    assert executable.is_file() and runtime.is_file(), "Native launcher or bundled Java runtime is missing"
    assert binary_arch(executable) == arch, "Launcher architecture does not match the advertised download"
    environment = dict(os.environ)
    environment.pop("JAVA_HOME", None)
    environment["PATH"] = ""
    version_result = run([str(executable), "--version"], env=environment, capture_output=True, text=True, timeout=45)
    assert version_result.stdout.strip() == f"LogNeko {version}", repr(version_result.stdout)

    # Exercise the ordinary GUI entry point as well, not just a diagnostic flag.
    reports = ROOT / "build/reports/release-smoke"
    reports.mkdir(parents=True, exist_ok=True)
    with (reports / f"{target}.log").open("w") as log:
        process = subprocess.Popen([str(executable)], stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 5
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError(f"Packaged GUI exited during startup: {process.returncode}")
                time.sleep(0.2)
        finally:
            if process.poll() is None:
                process.terminate()
            try:
                process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=10)
                raise RuntimeError("Packaged application did not terminate")
    print(f"Verified {target}: {version}, {arch}, bundled Java with empty PATH, GUI startup.")


def portable_zip(app: Path, output: Path) -> None:
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for path in sorted(app.rglob("*")):
            if path.is_file():
                if not path.resolve().is_relative_to(app.resolve()):
                    raise ValueError("Portable archive source escapes the app directory")
                archive.write(path, Path("LogNeko") / path.relative_to(app))
    with zipfile.ZipFile(output) as archive:
        assert archive.testzip() is None
        assert "LogNeko/LogNeko.exe" in archive.namelist()
        assert "LogNeko/runtime/bin/server/jvm.dll" in archive.namelist()


def portable_tar(app: Path, output: Path) -> None:
    def normalize(info: tarfile.TarInfo) -> tarfile.TarInfo:
        info.uid = info.gid = 0
        info.uname = info.gname = ""
        return info
    with tarfile.open(output, "w:gz") as archive:
        archive.add(app, arcname="LogNeko", filter=normalize)
    with tarfile.open(output) as archive:
        assert archive.getmember("LogNeko/bin/LogNeko").mode & 0o111
        assert archive.getmember("LogNeko/lib/runtime/lib/server/libjvm.so").isfile()


def stage(version: str, target: str) -> Path:
    parse_version(version)
    system, arch, _ = TARGETS[target]
    assert platform.system() == system, "Cross-platform packaging is not supported"
    actual_arch = {"arm64": "arm64", "aarch64": "arm64", "x86_64": "x64", "amd64": "x64"}.get(platform.machine().lower())
    assert actual_arch == arch, f"Runner architecture is {actual_arch}, expected {arch}"
    base = ROOT / "desktopApp/build/compose/binaries/main"
    output = ROOT / "build/release" / target
    if output.exists():
        shutil.rmtree(output)  # This target's generated staging directory only.
    output.mkdir(parents=True)
    prefix = f"LogNeko-{version}-{target}"

    if system == "Darwin":
        from macos_release import verify_distribution

        installer = base / "dmg" / f"LogNeko-{mac_package_version(version)}.dmg"
        run(["hdiutil", "verify", str(installer)])
        with temporary_directory() as directory:
            mount = Path(directory) / "mounted"
            mount.mkdir()
            run(["hdiutil", "attach", "-nobrowse", "-readonly", "-mountpoint", str(mount), str(installer)])
            try:
                verify_macos_volume_icon(mount)
                verify_distribution(installer, mount / "LogNeko.app")
                smoke_app(mount / "LogNeko.app", version, target)
            finally:
                run(["hdiutil", "detach", str(mount)])
        shutil.copyfile(installer, output / f"{prefix}.dmg")
    elif system == "Windows":
        app = base / "app/LogNeko"
        installer = base / "msi" / f"LogNeko-{version}.msi"
        with installer.open("rb") as stream:
            assert stream.read(8) == bytes.fromhex("d0cf11e0a1b11ae1"), "Invalid MSI container"
        smoke_app(app, version, target)
        shutil.copyfile(installer, output / f"{prefix}.msi")
        portable_zip(app, output / f"{prefix}.zip")
    else:
        candidates = list((base / "deb").glob("*.deb"))
        matching = [p for p in candidates if run(["dpkg-deb", "--field", str(p), "Version"], capture_output=True, text=True).stdout.strip() == f"{version}-1"]
        assert len(matching) == 1, "Expected exactly one DEB for this version"
        installer = matching[0]
        assert run(["dpkg-deb", "--field", str(installer), "Package"], capture_output=True, text=True).stdout.strip() == "logneko"
        assert run(["dpkg-deb", "--field", str(installer), "Architecture"], capture_output=True, text=True).stdout.strip() == "amd64"
        with temporary_directory() as directory:
            run(["dpkg-deb", "--extract", str(installer), directory])
            launchers = list(Path(directory).rglob("bin/LogNeko"))
            assert len(launchers) == 1, "Expected one installed DEB launcher"
            smoke_app(launchers[0].parent.parent, version, target)
        shutil.copyfile(installer, output / f"{prefix}.deb")
        portable_tar(base / "app/LogNeko", output / f"{prefix}.tar.gz")

    assert {p.name for p in output.iterdir()} == installer_names(version, target)
    assert all(p.stat().st_size > 0 for p in output.iterdir())
    print(json.dumps({"target": target, "files": [{"name": p.name, "size": p.stat().st_size, "sha256": sha256(p)} for p in sorted(output.iterdir())]}, indent=2))
    return output


def install_notes(version: str) -> str:
    parse_version(version)
    return f"""# LogNeko {version}

These downloads include Java. You need Android SDK Platform-Tools (`adb`) and an authorized device or emulator. If ADB is missing, select **Set up ADB** for Android CLI installation instructions.

- **macOS Apple Silicon:** `LogNeko-{version}-macos-arm64.dmg`
- **macOS Intel:** `LogNeko-{version}-macos-x64.dmg`
  Open the matching DMG and drag LogNeko into Applications.
- **Windows x64:** `LogNeko-{version}-windows-x64.msi` (per-user installer), or `LogNeko-{version}-windows-x64.zip` (extract the entire folder and run `LogNeko/LogNeko.exe`). Keep the bundled `app` and `runtime` directories alongside the executable.
- **Linux x64:** `LogNeko-{version}-linux-x64.deb` (Debian/Ubuntu), or `LogNeko-{version}-linux-x64.tar.gz` (extract and run `LogNeko/bin/LogNeko`). A graphical desktop and compatible system libraries are required. Linux builds are produced on Ubuntu 24.04.

For Debian/Ubuntu: `sudo apt install ./LogNeko-{version}-linux-x64.deb`.

## Security and access

macOS packages are **Developer ID signed by Commit 451 LLC and notarized by Apple**, with Apple's ticket stapled to each DMG. The app bundle ID is `com.commit451.logneko`. Download the new DMG and install LogNeko in Applications; the new name and bundle ID may leave an older copy alongside it. Existing saved settings are retained, and previously downloaded releases are unchanged. macOS may still show its normal first-open confirmation, but a security bypass is not required.

Windows packages remain **unsigned** and SmartScreen may require per-app approval. Verify the source and checksums; do not disable OS protections globally. Managed-machine policies may apply separately.

`SHA256SUMS` covers every installer/portable archive. On macOS use `shasum -a 256 <file>`; on Linux use `sha256sum <file>`; on Windows use `Get-FileHash <file> -Algorithm SHA256`.

Releases inherit the repository's visibility. A private repository requires repository access to download these assets.
"""


def assemble(version: str, source: Path, destination: Path) -> None:
    expected = installer_names(version)
    assert source.is_dir()
    assert {p.name for p in source.iterdir()} == expected, "Missing or unexpected platform downloads"
    assert all(p.is_file() and not p.is_symlink() and p.stat().st_size > 0 for p in source.iterdir())
    assert source.resolve() != destination.resolve()
    destination.mkdir(parents=True, exist_ok=True)
    assert not any(destination.iterdir()), "Release assembly directory must be empty"
    for name in sorted(expected):
        shutil.copyfile(source / name, destination / name)
    (destination / "SHA256SUMS").write_text("".join(f"{sha256(destination / name)}  {name}\n" for name in sorted(expected)), encoding="utf-8")
    (destination / "INSTALL.md").write_text(install_notes(version), encoding="utf-8")
    validate_complete(version, destination)
    print(f"Verified complete release bundle: {len(expected)} installers/archives plus checksums and instructions.")


def validate_complete(version: str, directory: Path) -> list[Path]:
    expected = installer_names(version)
    assert {p.name for p in directory.iterdir()} == expected | {"SHA256SUMS", "INSTALL.md"}, "Incomplete release bundle"
    entries = [line.split("  ", 1) for line in (directory / "SHA256SUMS").read_text().splitlines()]
    assert len(entries) == len(expected) and {entry[1] for entry in entries} == expected
    for digest, name in entries:
        assert digest == sha256(directory / name), f"Checksum mismatch: {name}"
    paths = sorted(directory.iterdir())
    assert all(p.is_file() and not p.is_symlink() and p.stat().st_size > 0 for p in paths)
    return paths


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    meta = commands.add_parser("metadata")
    meta.add_argument("--event", default=os.environ.get("GITHUB_EVENT_NAME", "workflow_dispatch"))
    meta.add_argument("--ref", default=os.environ.get("GITHUB_REF_NAME", ""))
    meta.add_argument("--version", default=os.environ.get("REQUESTED_VERSION", "0.1.0"))
    package = commands.add_parser("stage")
    package.add_argument("--version", required=True)
    package.add_argument("--target", choices=TARGETS, required=True)
    bundle = commands.add_parser("assemble")
    bundle.add_argument("--version", required=True)
    bundle.add_argument("--source", type=Path, required=True)
    bundle.add_argument("--destination", type=Path, required=True)
    args = parser.parse_args()
    if args.command == "metadata":
        result = metadata(args.event, args.ref, args.version)
        if path := os.environ.get("GITHUB_OUTPUT"):
            with open(path, "a", encoding="utf-8") as output:
                for key, value in result.items():
                    output.write(f"{key}={value}\n")
        print(json.dumps(result))
    elif args.command == "stage":
        stage(args.version, args.target)
    else:
        assemble(args.version, args.source, args.destination)


if __name__ == "__main__":
    main()
