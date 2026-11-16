#!/usr/bin/env python3
"""Isolated Developer ID setup, notarization, and fail-closed Gatekeeper checks.

Only the standard library is needed. Secret values are never printed. The
keychain belongs to this build, not to the user's existing signing setup.
"""
from __future__ import annotations

import argparse
import base64
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import subprocess
import tempfile
import time

from release import ROOT, mac_package_version, sha256

EXPECTED_TEAM = "83649FX65K"
CERTIFICATE_PREFIX = "Developer ID Application: "


def run_tool(command: list[str], *, timeout: int = 120, check: bool = True) -> subprocess.CompletedProcess:
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"{Path(command[0]).name} {command[1]} timed out") from None
    if check and result.returncode:
        # In particular, do not expose security import/unlock passwords through
        # CalledProcessError or an echoed command line.
        raise RuntimeError(f"{Path(command[0]).name} {command[1]} failed (exit {result.returncode})")
    return result


def required_environment(names: tuple[str, ...]) -> dict[str, str]:
    missing = [name for name in names if not os.environ.get(name, "").strip()]
    if missing:
        raise ValueError("Missing required macOS release credentials: " + ", ".join(missing))
    return {name: os.environ[name] for name in names}


def signing_directory() -> Path:
    scratch = os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR")
    if not scratch:
        raise ValueError("RUNNER_TEMP or TMPDIR must designate build-owned scratch storage")
    return Path(scratch).resolve() / "lognekko-signing"


def setup() -> None:
    values = required_environment(("MACOS_CERTIFICATE_P12", "MACOS_CERTIFICATE_PASSWORD", "GITHUB_ENV"))
    certificate = base64.b64decode(values["MACOS_CERTIFICATE_P12"], validate=True)
    if not certificate:
        raise ValueError("The signing certificate bundle is empty")
    directory = signing_directory()
    directory.mkdir(mode=0o700)  # Refuse to overwrite another build's keychain.
    keychain = directory / "signing.keychain-db"
    p12 = directory / "certificate.p12"
    password = secrets.token_urlsafe(48)
    p12.write_bytes(certificate)
    p12.chmod(0o600)
    try:
        run_tool(["security", "create-keychain", "-p", password, str(keychain)])
        run_tool(["security", "set-keychain-settings", "-lut", "21600", str(keychain)])
        run_tool(["security", "unlock-keychain", "-p", password, str(keychain)])
        run_tool(["security", "import", str(p12), "-k", str(keychain), "-P", values["MACOS_CERTIFICATE_PASSWORD"],
                  "-T", "/usr/bin/codesign", "-T", "/usr/bin/security"])
        run_tool(["security", "set-key-partition-list", "-S", "apple-tool:,apple:,codesign:", "-s", "-k", password, str(keychain)])
        # codesign/jpackage also consult the search list, even with --keychain.
        # Append this build's identity without dropping any existing keychains.
        listed = shlex.split(run_tool(["security", "list-keychains", "-d", "user"]).stdout)
        if str(keychain) not in listed:
            run_tool(["security", "list-keychains", "-d", "user", "-s", *listed, str(keychain)])
        identities = run_tool(["security", "find-identity", "-v", "-p", "codesigning", str(keychain)]).stdout
        matches = re.findall(r'"(Developer ID Application: [^"\n]+)"', identities)
        if len(matches) != 1 or not matches[0].endswith(f"({EXPECTED_TEAM})"):
            raise ValueError("Expected one valid Developer ID Application identity for the configured Apple team")
        identity = matches[0].removeprefix(CERTIFICATE_PREFIX)
        with Path(values["GITHUB_ENV"]).open("a", encoding="utf-8") as output:
            output.write(f"LOGNEKKO_SIGNING_IDENTITY={identity}\nLOGNEKKO_SIGNING_KEYCHAIN={keychain}\nLOGNEKKO_REQUIRE_SIGNING=true\n")
        print("Verified isolated Developer ID keychain; release signing is required.")
    except BaseException:
        cleanup()
        raise
    finally:
        p12.unlink(missing_ok=True)


