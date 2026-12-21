# SPDX-License-Identifier: GPL-3.0-only
"""Verify the exact size and placement code used in the tabletop player."""
from pathlib import Path
from tempfile import TemporaryDirectory
import importlib.util
import shutil
import subprocess
import unittest

ANDROID = Path(__file__).resolve().parents[1] / 'android'
spec = importlib.util.spec_from_file_location('caption_options', ANDROID / 'caption_options.py')
patch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(patch)


class CaptionOptionsTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.target = self.root / patch.TARGET
        self.target.parent.mkdir(parents=True)
        self.original = (ANDROID / 'TabletopSubtitles.kt').read_text()
        self.target.write_text(self.original)
        patch.apply(self.root)
        self.source = self.target.read_text()

    def test_timing_and_on_video_path_unchanged(self):
        boundary = '    val lines = remember(cues)'
        self.assertEqual(self.original.partition(boundary)[0],
                         self.source.replace(patch.GEOMETRY, '').partition(boundary)[0])
        self.assertIn('band.expanded && com.nuvio.app.FoldOptions.largeCaptions', self.source)
        self.assertIn('band.expanded && com.nuvio.app.FoldOptions.lowCaptions', self.source)

    def test_measures_wrapped_text_once_inside_safe_area(self):
        self.assertEqual(self.source.count('children.single().measure('), 1)
        self.assertIn('WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom', self.source)
        self.assertIn('cues.blocks.map { it.text }.joinLines()', self.source)
        self.assertIn('StyledSubtitleText(lines, style, scale = scale)', self.source)
        self.assertIn('foldCaptionFit(constraints.maxHeight, row.height)', self.source)
        self.assertIn('foldCaptionTop(constraints.maxHeight, row.height * factor, low)', self.source)
        self.assertIn('scaleX = factor', self.source)
        self.assertIn('scaleY = factor', self.source)

    def test_duplicate_patch_does_not_corrupt_source(self):
        with self.assertRaises(ValueError):
            patch.apply(self.root)
        self.assertEqual(self.target.read_text(), self.source)

    @unittest.skipUnless(shutil.which('kotlinc') and shutil.which('java'), 'JVM toolchain needed')
    def test_actual_kotlin_center_low_and_long_cues(self):
        cases = """
fun main() {
    check(foldCaptionScale(false, true) == 1f)
    check(foldCaptionScale(false, false) == 1f)
    check(foldCaptionScale(true, false) == 1.35f)
    check(foldCaptionScale(true, true) == 1.8f)
    check(foldCaptionTop(500, 60f, false) == 220)
    check(foldCaptionTop(500, 60f, true) == 320)
    check(foldCaptionTop(500, 400f, true) == 100)
    for (available in 0..2400) {
        for (measured in listOf(0, 1, 20, 57, 144, 612, 768, 2048, 32000)) {
            val fit = foldCaptionFit(available, measured)
            check(fit in 0f..1f)
            if (measured in 1..available) check(fit == 1f)
            val drawn = measured * fit
            val center = foldCaptionTop(available, drawn, false)
            val lowered = foldCaptionTop(available, drawn, true)
            check(center >= 0 && lowered >= center)
            check(lowered + drawn <= available + 0.001f)
            check(kotlin.math.abs(center - (available - drawn) / 2f) < 1.001f)
            if (drawn <= 0.60f * available) {
                check(kotlin.math.abs(lowered + drawn / 2f - 0.70f * available) < 1.001f)
            }
        }
    }
}
"""
        kt = self.root / 'CaptionGeometry.kt'
        kt.write_text(patch.GEOMETRY + cases)
        jar = self.root / 'geometry.jar'
        subprocess.run(['kotlinc', str(kt), '-include-runtime', '-d', str(jar)], check=True)
        subprocess.run(['java', '-jar', str(jar)], check=True)


if __name__ == '__main__':
    unittest.main()
