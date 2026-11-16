"""Synthetic notarization/Keychain fixtures, not evidence of live Apple approval."""
import json
import base64
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import macos_release as mac
import release


class MacReleaseTests(unittest.TestCase):
    def setUp(self):
        scratch = os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR") or release.ROOT / "build"
        self.temporary = tempfile.TemporaryDirectory(prefix="lognekko-mac-unit-", dir=scratch)
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.dmg = self.root / "fixture.dmg"
        self.dmg.write_bytes(b"SYNTHETIC DMG FIXTURE; NOT AN INSTALLER")
        self.report = self.root / "notarization.json"
        self.digest = release.sha256(self.dmg)

    def signature(self):
        return (f"Authority=Developer ID Application: Test ({mac.EXPECTED_TEAM})\n"
                f"TeamIdentifier={mac.EXPECTED_TEAM}\nTimestamp=synthetic fixture\n"
                "CodeDirectory flags=0x10000(runtime)\n")

    def test_only_timestamped_developer_id_with_hardened_runtime_is_accepted(self):
        mac.check_signature_details(self.signature(), hardened=True)
        invalid = [self.signature().replace(mac.EXPECTED_TEAM, "WRONGTEAM"),
                   self.signature().replace("Authority=Developer ID Application:", "Authority=Apple Distribution:"),
                   self.signature().replace("Timestamp=", "SignedTime="),
                   self.signature().replace("0x10000(runtime)", "0x2(adhoc)")]
        for details in invalid:
            with self.subTest(details=details), self.assertRaises(ValueError):
                mac.check_signature_details(details, hardened=True)
        mac.check_signature_details(self.signature().replace("0x10000(runtime)", "0x0(none)"), hardened=False)

    def test_absent_credentials_fail_before_touching_keychains(self):
        with patch.dict(os.environ, {}, clear=True), patch.object(mac, "run_tool") as command:
            with self.assertRaisesRegex(ValueError, "Missing required"):
                mac.setup()
            command.assert_not_called()

    def test_command_errors_and_timeouts_do_not_echo_password_arguments(self):
        command = ["security", "import", "fixture", "-P", "private-fixture-password"]
        with patch.object(mac.subprocess, "run", return_value=subprocess.CompletedProcess(command, 1, "", "private-fixture-password")):
            with self.assertRaises(RuntimeError) as error:
                mac.run_tool(command)
            self.assertNotIn("private-fixture-password", str(error.exception))
        with patch.object(mac.subprocess, "run", side_effect=subprocess.TimeoutExpired(command, 1)):
            with self.assertRaises(RuntimeError) as error:
                mac.run_tool(command)
            self.assertNotIn("private-fixture-password", str(error.exception))

    def test_cleanup_removes_only_this_build_keychain(self):
        directory = self.root / "signing"
        directory.mkdir()
        keychain = directory / "signing.keychain-db"
        keychain.touch()
        def command(args, **kwargs):
            stdout = f'"/existing.keychain-db"\n"{keychain}"\n"/concurrent.keychain-db"' if args == ["security", "list-keychains", "-d", "user"] else ""
            return subprocess.CompletedProcess(args, 0, stdout, "")
        with patch.object(mac, "signing_directory", return_value=directory), patch.object(mac, "run_tool", side_effect=command) as run:
            mac.cleanup()
            calls = [call.args[0] for call in run.call_args_list]
            self.assertIn(["security", "list-keychains", "-d", "user", "-s", "/existing.keychain-db", "/concurrent.keychain-db"], calls)
            self.assertIn(["security", "delete-keychain", str(keychain)], calls)
            self.assertFalse(directory.exists())

    def test_setup_appends_build_keychain_without_replacing_existing_search_list(self):
        directory = self.root / "signing"
        environment_file = self.root / "environment"
        def command(args, **kwargs):
            if args[1] == "list-keychains" and "-s" not in args:
                output = '"/existing.keychain-db"'
            elif args[1] == "find-identity":
                output = f'1) ABCDEF "Developer ID Application: Fixture ({mac.EXPECTED_TEAM})"'
            else:
                output = ""
            return subprocess.CompletedProcess(args, 0, output, "")
        environment = {"MACOS_CERTIFICATE_P12": base64.b64encode(b"SYNTHETIC PKCS12").decode(),
                       "MACOS_CERTIFICATE_PASSWORD": "fixture-password", "GITHUB_ENV": str(environment_file)}
        with patch.dict(os.environ, environment, clear=True), patch.object(mac, "signing_directory", return_value=directory), patch.object(mac, "run_tool", side_effect=command) as run:
            mac.setup()
            self.assertIn(["security", "list-keychains", "-d", "user", "-s", "/existing.keychain-db", str(directory / "signing.keychain-db")], [call.args[0] for call in run.call_args_list])
            self.assertNotIn("fixture-password", environment_file.read_text())
            self.assertIn("LOGNEKKO_REQUIRE_SIGNING=true", environment_file.read_text())
            self.assertFalse((directory / "certificate.p12").exists())

    def notary_fixture(self, status):
        def notary(arguments, authentication, **kwargs):
            return {"id": "fixture-submission", "status": status}
        def command(args, **kwargs):
            if args[:3] == ["xcrun", "notarytool", "log"]:
                Path(args[4]).write_text(json.dumps({"jobId": "fixture-submission", "status": status, "sha256": self.digest}))
            if args[:3] == ["xcrun", "stapler", "staple"]:
                self.dmg.write_bytes(b"SYNTHETIC STAPLED DMG FIXTURE")
            return subprocess.CompletedProcess(args, 0, "", "")
        return notary, command

    def test_accepted_notarization_is_read_back_before_stapling_and_can_resume(self):
        notary, command = self.notary_fixture("Accepted")
        with patch.object(mac, "verify_signature"), patch.object(mac, "notary_json", side_effect=notary) as apple, patch.object(mac, "run_tool", side_effect=command) as tool:
            mac.notarize_file(self.dmg, self.report, [])
            self.assertEqual([call.args[0][0] for call in apple.call_args_list], ["submit", "info"])
            receipt = json.loads(self.report.read_text())
            self.assertEqual(receipt["submitted_sha256"], self.digest)
            self.assertEqual(receipt["stapled_sha256"], release.sha256(self.dmg))
            self.assertEqual(receipt["status"], "Accepted")
            self.assertEqual([call.args[0][1:3] for call in tool.call_args_list], [["notarytool", "log"], ["stapler", "staple"], ["stapler", "validate"]])
            apple.reset_mock()
            mac.notarize_file(self.dmg, self.report, [])
            self.assertEqual([call.args[0][0] for call in apple.call_args_list], ["info"])

    def test_rejected_or_pending_notarization_never_staples(self):
        for status in ("Invalid", "In Progress"):
            with self.subTest(status=status):
                self.report.unlink(missing_ok=True)
                notary, command = self.notary_fixture(status)
                with patch.object(mac, "verify_signature"), patch.object(mac, "notary_json", side_effect=notary), patch.object(mac, "run_tool", side_effect=command) as tool:
                    with self.assertRaises(RuntimeError):
                        mac.notarize_file(self.dmg, self.report, [])
                    self.assertEqual(json.loads(self.report.read_text())["status"], status)
                    self.assertFalse(any(call.args[0][1] == "stapler" for call in tool.call_args_list))

    def test_changed_dmg_is_not_silently_resubmitted(self):
        self.report.write_text(json.dumps({"id": "fixture-submission", "submitted_sha256": "0" * 64}))
        with patch.object(mac, "verify_signature"), patch.object(mac, "notary_json") as apple:
            with self.assertRaisesRegex(ValueError, "DMG changed"):
                mac.notarize_file(self.dmg, self.report, [])
            apple.assert_not_called()

    def test_apple_log_digest_must_match_before_stapling(self):
        notary, command = self.notary_fixture("Accepted")
        self.digest = "0" * 64
        with patch.object(mac, "verify_signature"), patch.object(mac, "notary_json", side_effect=notary), patch.object(mac, "run_tool", side_effect=command) as tool:
            with self.assertRaisesRegex(ValueError, "digest"):
                mac.notarize_file(self.dmg, self.report, [])
            self.assertFalse(any(call.args[0][1] == "stapler" for call in tool.call_args_list))

    def test_gatekeeper_must_recognize_notarization_not_only_a_signature(self):
        def result(args, **kwargs):
            return subprocess.CompletedProcess(args, 0, "", "source=Developer ID")
        with patch.object(mac, "verify_signature"), patch.object(mac, "run_tool", side_effect=result):
            with self.assertRaisesRegex(ValueError, "Gatekeeper"):
                mac.verify_distribution(self.dmg, self.root / "fixture.app")

    def test_outer_dmg_is_explicitly_signed_with_a_timestamp(self):
        environment = {"LOGNEKKO_SIGNING_IDENTITY": f"Fixture ({mac.EXPECTED_TEAM})", "LOGNEKKO_SIGNING_KEYCHAIN": "/fixture.keychain"}
        with patch.dict(os.environ, environment, clear=True), patch.object(mac, "run_tool") as run, patch.object(mac, "verify_signature") as verify:
            mac.sign_disk_image(self.dmg)
            command = run.call_args.args[0]
            self.assertIn("--timestamp", command)
            self.assertIn(f"Developer ID Application: Fixture ({mac.EXPECTED_TEAM})", command)
            self.assertIn("/fixture.keychain", command)
            self.assertEqual(command[-1], str(self.dmg))
            verify.assert_called_once_with(self.dmg, hardened=False)

    def test_workflow_notarizes_before_staging_and_always_cleans_credentials(self):
        workflow = (release.ROOT / ".github/workflows/release.yml").read_text()
        self.assertLess(workflow.index("macos_release.py setup"), workflow.index("- name: Test and package macOS"))
        self.assertLess(workflow.index("macos_release.py notarize"), workflow.index("python scripts/release.py stage"))
        self.assertIn("if: always() && runner.os == 'macOS'\n        run: python scripts/macos_release.py cleanup", workflow)
        self.assertIn("LOGNEKKO_REQUIRE_SIGNING: 'true'", workflow)
        self.assertIn("if: failure() && runner.os == 'macOS'", workflow)
        self.assertIn("name: notarization-retry-${{ matrix.target }}", workflow)
        notes = release.install_notes("0.0.3")
        self.assertIn("notarized by Apple", notes)
        self.assertIn("Windows packages remain **unsigned**", notes)


if __name__ == "__main__":
    unittest.main()
