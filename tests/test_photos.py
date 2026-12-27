"""Exercise profile isolation and image responses without capturing the desktop."""
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from PIL import Image, PngImagePlugin

import photos


class Photos(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.profile = Path(tmp.name).resolve()
        self.directory = self.profile / "screenshots"
        self.directory.mkdir()

    def test_process(self):
        args = ["net.fabricmc.loader.impl.launch.knot.KnotClient", "--gameDir", str(self.profile)]
        self.assertTrue(photos.matches(self.profile, "javaw.exe", args))
        self.assertFalse(photos.matches(self.profile, "other.exe", args))
        for bad in (args[:-1], args + args, args[:-1] + ["."],
                    ["other.KnotClient"] + args[1:], args[:-1] + [str(self.directory)]):
            self.assertFalse(photos.matches(self.profile, "java.exe", bad))

    def test_recent_only(self):
        for i in range(13):
            path = self.directory / f"2025-01-02_03.04.05_{i}.png"
            path.touch()
            os.utime(path, (1000000 + i, 1000000 + i))
        (self.directory / "other.png").touch()
        recent = photos.saved(self.profile)
        self.assertEqual(len(recent), 12)
        self.assertEqual(recent[0], path)
        for i in (-1, 12):
            with self.assertRaises(ValueError):
                photos.photo(self.profile, "saved", i, "center")

    def test_no_external_link(self):
        target = self.profile / "outside.png"
        target.touch()
        try:
            (self.directory / "2025-01-02_03.04.05.png").symlink_to(target)
        except OSError:
            self.skipTest("Cannot create a symlink here")
        self.assertEqual(photos.saved(self.profile), [])

    def test_crops_and_metadata(self):
        metadata = PngImagePlugin.PngInfo()
        metadata.add_text("Comment", "hidden")
        Image.new("RGB", (120, 80)).save(self.directory / "2025-01-02_03.04.05.png",
                                        pnginfo=metadata)
        for view, size in [("full", (120, 80)), ("center", (80, 54)), ("menu", (60, 60))]:
            png = photos.photo(self.profile, "saved", 0, view)
            with Image.open(io.BytesIO(png)) as result:
                self.assertEqual(result.size, size)
                self.assertNotIn("Comment", result.info)

    @patch("photos.window_image")
    def test_no_fallback(self, capture):
        with self.assertRaises(ValueError):
            photos.photo(self.profile, "saved", 0, "center")
        capture.assert_not_called()
        capture.side_effect = RuntimeError("unavailable")
        with self.assertRaises(RuntimeError):
            photos.photo(self.profile, "live", 0, "center")
        capture.assert_called_once_with(self.profile)