def cleanup() -> None:
    directory = signing_directory()
    if not directory.exists():
        return
    if directory.is_symlink():
        raise ValueError("Refusing to clean a symlinked signing directory")
    keychain = directory / "signing.keychain-db"
    if keychain.exists():
        # Remove only this build's entry; preserve concurrently added keychains.
        listed = shlex.split(run_tool(["security", "list-keychains", "-d", "user"]).stdout)
        retained = [path for path in listed if Path(path).resolve() != keychain.resolve()]
        if retained != listed:
            run_tool(["security", "list-keychains", "-d", "user", "-s", *retained])
        run_tool(["security", "delete-keychain", str(keychain)])
    shutil.rmtree(directory)
    print("Removed this build's signing keychain and temporary credentials.")


def check_signature_details(details: str, *, hardened: bool) -> None:
    lines = details.splitlines()
    if f"TeamIdentifier={EXPECTED_TEAM}" not in lines:
        raise ValueError("Signature is not from the configured Apple team")
    if not any(line.startswith("Authority=" + CERTIFICATE_PREFIX) for line in lines):
        raise ValueError("A Developer ID Application signature is required; ad-hoc and App Store signatures are not accepted")
    if not any(line.startswith("Timestamp=") for line in lines):
        raise ValueError("A secure signing timestamp is required")
    if hardened and not any("flags=" in line and "runtime" in line for line in lines):
        raise ValueError("The application must enable Hardened Runtime")


def verify_signature(path: Path, *, hardened: bool) -> None:
    command = ["codesign", "--verify", "--strict"]
    if path.suffix == ".app":
        command.append("--deep")
    run_tool([*command, str(path)])
    result = run_tool(["codesign", "-dv", "--verbose=4", str(path)])
    check_signature_details(result.stdout + result.stderr, hardened=hardened)


def verify_distribution(dmg: Path, app: Path) -> None:
    verify_signature(dmg, hardened=False)
    verify_signature(app, hardened=True)
    run_tool(["xcrun", "stapler", "validate", str(dmg)])
    run_tool(["spctl", "--assess", "--type", "open", "--context", "context:primary-signature", "--verbose=2", str(dmg)])
    assessment = run_tool(["spctl", "--assess", "--type", "execute", "--verbose=2", str(app)])
    if "source=Notarized Developer ID" not in assessment.stdout + assessment.stderr:
        raise ValueError("Gatekeeper did not recognize the application as Notarized Developer ID")
    print("Verified Developer ID, Hardened Runtime, stapled DMG ticket, and Gatekeeper acceptance.")


def sign_disk_image(dmg: Path) -> None:
    values = required_environment(("LOGNEKKO_SIGNING_IDENTITY", "LOGNEKKO_SIGNING_KEYCHAIN"))
    identity = values["LOGNEKKO_SIGNING_IDENTITY"]
    if not identity.endswith(f"({EXPECTED_TEAM})") or identity.startswith(CERTIFICATE_PREFIX):
        raise ValueError("Expected the short Developer ID identity for the configured team")
    # JDK 21 --mac-sign signs the contained app, not the outer DMG container.
    run_tool(["codesign", "--force", "--sign", CERTIFICATE_PREFIX + identity, "--timestamp",
              "--keychain", values["LOGNEKKO_SIGNING_KEYCHAIN"], str(dmg)])
    verify_signature(dmg, hardened=False)


def notary_json(arguments: list[str], authentication: list[str], *, timeout: int = 120) -> dict:
    result = run_tool(["xcrun", "notarytool", *arguments, *authentication, "--output-format", "json"], timeout=timeout, check=False)
    try:
        data = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise RuntimeError(f"notarytool {arguments[0]} did not return a status document (exit {result.returncode})") from error
    if result.returncode and data.get("status") not in ("Accepted", "Invalid", "Rejected", "In Progress"):
        raise RuntimeError(f"notarytool {arguments[0]} failed (exit {result.returncode})")
    return data


