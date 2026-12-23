# SPDX-License-Identifier: GPL-3.0-only
"""Exercise the production resume calculations without an Android runtime."""
import importlib.util
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'android/resume_cards.py'
spec = importlib.util.spec_from_file_location('resume_cards', SCRIPT)
resume = importlib.util.module_from_spec(spec)
spec.loader.exec_module(resume)


class ResumeCardsTest(unittest.TestCase):
    def test_existing_localizations_and_compact_layout(self):
        for key in ('home_continue_watching_hours_minutes_left', 'home_continue_watching_minutes_left',
                    'home_continue_watching_watched', 'action_resume_episode'):
            self.assertIn('Res.string.' + key, resume.SUPPORT)
        for block in (resume.WIDE, resume.POSTER):
            self.assertIn('text = resume.label()', block)
            self.assertIn('progress = resume.fraction', block)
            self.assertIn('TextOverflow.Ellipsis', block)
        self.assertIn('!largeText', resume.WIDE)
        self.assertIn('localizedContinueWatchingMetaLine(item)', resume.POSTER)

    def test_reject_changed_source_without_editing_it(self):
        with TemporaryDirectory() as folder:
            p = Path(folder) / resume.PATH
            p.parent.mkdir(parents=True)
            p.write_text('private data class FoldResume(')
            with self.assertRaisesRegex(ValueError, 'Already applied'):
                resume.apply(folder)
            self.assertEqual(p.read_text(), 'private data class FoldResume(')

    @unittest.skipUnless(shutil.which('kotlinc') and shutil.which('java'), 'Requires JVM and Kotlin')
    def test_resume_time_and_fallbacks(self):
        check = """
fun main() {
    check(foldTimecode(999L, 120_000L) == null)
    check(foldTimecode(76_750L, 120_000L) == "1:16")
    check(foldTimecode(3_601_000L, 0L) == "1:00:01")
    check(foldTimecode(3_600_000L, 3_600_000L) == null)
    check(foldTimecode(Long.MAX_VALUE, 0L) == null)
    // Explicit positions outrank stale percentages. One second over a
    // minute is shown as two minutes, never as a zero-minute resume.
    check(foldResume(false, 60_000, 120_000, 0.1f, null) == FoldResume(0.5f, 1L))
    check(foldResume(false, 59_999, 120_000, 0f, null).minutesLeft == 2L)
    check(foldResume(false, 119_999, 120_000, 0f, null).minutesLeft == 1L)
    check(foldResume(false, 0, 7_200_000, 0.5f, null).minutesLeft == 60L)
    check(foldResume(false, 0, 0, 0f, 0.42f) == FoldResume(0.42f, null))
    check(foldResume(false, 45, -1, 0.38f, null) == FoldResume(0.38f, null))
    check(foldResume(true, 10, 100, 0.5f, 0.6f) == FoldResume(0f, null))
    check(foldResume(false, 0, 120_000, 0f, null) == FoldResume(0f, null))
    check(foldResume(false, 601, 600, 0.92f, null) == FoldResume(1f, 0L))
    check(foldResume(false, -1, 1000, Float.NaN, Float.POSITIVE_INFINITY) == FoldResume(0f, null))
    check(foldResume(false, 1, Long.MAX_VALUE, 0f, null).minutesLeft!! > 0)
}
"""
        with TemporaryDirectory() as folder:
            source = Path(folder) / 'Timing.kt'
            jar = Path(folder) / 'timing.jar'
            source.write_text(resume.TIMING + check)
            subprocess.run(['kotlinc', str(source), '-include-runtime', '-d', str(jar)], check=True)
            subprocess.run(['java', '-jar', str(jar)], check=True)


if __name__ == '__main__':
    unittest.main()
