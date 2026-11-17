"""Mounted-volume fixtures for icon guards; these do not build real DMGs."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import release


class MacVolumeIconTests(unittest.TestCase):
    def setUp(self):
        scratch = os.environ.get("RUNNER_TEMP") or os.environ.get("TMPDIR") or release.ROOT / "build"
        self.temporary = tempfile.TemporaryDirectory(prefix="logneko-icon-unit-", dir=scratch)
        self.addCleanup(self.temporary.cleanup)
        self.volume = Path(self.temporary.name)
        self.icon = self.volume / ".VolumeIcon.icns"
        shutil.copyfile(release.ROOT / "desktopApp/icons/logneko.icns", self.icon)

    def test_matching_artwork_and_finder_flag_are_accepted(self):
        result = subprocess.CompletedProcess([], 0, "1\n", "")
        with patch.object(release, "run", return_value=result) as command:
            release.verify_macos_volume_icon(self.volume)
            command.assert_called_once_with(
                ["xcrun", "GetFileInfo", "-aC", str(self.volume)],
                capture_output=True, text=True,
            )

    def test_missing_icon_is_rejected(self):
        self.icon.unlink()
        with patch.object(release, "run") as command:
            with self.assertRaisesRegex(ValueError, "volume icon does not match"):
                release.verify_macos_volume_icon(self.volume)
            command.assert_not_called()

    def test_wrong_icon_is_rejected(self):
        self.icon.write_bytes(b"SYNTHETIC WRONG ICON; NOT ICNS ARTWORK")
        with patch.object(release, "run") as command:
            with self.assertRaisesRegex(ValueError, "volume icon does not match"):
                release.verify_macos_volume_icon(self.volume)
            command.assert_not_called()

    def test_matching_artwork_without_finder_flag_is_rejected(self):
        for output in ("0\n", "", "unexpected output\n"):
            with self.subTest(output=output):
                result = subprocess.CompletedProcess([], 0, output, "")
                with patch.object(release, "run", return_value=result):
                    with self.assertRaisesRegex(ValueError, "Finder custom-icon flag"):
                        release.verify_macos_volume_icon(self.volume)

    def test_failed_finder_inspection_is_not_treated_as_success(self):
        error = subprocess.CalledProcessError(1, ["xcrun", "GetFileInfo"])
        with patch.object(release, "run", side_effect=error):
            with self.assertRaises(subprocess.CalledProcessError):
                release.verify_macos_volume_icon(self.volume)


if __name__ == "__main__":
    unittest.main()