def notarize_file(dmg: Path, report: Path, authentication: list[str]) -> None:
    verify_signature(dmg, hardened=False)
    digest = sha256(dmg)
    receipt = json.loads(report.read_text()) if report.exists() else None
    if receipt is not None:
        if digest not in (receipt["submitted_sha256"], receipt.get("stapled_sha256")):
            raise ValueError("DMG changed since its notarization submission; preserve/review the previous receipt before resubmitting")
        submission = receipt["id"]
    else:
        result = notary_json(["submit", str(dmg), "--no-wait"], authentication, timeout=600)
        submission = result["id"]
        receipt = {"id": submission, "submitted_sha256": digest, "status": "In Progress"}
        report.parent.mkdir(parents=True, exist_ok=True)
        report.write_text(json.dumps(receipt, indent=2) + "\n")
    print(f"Apple notarization submission: {submission}", flush=True)
    result = notary_json(["info", submission], authentication)
    if result["status"] == "In Progress":
        notary_json(["wait", submission, "--timeout", "30m"], authentication, timeout=1860)
        result = notary_json(["info", submission], authentication)
    if result["id"].lower() != submission.lower():
        raise ValueError("Apple returned a different notarization submission")
    receipt["status"] = result["status"]
    report.write_text(json.dumps(receipt, indent=2) + "\n")
    if result["status"] == "In Progress":
        raise RuntimeError(f"Apple is still processing submission {submission}; rerun notarization with the same DMG and receipt to resume without reuploading")
    log_path = report.with_name(report.stem + "-apple-log.json")
    run_tool(["xcrun", "notarytool", "log", submission, str(log_path), *authentication])
    log = json.loads(log_path.read_text())
    if result["status"] != "Accepted" or log.get("status") != "Accepted":
        raise RuntimeError(f"Apple did not accept the DMG. See {log_path} for validation issues.")
    if log.get("sha256", "").lower() != receipt["submitted_sha256"]:
        raise ValueError("Apple's notarization log does not match the submitted DMG digest")
    for attempt in range(3):
        stapled = run_tool(["xcrun", "stapler", "staple", str(dmg)], check=False)
        if stapled.returncode == 0:
            break
        if attempt == 2:
            raise RuntimeError("Apple accepted the DMG, but stapling failed; the receipt is retained for retry")
        time.sleep(10)
    run_tool(["xcrun", "stapler", "validate", str(dmg)])
    receipt["stapled_sha256"] = sha256(dmg)
    report.write_text(json.dumps(receipt, indent=2) + "\n")
    print("Apple notarization accepted and independently read back; ticket stapled and validated.")


def notarize(version: str) -> None:
    values = required_environment(("APPLE_API_KEY_ID", "APPLE_API_ISSUER_ID", "APPLE_API_PRIVATE_KEY"))
    dmg = ROOT / "desktopApp/build/compose/binaries/main/dmg" / f"LogNekko-{mac_package_version(version)}.dmg"
    target = os.environ.get("RELEASE_TARGET", "macos-local")
    if not re.fullmatch(r"macos-(arm64|x64|local)", target):
        raise ValueError("Unexpected macOS release target")
    report = ROOT / "build/reports/notarization" / f"{target}.json"
    if not report.exists():
        sign_disk_image(dmg)
    directory = signing_directory()
    directory.mkdir(mode=0o700, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="notary-", dir=directory) as temporary:
        key = Path(temporary) / "AuthKey.p8"
        key.write_text(values["APPLE_API_PRIVATE_KEY"])
        key.chmod(0o600)
        authentication = ["--key", str(key), "--key-id", values["APPLE_API_KEY_ID"], "--issuer", values["APPLE_API_ISSUER_ID"]]
        notarize_file(dmg, report, authentication)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("setup")
    commands.add_parser("cleanup")
    notarization = commands.add_parser("notarize")
    notarization.add_argument("--version", required=True)
    args = parser.parse_args()
    if args.command == "setup":
        setup()
    elif args.command == "cleanup":
        cleanup()
    else:
        notarize(args.version)


if __name__ == "__main__":
    main()
