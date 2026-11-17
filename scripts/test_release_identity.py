"""Regression guards for the single-k product name and identity."""
from pathlib import Path
import os
import tempfile
import unittest
import xml.etree.ElementTree as ET

import release


LEGACY_NAME = b"lognek" + b"ko"
IGNORED = {".git", ".gradle", ".kotlin", ".idea", "build", "__pycache__", "node_modules"}


def stale_branding(root: Path) -> list[str]:
    findings = []
    for current, directories, files in os.walk(root, followlinks=False):
        directories[:] = [d for d in directories if d not in IGNORED]
        for name in files:
            path = Path(current) / name
            if path.is_symlink():
                continue
            relative = path.relative_to(root).as_posix()
            data = path.read_bytes()
            if LEGACY_NAME in relative.lower().encode() or (b"\0" not in data and LEGACY_NAME in data.lower()):
                findings.append(relative)
    return sorted(findings)


class ProductIdentityTests(unittest.TestCase):
    def test_current_source_and_paths_contain_no_legacy_spelling(self):
        self.assertEqual(stale_branding(release.ROOT), [])

    def test_stale_branding_guard_detects_text_and_paths_but_not_build_cache(self):
        scratch = os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR") or release.ROOT / "build"
        Path(scratch).mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="logneko-identity-", dir=scratch) as directory:
            root = Path(directory)
            (root / "README.md").write_bytes(LEGACY_NAME.upper())
            (root / (LEGACY_NAME.decode() + ".txt")).write_text("fixture")
            (root / "build").mkdir()
            (root / "build/old.txt").write_bytes(LEGACY_NAME)
            self.assertEqual(stale_branding(root), ["README.md", LEGACY_NAME.decode() + ".txt"])

    def test_native_names_icons_and_entrypoint_agree(self):
        build = (release.ROOT / "desktopApp/build.gradle.kts").read_text()
        self.assertIn('rootProject.name = "LogNeko"', (release.ROOT / "settings.gradle.kts").read_text())
        for value in ('packageName = "LogNeko"', 'packageName = "logneko"', 'menuGroup = "LogNeko"',
                      'bundleID = "com.commit451.logneko"', 'mainClass = "com.commit451.logneko.MainKt"',
                      'upgradeUuid = "6f6fbfb7-0cdc-5f1c-9dd6-f2f1933df10b"'):
            self.assertIn(value, build)
        for suffix in ("png", "ico", "icns"):
            name = f"logneko.{suffix}"
            self.assertIn(f'icons/{name}', build)
            self.assertTrue((release.ROOT / "desktopApp/icons" / name).is_file())
        entry = (release.ROOT / "desktopApp/src/main/kotlin/com/commit451/logneko/main.kt").read_text()
        self.assertIn('title = "LogNeko"', entry)
        self.assertIn('println("LogNeko ${AppVersion.NAME}")', entry)

    def test_optional_android_fixture_uses_the_same_identity(self):
        folder = release.ROOT / "test-fixtures/android-log-emitter"
        root = ET.parse(folder / "AndroidManifest.xml").getroot()
        package = "com.commit451.logneko.testfixture"
        self.assertEqual(root.attrib["package"], package)
        app = root.find("application")
        assert app is not None
        self.assertEqual(app.attrib["{http://schemas.android.com/apk/res/android}label"], "LogNeko test fixture")
        for source in folder.glob("*.java"):
            self.assertTrue(source.read_text().startswith(f"package {package};"), source.name)
        test = (release.ROOT / "shared/src/jvmTest/kotlin/com/commit451/logneko/LiveTypedFiltersTest.kt").read_text()
        self.assertIn(f'private val packageName = "{package}"', test)
        builder = (release.ROOT / "scripts/build_android_log_fixture.py").read_text()
        self.assertIn("LogNekoTestFixture.apk", builder)


if __name__ == "__main__":
    unittest.main()
