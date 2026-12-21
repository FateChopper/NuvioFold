# SPDX-License-Identifier: GPL-3.0-only
"""Patch tests plus an optional JVM run of the production column calculation."""
import importlib.util
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

spec = importlib.util.spec_from_file_location(
    'fold_browse', Path(__file__).resolve().parents[1] / 'android' / 'fold_browse.py',
)
browse = importlib.util.module_from_spec(spec)
spec.loader.exec_module(browse)


class BrowseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.folder = self.root / browse.BASE
        self.before = {
            browse.GRID: 'import androidx.compose.foundation.layout.aspectRatio\n'
                         'internal fun posterGridColumnCountForWidth' + browse.OLD_SIZES + browse.WATCHED,
            browse.CATALOG: 'import androidx.compose.ui.unit.Dp\n' + browse.OLD_CATALOG +
                            browse.WATCHED + 'private fun catalogGridColumnsForWidth' + browse.OLD_SIZES,
            browse.LIBRARY: browse.OLD_IMPORT + '\n' + browse.OLD_LIB,
            browse.SEARCH: browse.OLD_IMPORT + '\n' + browse.OLD_SEARCH,
            browse.HOME: 'import androidx.compose.foundation.layout.widthIn\n'
                         '        val heroWidthPx = with(LocalDensity.current) { maxWidth.toPx() }\n' +
                         browse.OLD_GRADIENT + '\n' + browse.HERO_ANCHOR + '\ninternal fun homeHeroLayout(',
        }
        for name, src in self.before.items():
            p = self.folder / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(src)

    def test_apply_and_require_a_single_anchor(self):
        browse.apply(self.root)
        for name in (browse.LIBRARY, browse.SEARCH, browse.CATALOG):
            result = (self.folder / name).read_text()
            self.assertEqual(result.count('foldPosterGridColumns(maxWidth'), 1)
            self.assertNotIn('ColumnsForWidth(', result)
        for name in (browse.CATALOG, browse.GRID):
            result = (self.folder / name).read_text()
            self.assertIn('text = item.name', result)
            self.assertEqual(result.count('NuvioPosterWatchedOverlay('), 1)
        home = (self.folder / browse.HOME).read_text()
        self.assertIn('if (rtl) colors.reversed()', home)
        self.assertIn('onItemClick(currentItem)', home)
        self.assertIn('contentDescription = label', home)
        self.assertIn('Modifier.size(48.dp)', home)
        self.assertIn('LocalDensity.current.fontScale', (self.folder / browse.GRID).read_text())
        with self.assertRaises(ValueError):
            browse.apply(self.root)

    def test_source_drift_does_not_partially_rewrite_files(self):
        hero = self.folder / browse.HOME
        hero.write_text(hero.read_text().replace(browse.HERO_ANCHOR, ''))
        with self.assertRaises(ValueError):
            browse.apply(self.root)
        self.assertEqual((self.folder / browse.GRID).read_text(), self.before[browse.GRID])

    @unittest.skipUnless(shutil.which('kotlinc') and shutil.which('java'), 'JVM toolchain needed')
    def test_kotlin_width_font_and_poster_preferences(self):
        source, jar = self.root / 'Grid.kt', self.root / 'grid.jar'
        source.write_text(browse.COLUMNS + """
fun main() {
    fun columns(width: Int, size: Int = 126, scale: Float = 1f, labels: Boolean = true) =
        foldPosterColumns(width.toFloat(), size, scale, labels)
    check(columns(0) == 1 && columns(320) == 2 && columns(360) == 3)
    check(columns(600) == 4 && columns(720) == 5 && columns(1024) == 7)
    check(columns(720, size = 104) == 6 && columns(720, size = 140) == 4)
    check(columns(720, scale = 2f) < columns(720))
    check(columns(720, scale = 2f, labels = false) == columns(720))
    for (size in listOf(104,112,120,126,134,140)) {
        for (scale in listOf(0.85f,1f,1.3f,1.5f,2f)) {
            var last = 1
            for (width in 0..2400) {
                val count = columns(width, size, scale)
                check(count in last..10)
                if (count > 1) check(width - 32 - (count - 1) * 12 >= 92 * count)
                last = count
            }
        }
    }
}
""")
        subprocess.run(['kotlinc', str(source), '-include-runtime', '-d', str(jar)], check=True)
        subprocess.run(['java', '-jar', str(jar)], check=True)


if __name__ == '__main__':
    unittest.main()
