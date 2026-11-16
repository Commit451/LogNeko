"""Unit fixtures for release guards. No network calls or real releases are made."""
import copy
import contextlib
import io
import os
from pathlib import Path
import plistlib
import re
import struct
import tempfile
import unittest
from unittest.mock import patch

import release
from publish_release import GitHub, publish, verify_assets

SHA = "a" * 40
VERSION = "0.2.3"
TAG = "v" + VERSION


class SyntheticGitHub(GitHub):
    """Explicit in-memory API test double, not evidence of a live publication."""
    def __init__(self):
        super().__init__("fixture/LogNekko")
        self.record: dict | None = None
        self.remote_assets = []
        self.calls = []
        self.current_tag = SHA
        self.corrupt_upload = False
        self.fail_upload_after: int | None = None
        self.tag_moves_after_upload = False

    def tag_commit(self, tag):
        if self.tag_moves_after_upload and self.remote_assets:
            return "b" * 40
        return self.current_tag

    def release(self, tag):
        return copy.deepcopy(self.record)

    def api(self, path, method="GET", payload=None, allow_missing=False):
        self.calls.append((method, path, copy.deepcopy(payload)))
        if method == "POST" and path == "releases":
            assert payload is not None
            self.record = {**payload, "id": 1, "html_url": "https://example.invalid/fixture-release"}
        elif method == "PATCH" and path == "releases/1":
            assert self.record is not None and payload is not None
            self.record.update(payload)
        elif method != "GET" or path != "releases/1":
            raise AssertionError((method, path))
        return copy.deepcopy(self.record)

    def assets(self, release_id):
        return copy.deepcopy(self.remote_assets)

    def upload(self, tag, path):
        if self.fail_upload_after is not None and len(self.remote_assets) >= self.fail_upload_after:
            raise RuntimeError("Injected upload failure")
        self.calls.append(("UPLOAD", path.name, None))
        self.remote_assets.append({
            "name": path.name, "state": "uploaded", "size": path.stat().st_size,
            "digest": "sha256:" + ("0" * 64 if self.corrupt_upload else release.sha256(path)),
        })


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        scratch = os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR") or release.ROOT / "build"
        Path(scratch).mkdir(parents=True, exist_ok=True)
        self.directory = tempfile.TemporaryDirectory(prefix="lognekko-unit-", dir=scratch)
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)

    def bundle(self):
        source, destination = self.root / "inputs", self.root / "complete"
        source.mkdir()
        # These are deliberately synthetic checksum/inventory fixtures, not installers.
        for name in release.installer_names(VERSION):
            (source / name).write_bytes(f"UNIT TEST FIXTURE: {name}".encode())
        with contextlib.redirect_stdout(io.StringIO()):
            release.assemble(VERSION, source, destination)
        return destination

    def publish(self, api, directory):
        return publish(api, TAG, SHA, directory, event="push", ref=f"refs/tags/{TAG}")

    def test_strict_numeric_versions_and_native_limits(self):
        for value in ("0.1.0", "1.2.3", "255.255.65535"):
            with self.subTest(value=value):
                self.assertEqual(".".join(map(str, release.parse_version(value))), value)
        for value in ("1.2", "v1.2.3", "01.2.3", "1.02.3", "1.2.03", "1.2.3-rc.1", "1.2.3+meta", "1.2.3\n", "-1.0.0", "256.1.1", "1.256.1", "1.1.65536", "1.2.3;echo bad", ""):
            with self.subTest(value=value), self.assertRaises(ValueError):
                release.parse_version(value)

    def test_only_version_tags_publish_metadata(self):
        self.assertEqual(release.metadata("push", TAG, "9.9.9"), {"version": VERSION, "tag": TAG})
        self.assertEqual(release.metadata("push", "0.0.2", "9.9.9"), {"version": "0.0.2", "tag": "0.0.2"})
        self.assertEqual(release.metadata("workflow_dispatch", "main", VERSION), {"version": VERSION, "tag": ""})
        for tag in ("main", "0.2", "00.2.3", "0.2.3-rc.1", "0.2.3\n", "V0.2.3", "vv0.2.3", "v0.2", "v0.2.3-rc.1", "v0.2.3\n"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                release.version_from_tag(tag)
        with self.assertRaises(ValueError):
            release.metadata("pull_request", TAG, VERSION)

    def test_mac_versions_are_positive_and_monotonic(self):
        self.assertEqual(release.mac_package_version("0.1.0"), "1.1.0")
        self.assertEqual(release.mac_package_version("1.0.0"), "2.0.0")
        self.assertGreater(tuple(map(int, release.mac_package_version("1.0.0").split("."))), tuple(map(int, release.mac_package_version("0.255.65535").split("."))))

    def test_packaging_explicitly_creates_portable_app_images(self):
        workflow = (release.ROOT / ".github/workflows/release.yml").read_text()
        commands = [line for line in workflow.splitlines() if "run:" in line and ":desktopApp:packageDistributionForCurrentOS" in line]
        self.assertEqual(len(commands), 3)
        for command in commands:
            self.assertIn(":desktopApp:createDistributable", command)
            self.assertIn("-PappVersion=", command)

    def test_inventory_is_exact_and_architecture_specific(self):
        names = release.installer_names(VERSION)
        self.assertEqual(len(names), 6)
        self.assertIn(f"LogNekko-{VERSION}-macos-arm64.dmg", names)
        self.assertIn(f"LogNekko-{VERSION}-macos-x64.dmg", names)
        self.assertIn(f"LogNekko-{VERSION}-windows-x64.zip", names)
        self.assertIn(f"LogNekko-{VERSION}-linux-x64.tar.gz", names)

    def test_application_identity_matches_bundle_launcher_and_all_kotlin_sources(self):
        self.assertEqual(release.APP_PACKAGE, "com.commit451.lognekko")
        build = (release.ROOT / "desktopApp/build.gradle.kts").read_text()
        self.assertIn(f'bundleID = "{release.APP_PACKAGE}"', build)
        self.assertIn(f'mainClass = "{release.APP_PACKAGE}.MainKt"', build)
        package_path = release.APP_PACKAGE.replace(".", "/")
        generated = (release.ROOT / "shared/build.gradle.kts").read_text()
        self.assertIn(f'{package_path}/AppVersion.kt', generated)
        self.assertIn(f'package {release.APP_PACKAGE}\\n', generated)
        sources = [path for module in ("desktopApp", "shared")
                   for path in (release.ROOT / module / "src").rglob("*.kt")]
        self.assertTrue(sources)
        for source in sources:
            with self.subTest(source=source.relative_to(release.ROOT)):
                declarations = re.findall(r"(?m)^package ([\w.]+)$", source.read_text())
                self.assertEqual(declarations, [release.APP_PACKAGE])
                self.assertIn(f"/kotlin/{package_path}/", source.as_posix())

    def test_identity_change_preserves_existing_user_settings(self):
        main = (release.ROOT / "desktopApp/src/main/kotlin/com/commit451/lognekko/main.kt").read_text()
        self.assertIn('Preferences.userRoot().node("com/commit451/logcat")', main)

    def test_mac_smoke_rejects_wrong_bundle_or_launcher_before_execution(self):
        app = self.root / "LogNekko.app"
        contents = app / "Contents"
        (contents / "app").mkdir(parents=True)
        for bundle, launcher in (("com.example.wrong", release.APP_PACKAGE),
                                 (release.APP_PACKAGE, "com.example.wrong")):
            with self.subTest(bundle=bundle, launcher=launcher):
                (contents / "Info.plist").write_bytes(plistlib.dumps({"CFBundleIdentifier": bundle}))
                (contents / "app/LogNekko.cfg").write_text(f"[Application]\napp.mainclass={launcher}.MainKt\n")
                with patch.object(release, "run") as run_command, patch.object(release.subprocess, "Popen") as launch:
                    with self.assertRaises(AssertionError):
                        release.smoke_app(app, VERSION, "macos-arm64")
                    run_command.assert_not_called()
                    launch.assert_not_called()

    def test_assemble_hashes_every_platform_download(self):
        directory = self.bundle()
        self.assertEqual(len(release.validate_complete(VERSION, directory)), 8)
        self.assertIn("private repository", (directory / "INSTALL.md").read_text())
        self.assertIn("unsigned", (directory / "INSTALL.md").read_text())

    def test_modified_binary_is_rejected(self):
        directory = self.bundle()
        (directory / next(iter(release.installer_names(VERSION)))).write_bytes(b"modified unit fixture")
        with self.assertRaises(AssertionError):
            release.validate_complete(VERSION, directory)

    def test_missing_platform_is_rejected(self):
        source = self.root / "inputs"
        source.mkdir()
        with self.assertRaises(AssertionError):
            release.assemble(VERSION, source, self.root / "complete")

    def test_unexpected_file_is_rejected(self):
        directory = self.bundle()
        (directory / "unrelated.txt").write_text("fixture")
        with self.assertRaises(AssertionError):
            release.validate_complete(VERSION, directory)

    def test_binary_headers_verify_advertised_architecture(self):
        path = self.root / "fixture-binary"
        data = bytearray(64)
        data[:4] = b"\xcf\xfa\xed\xfe"
        struct.pack_into("<I", data, 4, 0x0100000C)
        path.write_bytes(data)
        self.assertEqual(release.binary_arch(path), "arm64")
        data[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<H", data, 18, 62)
        path.write_bytes(data)
        self.assertEqual(release.binary_arch(path), "x64")
        data[:2] = b"MZ"
        struct.pack_into("<I", data, 60, 64)
        path.write_bytes(data + b"PE\x00\x00" + struct.pack("<H", 0x8664))
        self.assertEqual(release.binary_arch(path), "x64")

    def test_draft_upload_readback_then_publish(self):
        directory, api = self.bundle(), SyntheticGitHub()
        result = self.publish(api, directory)
        self.assertFalse(result["draft"])
        creation = next(payload for method, _, payload in api.calls if method == "POST")
        self.assertTrue(creation["draft"])
        self.assertFalse(creation["prerelease"])
        self.assertEqual(creation["target_commitish"], SHA)
        self.assertEqual(len(api.remote_assets), 8)
        self.assertEqual([c[0] for c in api.calls].count("PATCH"), 1)
        self.assertEqual(next(p for m, _, p in api.calls if m == "PATCH")["make_latest"], "legacy")

    def test_bare_tag_creates_release_without_adding_a_prefix(self):
        directory, api = self.bundle(), SyntheticGitHub()
        result = publish(api, VERSION, SHA, directory, event="push", ref=f"refs/tags/{VERSION}")
        self.assertEqual(result["tag_name"], VERSION)
        self.assertFalse(result["draft"])

    def test_bare_tag_is_looked_up_verbatim(self):
        api = GitHub("fixture/LogNekko")
        with patch.object(api, "api", return_value={"object": {"type": "commit", "sha": SHA}}) as get:
            self.assertEqual(api.tag_commit("0.0.2"), SHA)
            get.assert_called_once_with("git/ref/tags/0.0.2")
        workflow = (release.ROOT / ".github/workflows/release.yml").read_text()
        self.assertIn("- '[0-9]*'", workflow)
        self.assertIn("- 'v*'", workflow)

    def test_manual_build_cannot_publish(self):
        api = SyntheticGitHub()
        with self.assertRaises(ValueError):
            publish(api, TAG, SHA, self.bundle(), event="workflow_dispatch", ref="refs/heads/main")
        self.assertEqual(api.calls, [])

    def test_moved_tag_cannot_publish(self):
        api = SyntheticGitHub()
        api.current_tag = "b" * 40
        with self.assertRaises(RuntimeError):
            self.publish(api, self.bundle())
        self.assertEqual(api.calls, [])

    def test_tag_move_during_upload_leaves_draft(self):
        api = SyntheticGitHub()
        api.tag_moves_after_upload = True
        with self.assertRaises(RuntimeError):
            self.publish(api, self.bundle())
        assert api.record is not None
        self.assertTrue(api.record["draft"])

    def test_corrupt_remote_asset_never_publishes(self):
        api = SyntheticGitHub()
        api.corrupt_upload = True
        with self.assertRaises(RuntimeError):
            self.publish(api, self.bundle())
        assert api.record is not None
        self.assertTrue(api.record["draft"])
        self.assertFalse(any(method == "PATCH" for method, _, _ in api.calls))

    def test_failed_upload_can_resume_without_clobber(self):
        directory, api = self.bundle(), SyntheticGitHub()
        api.fail_upload_after = 1
        with self.assertRaises(RuntimeError):
            self.publish(api, directory)
        assert api.record is not None
        self.assertTrue(api.record["draft"])
        api.fail_upload_after = None
        self.assertFalse(self.publish(api, directory)["draft"])
        self.assertEqual(len([call for call in api.calls if call[0] == "UPLOAD"]), 8)

    def test_published_replay_is_read_only(self):
        directory, api = self.bundle(), SyntheticGitHub()
        self.publish(api, directory)
        before = len(api.calls)
        self.publish(api, directory)
        self.assertEqual(len(api.calls), before)

    def test_unrelated_draft_is_preserved(self):
        api = SyntheticGitHub()
        api.record = {"id": 1, "tag_name": TAG, "draft": True, "prerelease": False, "body": "manually curated draft"}
        with self.assertRaises(RuntimeError):
            self.publish(api, self.bundle())
        self.assertEqual(api.calls, [])

    def test_duplicate_or_extra_remote_assets_are_rejected(self):
        paths = release.validate_complete(VERSION, self.bundle())
        asset = {"name": paths[0].name, "state": "uploaded", "size": paths[0].stat().st_size, "digest": "sha256:" + release.sha256(paths[0])}
        with self.assertRaises(RuntimeError):
            verify_assets(paths, [asset, asset], complete=False)
        with self.assertRaises(RuntimeError):
            verify_assets(paths, [{**asset, "name": "unrelated"}], complete=False)

    def test_annotated_tags_are_peeled(self):
        api = GitHub("fixture/LogNekko")
        with patch.object(api, "api", side_effect=[{"object": {"type": "tag", "sha": "b" * 40}}, {"object": {"type": "commit", "sha": SHA}}]):
            self.assertEqual(api.tag_commit(TAG), SHA)


if __name__ == "__main__":
    unittest.main()
